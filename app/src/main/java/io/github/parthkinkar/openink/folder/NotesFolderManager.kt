package io.github.parthkinkar.openink.folder

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.R
import io.github.parthkinkar.openink.export.PdfExporter
import io.github.parthkinkar.openink.canvas.PendingLayerReads
import io.github.parthkinkar.openink.graph.GraphStore
import io.github.parthkinkar.openink.model.LayerRegistry
import io.github.parthkinkar.openink.model.NotebookMeta
import io.github.parthkinkar.openink.model.newId
import io.github.parthkinkar.openink.settings.DrivePdfQuality
import io.github.parthkinkar.openink.storage.DiskDispatcher
import io.github.parthkinkar.openink.storage.LibraryRepository
import io.github.parthkinkar.openink.storage.NotebookZip
import io.github.parthkinkar.openink.storage.TaskStore
import io.github.parthkinkar.openink.storage.afterSaves
import io.github.parthkinkar.openink.storage.writeAtomically
import io.github.parthkinkar.openink.sync.OpenNotebooks
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * The optional notes folder (`app.notesFolder`): every notebook is also saved in a folder the user
 * picked, for Syncthing, a NAS or an SD card, without any account. Off until a folder is picked in
 * Settings → Storage & privacy or on the empty library. The work is [NotesFolderEngine]'s; this
 * decides when it runs (WorkManager, like Drive sync) and tells Settings how it went.
 */
class NotesFolderManager(private val app: OpeninkApp, private val scope: CoroutineScope) {

    data class Status(
        val enabled: Boolean = false,
        val label: String = "",
        val pdfCopies: Boolean = true,
        val running: Boolean = false,
        val done: Int = 0,
        val total: Int = 0,
        val lastSaved: Long = 0,
        val error: String? = null,
        /** The folder must be picked again (access lost, or another tablet uses it). */
        val pickAgain: Boolean = false,
        /** Data folders left over from before 2.17.1, that the user may remove. */
        val oldCopies: Int = 0,
    )

    private val file = File(app.noBackupFilesDir, "notes_folder.json")
    private val deviceFile = File(app.noBackupFilesDir, "notes_folder_device")
    private val lock = Any()
    private val runLock = Mutex()
    @Volatile private var current: NotesFolderState? = load()

    private val _status = MutableStateFlow(statusOf(current))
    val status: StateFlow<Status> = _status.asStateFlow()

    /** A random id for this installation: tells this tablet's folder from another tablet's. */
    private val device: String by lazy {
        runCatching { deviceFile.readText() }.getOrNull()?.takeIf { it.isNotBlank() } ?: newId().also { id -> writeAtomically(deviceFile) { it.write(id.toByteArray()) } }
    }

    /** "Motorola XT2571-1": shown when the folder is picked on another tablet. */
    private val deviceName: String get() {
        val maker = Build.BRAND.orEmpty().replaceFirstChar { it.uppercase() }
        val model = Build.MODEL.orEmpty()
        return (if (model.startsWith(maker, ignoreCase = true)) model else "$maker $model").trim().ifEmpty { "Android tablet" }
    }

    init {
        // Every change counts, whoever made it (the user, Drive sync, Todoist).
        fun watch(changes: kotlinx.coroutines.flow.Flow<Any?>) = scope.launch { changes.distinctUntilChanged().drop(1).collect { request(EDIT_DELAY_MS) } }
        watch(app.library.state.map { s -> Triple(s.folders, s.notebooks, s.tags) })
        watch(app.tasks.state.map { it.rev })
        watch(app.graph.store.state.map { it.rev })
        watch(app.elements.state.map { it.rev })
        if (current?.refresh == true) request(EDIT_DELAY_MS)
    }

    private fun load(): NotesFolderState? = if (!file.exists()) null else runCatching { NotesFolderState.parse(JSONObject(file.readText())) }.getOrNull()
        // Only Android 16 hides folders.
        ?.also { if (Build.VERSION.SDK_INT < 36) it.refresh = false }

    private fun persist(st: NotesFolderState) = synchronized(lock) {
        if (st === current) writeAtomically(file) { it.write(st.toJson().toString().toByteArray()) }
    }

    private fun statusOf(st: NotesFolderState?, running: Boolean = false, pickAgain: Boolean = false) =
        if (st == null) Status() else Status(true, st.label, st.pdfCopies, running, 0, 0, st.lastSaved, st.error, pickAgain, maxOf(st.copies, 0))

