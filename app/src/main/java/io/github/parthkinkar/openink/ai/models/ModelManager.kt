package io.github.parthkinkar.openink.ai.models

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.BackoffPolicy
import androidx.work.workDataOf
import io.github.parthkinkar.openink.settings.SettingsRepository
import io.github.parthkinkar.openink.storage.writeAtomically
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Where a model's file is. */
enum class Phase { NOT_DOWNLOADED, WAITING, DOWNLOADING, CHECKING, PAUSED, READY, FAILED }

data class ModelStatus(val phase: Phase, val done: Long = 0, val total: Long = 0, val error: String? = null)

/** A model file the user brought in themselves ("Import a model file"). */
data class ImportedModel(
    val id: String,
    val task: ModelTask,
    val name: String,
    val languages: String,
    val fileName: String,
    val sizeBytes: Long,
)

/** The measured result of a speed test (or why it failed). */
data class SpeedResult(
    val ok: Boolean,
    val backend: String = "",
    val loadSeconds: Double = 0.0,
    val prefillTps: Double = 0.0,
    val decodeTps: Double = 0.0,
    val memoryMb: Int = 0,
    val sample: String = "",
    val error: String? = null,
    val at: Long = System.currentTimeMillis(),
) {
    /** Seconds to summarise a ~3-page note (about 2,000 tokens in, 300 out), model already loaded. */
    val summarySeconds: Double get() =
        if (prefillTps <= 0 || decodeTps <= 0) 0.0 else 2000 / prefillTps + 300 / decodeTps

    /** "Fast" / "OK" / "Slow", from how many words per second it writes. */
    val verdict: String get() = when {
        !ok -> "Doesn't run here"
        decodeTps >= 12 -> "Fast"
        decodeTps >= 5 -> "OK"
        else -> "Slow"
    }

    fun toJson() = JSONObject().put("ok", ok).put("backend", backend).put("load", loadSeconds).put("prefill", prefillTps)
        .put("decode", decodeTps).put("memory", memoryMb).put("sample", sample).put("error", error ?: "").put("at", at)

    companion object {
        fun parse(o: JSONObject) = SpeedResult(
            ok = o.optBoolean("ok"), backend = o.optString("backend"), loadSeconds = o.optDouble("load", 0.0),
            prefillTps = o.optDouble("prefill", 0.0), decodeTps = o.optDouble("decode", 0.0), memoryMb = o.optInt("memory"),
            sample = o.optString("sample"), error = o.optString("error").ifEmpty { null }, at = o.optLong("at"),
        )
    }
}

/** One row of a task's list: a catalogue model or an imported one. */
data class ModelEntry(
    /** Catalogue id, or "import:<id>". Saved as the chosen model. */
    val key: String,
    val task: ModelTask,
    val name: String,
    val bestFor: String,
    val languages: String,
    val licence: String,
    val sizeBytes: Long,
    val memoryMb: Int,
    val catalog: CatalogModel?,
    val imported: ImportedModel?,
)

data class ImportProgress(val task: ModelTask, val done: Long, val total: Long)

data class ModelsState(
    val statuses: Map<String, ModelStatus> = emptyMap(),
    val speed: Map<String, SpeedResult> = emptyMap(),
    val imported: List<ImportedModel> = emptyList(),
    /** Key of the model being speed-tested right now. */
    val testing: String? = null,
    val importing: ImportProgress? = null,
    /** Downloaded models this version of Openink can't run (id → why). */
    val incompatible: Map<String, String> = emptyMap(),
)

enum class LivePhase { NOT_FETCHED, FETCHING, FAILED, READY }

/** The live Hugging Face list: models (pinned at [fetchedAt]) and the fetch state. */
data class LiveList(
    val models: List<CatalogModel> = emptyList(),
    val fetchedAt: Long = 0,
    val phase: LivePhase = LivePhase.NOT_FETCHED,
    val error: String? = null,
)

/**
 * Optional AI models: our short tested list plus imported files. Files live in the app's
 * no-backup folder (`noBackupFilesDir/models`), so they're never in Android's backup and never
 * synced to Drive. Nothing is downloaded until the user taps Download.
 */
class ModelManager(private val context: Context, private val settings: SettingsRepository, private val scope: CoroutineScope) {
    val dir = File(context.noBackupFilesDir, "models")
    private val importDir = File(dir, "imported")
    private val metaFile = File(dir, "models.json")
    private val cacheDir = File(context.cacheDir, "litertlm")
    private val work = WorkManager.getInstance(context)

