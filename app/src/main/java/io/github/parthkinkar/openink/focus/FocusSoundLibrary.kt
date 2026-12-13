package io.github.parthkinkar.openink.focus

import android.content.Context
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import io.github.parthkinkar.openink.storage.writeAtomically
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException

/**
 * The sounds that come from files: nature sounds downloaded from the project's GitHub release
 * (`noBackupFilesDir/focus_sounds/`, checked against their SHA-256) and the user's own audio files
 * (copied to `files/focus_sounds/own/`, listed in `files/focus_sounds/own.json`). This tablet only:
 * nothing here is synced. Network is used only when the user taps a sound to download.
 */
class FocusSoundLibrary(private val context: Context, private val scope: CoroutineScope) {
    enum class Dl { NONE, DOWNLOADING, DONE, FAILED }
    data class Download(val state: Dl, val progress: Float = 0f)

    private val natureDir = File(context.noBackupFilesDir, "focus_sounds")
    private val ownRoot = File(context.filesDir, "focus_sounds")
    private val ownDir = File(ownRoot, "own")
    private val ownIndex = File(ownRoot, "own.json")

    private val _downloads = MutableStateFlow(NatureSound.ALL.associate { it.id to Download(if (natureFile(it).exists()) Dl.DONE else Dl.NONE) })
    val downloads: StateFlow<Map<String, Download>> = _downloads.asStateFlow()
    private val _downloadingAll = MutableStateFlow(false)
    val downloadingAll: StateFlow<Boolean> = _downloadingAll.asStateFlow()

    private val _own = MutableStateFlow(readOwn())
    val own: StateFlow<List<OwnSound>> = _own.asStateFlow()
    private val _importing = MutableStateFlow<String?>(null)
    /** File name of the sound being added (for the "Adding…" tile). */
    val importing: StateFlow<String?> = _importing.asStateFlow()
    private val _importError = MutableStateFlow<String?>(null)
    val importError: StateFlow<String?> = _importError.asStateFlow()

    private val jobs = HashMap<String, Job>()
    private var allJob: Job? = null

    private fun natureFile(n: NatureSound) = File(natureDir, n.fileName)

    fun name(id: String): String? = GeneratedSound.of(id)?.label ?: NatureSound.of(id)?.label ?: _own.value.firstOrNull { it.id == id }?.name

    /** Can it play right now (generated, downloaded, or an own file that still exists)? */
    fun ready(id: String) = when (FocusMix.sourceOf(id)) {
        SoundSource.GENERATED -> true
        SoundSource.NATURE -> NatureSound.of(id)?.let { natureFile(it).exists() } == true
        SoundSource.OWN -> fileOf(id)?.exists() == true
    }

    /** The file to play for a nature or own sound. */
    fun fileOf(id: String): File? = NatureSound.of(id)?.let(::natureFile)
        ?: _own.value.firstOrNull { it.id == id }?.let { File(ownDir, it.file) }

    // ---- Downloads -------------------------------------------------------------------------------

    /** Downloads one nature sound; [onDone] (main thread) gets true once it's on the tablet. */
    fun download(id: String, onDone: (Boolean) -> Unit = {}) {
        val n = NatureSound.of(id) ?: return
        if (jobs[id]?.isActive == true) return
        jobs[id] = scope.launch {
            val ok = fetch(n)
            onDone(ok)
        }
    }

    /** Downloads every nature sound not yet on the tablet, one after another. */
    fun downloadAll() {
        if (allJob?.isActive == true) return
        _downloadingAll.value = true
        allJob = scope.launch {
            try {
                for (n in NatureSound.ALL) {
                    if (natureFile(n).exists()) continue
                    jobs[n.id]?.join()
                    if (natureFile(n).exists()) continue
                    val j = launch { fetch(n) }
                    jobs[n.id] = j
                    j.join()
                }
            } finally {
                _downloadingAll.value = false
            }
        }
    }

    /** Stops one download, or all of them (null). */
    fun cancel(id: String?) {
        if (id == null) {
            allJob?.cancel()
            jobs.values.forEach { it.cancel() }
        } else jobs[id]?.cancel()
    }

    fun deleteDownload(id: String) {
        val n = NatureSound.of(id) ?: return
        jobs[id]?.cancel()
        natureFile(n).delete()
        set(id, Download(Dl.NONE))
    }

    private fun set(id: String, d: Download) = _downloads.update { it + (id to d) }