    private fun engine(tree: Uri) = NotesFolderEngine(SafTree(app.contentResolver, tree), Source(), device, deviceName, File(app.cacheDir, "notes_folder"))

    // ---- Picking a folder --------------------------------------------------------------------

    /** A folder just picked: what's in it, and the engine that looked. */
    class Pick internal constructor(val tree: Uri, val label: String, internal val engine: NotesFolderEngine, val found: NotesFolderEngine.Found?)

    suspend fun look(tree: Uri): Pick = withContext(Dispatchers.IO) {
        // Android forgets the permission at the next restart unless it's kept.
        app.contentResolver.takePersistableUriPermission(tree, ACCESS)
        runLock.withLock {
            val engine = engine(tree)
            Pick(tree, SafTree.label(app.contentResolver, tree), engine, engine.look())
        }
    }

    /** The user didn't go on with [tree]. */
    fun forget(tree: Uri) {
        if (current?.tree != tree.toString()) release(tree)
    }

    private fun release(tree: Uri) {
        runCatching { app.contentResolver.releasePersistableUriPermission(tree, ACCESS) }
    }

    suspend fun restore(pick: Pick, incomplete: Boolean, progress: (Int, String) -> Unit): List<NotesFolderEngine.Failed> = withContext(Dispatchers.IO) {
        runLock.withLock { pick.engine.restore(pick.found ?: return@withLock emptyList(), incomplete, progress) }.also { app.sync.requestSync(0) }
    }