    private val meta = MutableStateFlow(loadMeta())
    /** Bumped when files change outside WorkManager (delete, import). */
    private val filesVersion = MutableStateFlow(0)
    private val extra = MutableStateFlow(ModelsState())

    // ---- Live model list (Hugging Face), fetched only when the user taps ------------------------
    private val liveFile = File(dir, "live.json")
    private val _live = MutableStateFlow(loadLive())
    /** The fetched list and how far fetching is; models stay usable from the saved copy. */
    val live: StateFlow<LiveList> = _live
    private var fetchJob: kotlinx.coroutines.Job? = null

    /** Every downloadable model: the tested list, then the live one. */
    fun catalog(): List<CatalogModel> = ModelCatalog.all + _live.value.models

    fun catalogModel(id: String): CatalogModel? = catalog().firstOrNull { it.id == id }

    val state: StateFlow<ModelsState> = combine(
        work.getWorkInfosByTagFlow(ModelDownloadWorker.WORK_TAG), meta, filesVersion, extra, _live,
    ) { infos, m, _, x, l ->
        val statuses = (ModelCatalog.all + l.models).associate { model -> model.id to statusOf(model, infos) }
        x.copy(statuses = statuses, speed = m.speed, imported = m.imported, incompatible = m.incompatible)
    }.stateIn(scope, SharingStarted.Eagerly, ModelsState())

    /** Gets the current list from Hugging Face. Downloaded or half-downloaded live models are kept as they are. */
    fun fetchLive() {
        if (fetchJob?.isActive == true) return
        _live.update { it.copy(phase = LivePhase.FETCHING, error = null) }
        fetchJob = scope.launch {
            try {
                val tested = ModelCatalog.all.map { it.url.substringAfter("huggingface.co/").substringBefore("/resolve/") }.toSet()
                val fresh = HuggingFaceModels.fetch(tested)
                val old = _live.value.models
                val keep = old.filter { m -> fileOf(m).exists() || File(fileOf(m).path + ".part").exists() }
                val merged = keep + fresh.filter { f -> keep.none { it.id == f.id } }
                val now = System.currentTimeMillis()
                withContext(Dispatchers.IO) {
                    dir.mkdirs()
                    writeAtomically(liveFile) { it.write(HuggingFaceModels.toJson(merged, now).toByteArray()) }
                }
                _live.value = LiveList(merged, now, LivePhase.READY)
            } catch (e: CancellationException) {
                _live.update { it.copy(phase = if (it.fetchedAt > 0) LivePhase.READY else LivePhase.NOT_FETCHED) }
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Model list failed", e)
                _live.update { it.copy(phase = LivePhase.FAILED, error = if (e is java.net.UnknownHostException) "No connection" else e.message) }
            }
        }
    }

    fun cancelFetch() {
        fetchJob?.cancel()
    }

    private fun loadLive(): LiveList = runCatching {
        if (!liveFile.exists()) return@runCatching LiveList()
        val (models, at) = HuggingFaceModels.fromJson(liveFile.readText())
        LiveList(models, at, LivePhase.READY)
    }.getOrElse { LiveList() }

    init {
        removeSpeechModels()
    }

    /**
     * Speech to text was dropped (2026-12-04): removes Whisper files that earlier versions downloaded
     * or imported, and stops a Whisper download still waiting in WorkManager.
     */
    private fun removeSpeechModels() = scope.launch(Dispatchers.IO) {
        for (id in listOf("whisper-small-en", "whisper-base-en")) work.cancelUniqueWork("model-download-$id")
        for (name in listOf("ggml-small.en-q5_1.bin", "ggml-base.en-q5_1.bin")) {
            File(dir, name).delete()
            File(dir, "$name.part").delete()
        }
        // Imported speech models: listed in models.json with task SPEECH (skipped when it's read). Delete their files, then rewrite the list without them.
        val speech = runCatching {
            val list = JSONObject(metaFile.readText()).optJSONArray("imported") ?: JSONArray()
            (0 until list.length()).map { list.getJSONObject(it) }.filter { it.optString("task") == "SPEECH" }.map { it.getString("file") }
        }.getOrDefault(emptyList())
        if (speech.isNotEmpty()) {
            speech.forEach { File(importDir, it).delete() }
            editMeta { it }
        }
    }

    fun fileOf(model: CatalogModel) = File(dir, model.fileName)
    private fun fileOf(model: ImportedModel) = File(importDir, model.fileName)