    private suspend fun fetch(n: NatureSound): Boolean {
        set(n.id, Download(Dl.DOWNLOADING, 0f))
        val part = File(natureDir, n.fileName + ".part")
        return try {
            withContext(Dispatchers.IO) {
                natureDir.mkdirs()
                val conn = (URL(n.url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15_000; readTimeout = 30_000; instanceFollowRedirects = true
                }
                try {
                    if (conn.responseCode != 200) throw java.io.IOException("HTTP ${conn.responseCode}")
                    val total = conn.contentLengthLong.takeIf { it > 0 } ?: n.bytes
                    val md = MessageDigest.getInstance("SHA-256")
                    var got = 0L
                    var shown = 0f
                    conn.inputStream.use { input ->
                        part.outputStream().use { out ->
                            val buf = ByteArray(32 * 1024)
                            while (true) {
                                ensureActive()
                                val r = input.read(buf)
                                if (r < 0) break
                                out.write(buf, 0, r); md.update(buf, 0, r); got += r
                                val p = (got.toFloat() / total).coerceIn(0f, 1f)
                                if (p - shown >= 0.02f) { shown = p; set(n.id, Download(Dl.DOWNLOADING, p)) }
                            }
                        }
                    }
                    val hash = md.digest().joinToString("") { "%02x".format(it) }
                    if (hash != n.sha256) throw java.io.IOException("Checksum mismatch for ${n.fileName}")
                    if (!part.renameTo(natureFile(n))) throw java.io.IOException("Couldn't save ${n.fileName}")
                } finally {
                    conn.disconnect()
                }
            }
            set(n.id, Download(Dl.DONE))
            true
        } catch (e: CancellationException) {
            part.delete()
            set(n.id, Download(Dl.NONE))
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Download of ${n.id} failed", e)
            part.delete()
            set(n.id, Download(Dl.FAILED))
            false
        }
    }

    // ---- Own sounds ------------------------------------------------------------------------------

    /** Copies an audio file the user picked; [onAdded] (main thread) gets the new sound. */
    fun import(uri: Uri, onAdded: (OwnSound) -> Unit) {
        if (_importing.value != null) return
        val display = displayName(uri) ?: "Sound"
        _importError.value = null
        _importing.value = display
        scope.launch {
            val result = withContext(Dispatchers.IO) { copyAndCheck(uri, display) }
            _importing.value = null
            result.onSuccess { s ->
                _own.value = _own.value + s
                saveOwn()
                onAdded(s)
            }.onFailure { e ->
                Log.w(TAG, "Couldn't add $display", e)
                _importError.value = e.message ?: "Couldn't add this file."
            }
        }
    }

    fun dismissImportError() { _importError.value = null }

    fun rename(id: String, name: String) {
        val clean = name.trim().take(40).ifBlank { return }
        _own.value = _own.value.map { if (it.id == id) it.copy(name = clean) else it }
        saveOwn()
    }

    fun deleteOwn(id: String) {
        val s = _own.value.firstOrNull { it.id == id } ?: return
        File(ownDir, s.file).delete()
        _own.value = _own.value - s
        saveOwn()
    }

    private fun displayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    private fun copyAndCheck(uri: Uri, display: String): Result<OwnSound> = runCatching {
        ownDir.mkdirs()
        val ext = display.substringAfterLast('.', "").lowercase().takeIf { it.length in 1..5 && it.all(Char::isLetterOrDigit) } ?: "audio"
        val uuid = UUID.randomUUID().toString()
        val f = File(ownDir, "$uuid.$ext")
        try {
            val input = context.contentResolver.openInputStream(uri) ?: error("Couldn't open this file.")
            input.use { inp ->
                f.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val r = inp.read(buf)
                        if (r < 0) break
                        total += r
                        if (total > MAX_BYTES) error("This file is too big (over ${MAX_BYTES / 1_000_000} MB).")
                        out.write(buf, 0, r)
                    }
                }
            }
            val seconds = audioSeconds(f) ?: error("This isn't an audio file Android can play. Try MP3, WAV, FLAC, OGG or M4A.")
            if (seconds < 2) error("This sound is too short to loop (under 2 seconds).")
            OwnSound(OwnSound.PREFIX + uuid, display.substringBeforeLast('.').trim().take(40).ifBlank { "Sound" }, f.name, seconds)
        } catch (e: Throwable) {
            f.delete()
            throw e
        }
    }

    /** Length in seconds if the file has an audio track this tablet can decode. */
    private fun audioSeconds(f: File): Int? {
        val ex = MediaExtractor()
        return try {
            ex.setDataSource(f.path)
            val fmt = (0 until ex.trackCount).map { ex.getTrackFormat(it) }
                .firstOrNull { it.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: return null
            if (MediaCodecList(MediaCodecList.REGULAR_CODECS).findDecoderForFormat(fmt.apply { setString(MediaFormat.KEY_FRAME_RATE, null) }) == null) return null
            if (fmt.containsKey(MediaFormat.KEY_DURATION)) (fmt.getLong(MediaFormat.KEY_DURATION) / 1_000_000).toInt() else 60
        } catch (e: Exception) {
            null
        } finally {
            ex.release()
        }
    }

    private fun readOwn(): List<OwnSound> = runCatching {
        val a = JSONObject(ownIndex.readText()).getJSONArray("sounds")
        (0 until a.length()).map { a.getJSONObject(it) }.map {
            OwnSound(it.getString("id"), it.getString("name"), it.getString("file"), it.optInt("seconds"))
        }.filter { File(ownDir, it.file).exists() }
    }.getOrDefault(emptyList())

    private fun saveOwn() {
        val a = JSONArray()
        _own.value.forEach { a.put(JSONObject().put("id", it.id).put("name", it.name).put("file", it.file).put("seconds", it.seconds)) }
        val text = JSONObject().put("sounds", a).toString()
        scope.launch(Dispatchers.IO) {
            runCatching { writeAtomically(ownIndex) { it.write(text.toByteArray()) } }
                .onFailure { Log.w(TAG, "Couldn't save the list of own sounds", it) }
        }
    }

    companion object {
        private const val TAG = "FocusSounds"
        private const val MAX_BYTES = 300_000_000L
    }
}