    /** From now on notes are saved in [pick]; the folder's own copies of [aside] go to its "Deleted" folder. */
    suspend fun connect(pick: Pick, aside: Collection<String> = emptyList()) = withContext(Dispatchers.IO) {
        runLock.withLock {
            val before = current
            val st = NotesFolderState(pick.tree.toString(), pick.label, pdfCopies = before?.pdfCopies ?: true)
            pick.found?.let { found ->
                if (aside.isNotEmpty()) pick.engine.setAside(st, found, aside)
                pick.engine.adopt(st, found, except = aside)
            }
            current = st
            persist(st)
            if (before != null && before.tree != st.tree) release(Uri.parse(before.tree))
            _status.value = statusOf(st)
        }
        val periodic = PeriodicWorkRequestBuilder<NotesFolderWorker>(24, TimeUnit.HOURS).setInputData(workDataOf(FULL to true)).setInitialDelay(24, TimeUnit.HOURS).build()
        WorkManager.getInstance(app).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, periodic)
        request(0)
    }

    /** Stops saving there. Everything in the folder stays. */
    fun stop() {
        val st = current ?: return
        current = null
        WorkManager.getInstance(app).apply { cancelUniqueWork(ONE_TIME); cancelUniqueWork(PERIODIC) }
        synchronized(lock) { file.delete() }
        release(Uri.parse(st.tree))
        _status.value = Status()
    }

    fun setPdfCopies(on: Boolean) {
        val st = current ?: return
        st.pdfCopies = on
        _status.value = _status.value.copy(pdfCopies = on)
        scope.launch(Dispatchers.IO) { persist(st) }
        request(0)
    }

    // ---- Old copies --------------------------------------------------------------------------

    /** The old copies in the folder, or null when there are none. */
    suspend fun oldCopies(): NotesFolderEngine.OldCopies? = withContext(Dispatchers.IO) {
        val st = current ?: return@withContext null
        runLock.withLock { engine(Uri.parse(st.tree)).oldCopies() }
    }

    suspend fun sizeOf(copies: NotesFolderEngine.OldCopies): Long = withContext(Dispatchers.IO) {
        engine(Uri.parse((current ?: return@withContext 0).tree)).sizeOf(copies)
    }

    /** Deletes the old copies for good. They're looked for again: the folder may have changed. */
    suspend fun removeOldCopies(progress: (done: Int, total: Int) -> Unit) = withContext(Dispatchers.IO) {
        val st = current ?: return@withContext
        runLock.withLock {
            val engine = engine(Uri.parse(st.tree))
            try {
                engine.oldCopies()?.let { c -> engine.remove(c) { progress(it, c.count) } }
            } finally {
                runCatching { st.copies = engine(Uri.parse(st.tree)).oldCopies()?.count ?: 0 }
                persist(st)
                if (st === current) _status.value = statusOf(st)
            }
        }
    }

    // ---- Deleted notebooks -------------------------------------------------------------------

    suspend fun deleted(): List<NotesFolderEngine.DeletedNotebook> = withContext(Dispatchers.IO) {
        val st = current ?: return@withContext emptyList()
        runLock.withLock { engine(Uri.parse(st.tree)).deleted() }
    }

    suspend fun undelete(d: NotesFolderEngine.DeletedNotebook) = withContext(Dispatchers.IO) {
        val st = current ?: return@withContext
        runLock.withLock { engine(Uri.parse(st.tree)).undelete(d) }
        app.sync.requestSync(0)
    }

    // ---- Running -----------------------------------------------------------------------------

    /** Saves [delayMs] from now (a later call pushes it back). [full]: also checks every file. */
    fun request(delayMs: Long, full: Boolean = false) {
        if (!_status.value.enabled) return
        scope.launch(Dispatchers.IO) {
            val wm = WorkManager.getInstance(app)
            val states = runCatching { wm.getWorkInfosForUniqueWork(ONE_TIME).get().map { it.state } }.getOrDefault(emptyList())
            val policy = if (WorkInfo.State.RUNNING in states) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.REPLACE
            val work = OneTimeWorkRequestBuilder<NotesFolderWorker>().setInputData(workDataOf(FULL to full)).apply {
                if (delayMs > 0) setInitialDelay(delayMs, TimeUnit.MILLISECONDS) else setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            }.build()
            wm.enqueueUniqueWork(ONE_TIME, policy, work)
        }
    }

    /** One run, from [NotesFolderWorker]. False: try again later. */
    suspend fun runNow(full: Boolean): Boolean = runLock.withLock {
        val st = current ?: return true
        fun failed(text: String, pickAgain: Boolean) {
            st.error = text
            persist(st)
            if (st === current) _status.value = statusOf(st, pickAgain = pickAgain)
        }
        val tree = Uri.parse(st.tree)
        if (app.contentResolver.persistedUriPermissions.none { it.uri == tree && it.isWritePermission }) {
            failed("Openink can't open this folder any more. Choose it again.", pickAgain = true)
            return true
        }
        _status.value = statusOf(st, running = true)
        try {
            val waiting = withContext(Dispatchers.IO) {
                engine(tree).save(st, full, persist = { persist(st) }) { done, total -> if (st === current) _status.value = statusOf(st, running = true).copy(done = done, total = total) }
            }
            if (st === current) _status.value = statusOf(st)
            if (waiting) request(PDF_WAIT_MS)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: OtherTablet) {
            failed("Another tablet (${e.name}) saves its notes here now. Choose another folder for this one.", pickAgain = true)
            true
        } catch (e: NewerFormat) {
            failed("A newer version of Openink saved this folder. Update Openink on this tablet.", pickAgain = false)
            true
        } catch (e: IOException) {
            Log.w("OpeninkFolder", "Saving to the notes folder failed", e)
            failed("Couldn't save: ${e.message ?: "the folder can't be reached"}. Openink will try again.", pickAgain = false)
            false
        } catch (e: Exception) {
            Log.e("OpeninkFolder", "Saving to the notes folder failed", e)
            failed("Couldn't save: ${e.message ?: e.javaClass.simpleName}", pickAgain = false)
            true
        } finally {
            _status.value.let { if (it.running) _status.value = it.copy(running = false) }
        }
    }

    private inner class Source : NotesSource {
        private val store = app.notebookStore
        override fun library() = app.library.state.value
        override fun notebookDir(id: String) = store.notebookDir(id)
        override suspend fun zip(id: String, to: File, about: String) = withContext(DiskDispatcher) { NotebookZip.zip(store.notebookDir(id), to, about) }
        override suspend fun pdf(id: String, to: File, layers: LayerRegistry): Boolean = afterSaves {
            runCatching {
                val info = store.readInfo(id)
                val original = PdfExporter.untouchedOriginal(store, id, info, expectedLayers = layers)
                if (original != null) original.copyTo(to, overwrite = true)
                else {
                    // Imported pages become pictures, which take a lot of space: long PDFs less sharp.
                    // (The original PDF is in the data folder anyway.)
                    val quality = if (info.pages.count { it.pdf != null } > LONG_PDF) DrivePdfQuality.SMALLEST else DrivePdfQuality.SMALLER
                    to.outputStream().use { PdfExporter.export(store, id, PdfExporter.Options(pdfPagePxPerPt = quality.pxPerPt, expectedLayers = layers), it) }
                }
                check(store.readLayers(id) == layers) { "Layers changed while drawing the PDF copy" }
            }
                .onFailure { Log.w("OpeninkFolder", "PDF copy failed", it) }.isSuccess
        }
        override fun writing(meta: NotebookMeta) = meta.id in OpenNotebooks.ids && System.currentTimeMillis() - meta.modifiedAt < PDF_WAIT_MS
        override fun recording(id: String) = id in OpenNotebooks.recording
        override fun extras() = buildMap {
            val tasks = app.tasks.state.value
            if (tasks.tasks.isNotEmpty() || tasks.lists.isNotEmpty() || tasks.deleted.isNotEmpty()) put(NotesFolderEngine.TASKS, TaskStore.toJson(tasks).toString())
            val graph = app.graph.store.state.value
            if (graph.terms.isNotEmpty()) put(NotesFolderEngine.GRAPH, GraphStore.toJson(graph).toString())
            val elements = app.elements.state.value
            if (app.elements.ready && (elements.packs.isNotEmpty() || elements.items.isNotEmpty() || elements.builtInUse.isNotEmpty())) put(NotesFolderEngine.ELEMENTS, elements.toJson().toString())
        }

        override fun elementFiles() = if (app.elements.ready) app.elements.backupFiles() else null
        override fun elementTarget(path: String) = app.elements.restoreTarget(path)

        override suspend fun unzip(zip: File, id: String) = withContext(DiskDispatcher) {
            val token = PendingLayerReads.begin(id)
            app.ai.invalidateForReplacement(id)
            NotebookZip.unzip(zip, store.notebookDir(id))
            // If installation throws, keep derived readers guarded until a successful save.
            PendingLayerReads.saved(id, token)
        }
        override suspend fun addFoldersAndTags(from: LibraryRepository.State) =
            withContext(Dispatchers.Main) { app.library.mergeFromSync(from, adoptRemote = false, deleted = emptySet()) }
        override suspend fun addNotebook(meta: NotebookMeta) = withContext(Dispatchers.Main) { app.library.upsertFromSync(meta) }
        override suspend fun mergeExtra(name: String, contents: String) = withContext(Dispatchers.Main) {
            when (name) {
                NotesFolderEngine.TASKS -> app.tasks.merge(TaskStore.parse(JSONObject(contents)))
                NotesFolderEngine.GRAPH -> app.graph.store.merge(GraphStore.parse(JSONObject(contents)))
                NotesFolderEngine.ELEMENTS -> withContext(DiskDispatcher) { app.elements.merge(contents) }
            }
            Unit
        }
        override suspend fun discard(id: String) {
            if (library().notebook(id) == null) withContext(DiskDispatcher) { store.deleteNotebook(id) }
        }
    }

    companion object {
        const val EDIT_DELAY_MS = 30_000L
        /** PDF copies of an open notebook wait until it hasn't changed for this long. */
        private const val PDF_WAIT_MS = 5 * 60_000L
        /** After closing a notebook: its PDF copy waited for that. */
        const val CLOSE_DELAY_MS = 5_000L
        private const val LONG_PDF = 100
        internal const val FULL = "full"
        private const val ONE_TIME = "openink-folder"
        private const val PERIODIC = "openink-folder-daily"
        private const val ACCESS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    }
}

/** Saves to the notes folder in the background (see [io.github.parthkinkar.openink.sync.SyncWorker] for the notification). */
class NotesFolderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun getForegroundInfo(): ForegroundInfo {
        val nm = applicationContext.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) nm.createNotificationChannel(NotificationChannel(CHANNEL, "Notes folder", NotificationManager.IMPORTANCE_MIN))
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_sync).setContentTitle("Saving to your notes folder")
            .setProgress(0, 0, true).setOngoing(true).setSilent(true).build()
        return ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    override suspend fun doWork(): Result {
        runCatching { setForeground(getForegroundInfo()) }.onFailure { if (it is CancellationException) throw it }
        return if ((applicationContext as OpeninkApp).notesFolder.runNow(inputData.getBoolean(NotesFolderManager.FULL, false))) Result.success() else Result.retry()
    }

    private companion object {
        const val CHANNEL = "notes-folder"
        const val NOTIFICATION_ID = 7302
    }
}