    fun fileOf(entry: ModelEntry): File = entry.catalog?.let(::fileOf) ?: fileOf(entry.imported!!)

    fun entries(task: ModelTask, s: ModelsState = state.value): List<ModelEntry> =
        catalog().filter { it.task == task }.sortedByDescending { it.quality }.map {
            ModelEntry(it.id, task, it.name, it.bestFor, it.languages, it.licence, it.sizeBytes, it.memoryMb, it, null)
        } + s.imported.filter { it.task == task }.map {
            ModelEntry(
                IMPORT_PREFIX + it.id, task, it.name, "Your own model file", it.languages.ifBlank { "Not given" }, "Not known",
                it.sizeBytes, FitRules.estimateMemoryMb(task, it.sizeBytes), null, it,
            )
        }

    /** The model chosen for [task] on the AI models page (or the recommended one). */
    fun chosen(task: ModelTask, s: ModelsState = state.value): ModelEntry {
        val key = settings.state.value.summaryModel
        val all = entries(task, s)
        return all.firstOrNull { it.key == key }
            ?: all.firstOrNull { it.key == FitRules.recommended(task, device())?.id }
            ?: all.first()
    }

    fun isReady(entry: ModelEntry, s: ModelsState = state.value): Boolean =
        entry.imported != null || s.statuses[entry.key]?.phase == Phase.READY

    fun device() = DeviceInfo.read(context, dir)

    // ---- Downloads --------------------------------------------------------------------------

    private fun workName(model: CatalogModel) = "model-download-${model.id}"

    private fun statusOf(model: CatalogModel, infos: List<WorkInfo>): ModelStatus {
        val file = fileOf(model)
        if (file.exists()) return ModelStatus(Phase.READY, model.sizeBytes, model.sizeBytes)
        val part = File(file.path + ".part").length()
        val info = infos.filter { "model:${model.id}" in it.tags }.maxByOrNull { if (it.state.isFinished) 0 else 1 }
        return when (info?.state) {
            WorkInfo.State.RUNNING -> {
                val done = info.progress.getLong(ModelDownloadWorker.KEY_DONE, part)
                val checking = info.progress.getBoolean(ModelDownloadWorker.KEY_CHECKING, false)
                ModelStatus(if (checking) Phase.CHECKING else Phase.DOWNLOADING, done, model.sizeBytes)
            }
            WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> ModelStatus(Phase.WAITING, part, model.sizeBytes)
            WorkInfo.State.FAILED -> ModelStatus(
                Phase.FAILED, part, model.sizeBytes,
                info.outputData.getString(ModelDownloadWorker.KEY_ERROR) ?: "The download failed",
            )
            else -> if (part > 0) ModelStatus(Phase.PAUSED, part, model.sizeBytes) else ModelStatus(Phase.NOT_DOWNLOADED, 0, model.sizeBytes)
        }
    }

    /** Starts (or resumes) a download. Wi-Fi only unless mobile data is allowed in the page's switch. */
    fun download(model: CatalogModel) {
        val network = if (settings.state.value.modelsMobileData) NetworkType.CONNECTED else NetworkType.UNMETERED
        val request = OneTimeWorkRequestBuilder<ModelDownloadWorker>()
            .setInputData(workDataOf(ModelDownloadWorker.KEY_MODEL to model.id))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(network).build())
            .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
            .addTag(ModelDownloadWorker.WORK_TAG)
            .addTag("model:${model.id}")
            .build()
        work.enqueueUniqueWork(workName(model), ExistingWorkPolicy.REPLACE, request)
    }

    /** The mobile-data switch changed: downloads that are waiting for a network get the new rule. */
    fun networkRuleChanged() {
        catalog().filter { state.value.statuses[it.id]?.phase == Phase.WAITING }.forEach(::download)
    }

    /** True when the tablet is on Wi-Fi that Android counts as metered (e.g. a phone's hotspot). */
    fun onMeteredWifi(): Boolean {
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) &&
            !caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    /** Stops the download; what's downloaded so far stays for [download] to continue. */
    fun pause(model: CatalogModel) {
        work.cancelUniqueWork(workName(model))
    }

    /** Stops the download and throws away the partial file. */
    fun cancel(model: CatalogModel) {
        scope.launch {
            work.cancelUniqueWork(workName(model))
            // Wait for the worker to stop writing before deleting.
            work.getWorkInfosForUniqueWorkFlow(workName(model)).first { list -> list.all { it.state.isFinished } }
            File(fileOf(model).path + ".part").delete()
            work.pruneWork()
            filesVersion.update { it + 1 }
        }
    }

    internal fun downloadFinished(model: CatalogModel) {
        // Untested models may be built for a newer LiteRT-LM than ours: check the file once.
        if (!model.tested && model.task == ModelTask.SUMMARY) {
            val problem = LlmRunner.check(fileOf(model))
            editMeta { it.copy(incompatible = if (problem != null) it.incompatible + (model.id to problem) else it.incompatible - model.id) }
        }
        filesVersion.update { it + 1 }
    }

    /** Deletes a downloaded or imported model (and its speed test). */
    fun delete(entry: ModelEntry) {
        scope.launch(Dispatchers.IO) {
            fileOf(entry).delete()
            entry.catalog?.let { File(fileOf(it).path + ".part").delete() }
            editMeta { m ->
                m.copy(speed = m.speed - entry.key, imported = m.imported.filter { IMPORT_PREFIX + it.id != entry.key }, incompatible = m.incompatible - entry.key)
            }
            filesVersion.update { it + 1 }
        }
    }

    // ---- Import -----------------------------------------------------------------------------

    /** Display name and size of a picked file. */
    fun describe(uri: Uri): Pair<String, Long> {
        var name = "Model"
        var size = -1L
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                name = c.getString(0) ?: name
                if (!c.isNull(1)) size = c.getLong(1)
            }
        }
        return name to size
    }

    /** Copies a picked file into the app and checks it. Returns the new model's key, or why it failed. */
    suspend fun import(task: ModelTask, uri: Uri, name: String, languages: String): Result<String> = withContext(Dispatchers.IO) {
        fun fail(why: String) = Result.failure<String>(IllegalArgumentException(why))
        val (displayName, size) = describe(uri)
        val resolver = context.contentResolver
        val magic = ModelCatalog.magic(task)
        val head = ByteArray(magic.size)
        val read = runCatching { resolver.openInputStream(uri)?.use { it.readNBytesCompat(head) } }.getOrNull()
            ?: return@withContext fail("Couldn't open the file")
        if (read < magic.size || !head.contentEquals(magic)) {
            return@withContext fail("This isn't ${task.fileHint}. Pick a model file made for ${task.title.lowercase()}.")
        }
        importDir.mkdirs()
        if (size > 0 && importDir.usableSpace < size + FitRules.STORAGE_RESERVE / 2) {
            return@withContext fail("Not enough storage for this ${formatBytes(size)} file")
        }
        val id = UUID.randomUUID().toString().take(8)
        val ext = displayName.substringAfterLast('.', "").takeIf { it.length in 1..10 }?.let { ".$it" } ?: ""
        val target = File(importDir, "$id$ext")
        val temp = File(importDir, "$id.part")
        try {
            extra.update { it.copy(importing = ImportProgress(task, 0, size)) }
            resolver.openInputStream(uri)!!.use { input ->
                temp.outputStream().use { out ->
                    val buffer = ByteArray(1024 * 1024)
                    var done = 0L
                    var last = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        done += n
                        if (done - last > 20_000_000) {
                            last = done
                            extra.update { it.copy(importing = ImportProgress(task, done, size)) }
                        }
                    }
                }
            }
            if (task == ModelTask.SUMMARY) {
                LlmRunner.check(temp)?.let { temp.delete(); return@withContext fail(it) }
            }
            temp.renameTo(target)
            val model = ImportedModel(id, task, name.ifBlank { displayName.substringBeforeLast('.') }, languages.trim(), target.name, target.length())
            editMeta { it.copy(imported = it.imported + model) }
            filesVersion.update { it + 1 }
            Result.success(IMPORT_PREFIX + id)
        } catch (e: CancellationException) {
            temp.delete()
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Import failed", e)
            temp.delete()
            fail("Couldn't copy the file (${e.message ?: e.javaClass.simpleName})")
        } finally {
            extra.update { it.copy(importing = null) }
        }
    }

    // ---- Speed test -------------------------------------------------------------------------

    /** Loads the model, writes a short summary of a sample note, unloads it, and keeps the numbers. */
    fun speedTest(entry: ModelEntry) {
        if (entry.task != ModelTask.SUMMARY || state.value.testing != null) return
        extra.update { it.copy(testing = entry.key) }
        scope.launch {
            val result = try {
                val run = LlmRunner.run(fileOf(entry), cacheDir, SPEED_PROMPT, maxOutputTokens = 160)
                SpeedResult(true, run.backend, run.loadSeconds, run.prefillTokensPerSecond, run.decodeTokensPerSecond, run.memoryMb, run.text)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.w(TAG, "Speed test failed", e)
                SpeedResult(false, error = e.message ?: e.javaClass.simpleName)
            }
            editMeta { it.copy(speed = it.speed + (entry.key to result)) }
            extra.update { it.copy(testing = null) }
        }
    }

    // ---- Saved data (imported models, speed tests) --------------------------------------------

    private data class Meta(
        val imported: List<ImportedModel> = emptyList(),
        val speed: Map<String, SpeedResult> = emptyMap(),
        /** Downloaded models this version of Openink can't run (model id → why). */
        val incompatible: Map<String, String> = emptyMap(),
    )

    private fun loadMeta(): Meta = runCatching {
        if (!metaFile.exists()) return@runCatching Meta()
        val o = JSONObject(metaFile.readText())
        val imported = o.optJSONArray("imported") ?: JSONArray()
        val speed = o.optJSONObject("speed") ?: JSONObject()
        Meta(
            imported = (0 until imported.length()).map { imported.getJSONObject(it) }.mapNotNull { j ->
                val task = ModelTask.entries.firstOrNull { it.name == j.optString("task") } ?: return@mapNotNull null
                ImportedModel(j.getString("id"), task, j.optString("name"), j.optString("languages"), j.getString("file"), j.optLong("size"))
            }.filter { File(importDir, it.fileName).exists() },
            speed = speed.keys().asSequence().associateWith { SpeedResult.parse(speed.getJSONObject(it)) },
            incompatible = (o.optJSONObject("incompatible") ?: JSONObject()).let { j -> j.keys().asSequence().associateWith { j.getString(it) } },
        )
    }.getOrElse { Meta() }

    @Synchronized
    private fun editMeta(change: (Meta) -> Meta) {
        val m = change(meta.value)
        meta.value = m
        val o = JSONObject()
            .put("imported", JSONArray(m.imported.map {
                JSONObject().put("id", it.id).put("task", it.task.name).put("name", it.name).put("languages", it.languages)
                    .put("file", it.fileName).put("size", it.sizeBytes)
            }))
            .put("speed", JSONObject().apply { m.speed.forEach { (k, v) -> put(k, v.toJson()) } })
            .put("incompatible", JSONObject().apply { m.incompatible.forEach { (k, v) -> put(k, v) } })
        dir.mkdirs()
        writeAtomically(metaFile) { it.write(o.toString(2).toByteArray()) }
    }

    companion object {
        const val IMPORT_PREFIX = "import:"
        private const val TAG = "OpeninkModels"

        /** A short sample note (about 250 words) for the speed test. */
        private const val SPEED_PROMPT = "Summarise this note in three short bullet points.\n\n" +
            "Lecture 7: Operating systems, memory management. Virtual memory gives every process its own address " +
            "space, so programs can't read each other's memory and can be larger than the physical RAM. The address " +
            "space is split into pages, usually 4 KB, and the page table maps each virtual page to a physical frame. " +
            "The TLB caches recent translations; a TLB miss costs a page-table walk, and on x86-64 that is four memory " +
            "reads. When a page isn't in RAM the hardware raises a page fault and the kernel loads it from disk, " +
            "evicting another page if memory is full. Replacement policies: FIFO is simple but suffers from Belady's " +
            "anomaly; LRU is good but expensive to track exactly, so real kernels approximate it with the clock " +
            "algorithm and reference bits. Thrashing happens when the working sets of all running processes don't fit " +
            "in memory: the CPU spends its time waiting for the disk. Fixes: run fewer processes, add RAM, or use the " +
            "working-set model to decide how many frames each process gets. Copy-on-write lets fork() share pages " +
            "between parent and child until one of them writes. Memory-mapped files use the same page machinery to " +
            "read files lazily. Exam: expect a question on computing effective access time with a given TLB hit rate, " +
            "and one on tracing LRU and FIFO on a reference string. Read chapter 9 before Friday's lab."
    }
}

private fun java.io.InputStream.readNBytesCompat(buffer: ByteArray): Int {
    var total = 0
    while (total < buffer.size) {
        val n = read(buffer, total, buffer.size - total)
        if (n < 0) break
        total += n
    }
    return total
}
