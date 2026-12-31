package io.github.parthkinkar.openink.original

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.R
import io.github.parthkinkar.openink.canvas.PdfLinkFile
import io.github.parthkinkar.openink.export.PdfOriginal
import io.github.parthkinkar.openink.export.ExportLayerGeneration
import io.github.parthkinkar.openink.export.ExportLayersChangedException
import io.github.parthkinkar.openink.export.PdfUpdate
import io.github.parthkinkar.openink.storage.afterSaves
import io.github.parthkinkar.openink.storage.writeAtomically
import io.github.parthkinkar.openink.sync.OpenNotebooks
import io.github.parthkinkar.openink.ui.displayName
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
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Notebooks whose writing is saved into the PDF file they were opened from (`app.originals`), a
 * file anywhere on the tablet that Android let the user pick. Opt in, per PDF. Openink edits its
 * own notebook as always; when the user leaves the notebook or the app, what was written is added
 * to the file ([PdfOriginal]). A file another app changed is never written over without asking.
 */
class OriginalPdfs(private val app: OpeninkApp, private val scope: CoroutineScope) {

    private val file = File(app.noBackupFilesDir, "original_pdfs.json")
    private val runLock = Mutex()
    private val temp = File(app.cacheDir, "original")

    private val _links = MutableStateFlow(load())
    /** By notebook id. */
    val links: StateFlow<Map<String, OriginalLink>> = _links.asStateFlow()

    private val _saving = MutableStateFlow<String?>(null)
    /** The notebook being saved into its file right now. */
    val saving: StateFlow<String?> = _saving.asStateFlow()

    /** While the app is away, open notebooks are saved too. */
    @Volatile private var away = false

    init {
        // After every save of a notebook that isn't open any more, and after Drive sync changed one.
        scope.launch {
            app.library.state.map { s -> _links.value.keys.mapNotNull { id -> s.notebook(id)?.let { id to it.modifiedAt } } }
                .distinctUntilChanged().drop(1).collect { request() }
        }
    }

    private fun load(): Map<String, OriginalLink> = if (!file.exists()) emptyMap() else runCatching { OriginalLink.parseAll(file.readText()) }.getOrDefault(emptyMap())

    @Synchronized private fun change(edit: (Map<String, OriginalLink>) -> Map<String, OriginalLink>) {
        _links.value = edit(_links.value)
        writeAtomically(file) { it.write(OriginalLink.toJson(_links.value.values).toByteArray()) }
    }

    private fun update(id: String, edit: (OriginalLink) -> OriginalLink) = change { m -> m[id]?.let { m + (id to edit(it)) } ?: m }

    // ---- Opening and connecting -------------------------------------------------------------------

    /** What came of connecting a notebook with a file. */
    enum class Connected {
        OK,
        /** Android gave no lasting permission to write there. */
        NOT_WRITABLE,
        /** Another PDF than the notebook's, or changed since it was imported. */
        OTHER_FILE,
        /** Encrypted, or built in a way Openink can't add to. */
        UNSUPPORTED,
    }

    /** The notebook already connected with the PDF at [uri], if there is one. */
    suspend fun find(uri: Uri): String? = withContext(Dispatchers.IO) {
        val known = _links.value.values.filter { app.library.state.value.notebook(it.notebookId) != null }
        known.firstOrNull { it.uri == uri.toString() }?.let { return@withContext it.notebookId }
        if (known.isEmpty()) return@withContext null
        // Another app may name the same file differently, but Openink's mark is in it.
        val mark = runCatching { app.contentResolver.openInputStream(uri)?.use(::lastBytes) }.getOrNull()?.let(PdfUpdate::markOf) ?: return@withContext null
        val name = displayName(app, uri)
        known.firstOrNull { it.notebookId == mark && it.name == name }?.notebookId
    }

    private fun lastBytes(input: InputStream): ByteArray {
        val keep = PdfUpdate.MARK_BYTES
        var end = ByteArray(0)
        val buffer = ByteArray(1 shl 16)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) return end
            end = (end + buffer.copyOf(n)).let { it.copyOfRange(maxOf(0, it.size - keep), it.size) }
        }
    }

    /** Asks Android to let Openink write to [uri] from now on. False when it doesn't. */
    fun keepAccess(uri: Uri): Boolean {
        runCatching { app.contentResolver.takePersistableUriPermission(uri, ACCESS) }
        if (!hasAccess(uri)) return false
        // Some places offer a file for reading only and say so here.
        val flags = runCatching {
            app.contentResolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_FLAGS), null, null, null)?.use { if (it.moveToFirst()) it.getInt(0) else null }
        }.getOrNull()
        if (flags == null || flags and DocumentsContract.Document.FLAG_SUPPORTS_WRITE != 0) return true
        release(uri.toString())
        return false
    }

    private fun hasAccess(uri: Uri) = app.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission && it.isReadPermission }

    private fun release(uri: String) {
        if (_links.value.values.any { it.uri == uri }) return
        runCatching { app.contentResolver.releasePersistableUriPermission(Uri.parse(uri), ACCESS) }
    }

    /**
     * From now on what's written in notebook [id] is saved into [uri], the PDF it was made from.
     * [justImported]: nothing is written yet, so the file is left alone until there is something.
     */
    suspend fun connect(id: String, uri: Uri, justImported: Boolean): Connected = runLock.withLock {
        afterSaves {
            if (!keepAccess(uri)) return@afterSaves Connected.NOT_WRITABLE
            fun refuse(why: Connected) = why.also { release(uri.toString()) }
            val meta = app.library.state.value.notebook(id) ?: return@afterSaves refuse(Connected.OTHER_FILE)
            val assets = app.notebookStore.assetsDir(id)
            val pdfs = app.notebookStore.readInfo(id).pages.mapNotNull { it.imported?.asset }.distinct()
            // One notebook, one file: not for notebooks merged from several PDFs.
            val asset = pdfs.singleOrNull() ?: return@afterSaves refuse(Connected.OTHER_FILE)
            val original = File(assets, asset)
            val same = runCatching { PdfLinkFile(original).use { it.pageCount } == pageCount(original) }.getOrDefault(false)
            if (!same) return@afterSaves refuse(Connected.UNSUPPORTED)
            val content = try { read(uri, original.length()) } catch (e: Exception) { Log.w(TAG, "Can't read", e); return@afterSaves refuse(Connected.NOT_WRITABLE) }
            val untouched = content.size == original.length() && content.hash == content.start
            if (content.start != hash(original) || !untouched && content.mark != id) return@afterSaves refuse(Connected.OTHER_FILE)
            val before = _links.value[id]?.uri
            change {
                it.filterValues { l -> l.uri != uri.toString() } + (id to OriginalLink(
                    id, uri.toString(), displayName(app, uri) ?: "PDF", asset, original.length(), content.hash, signature(uri),
                    stamp = if (justImported) meta.modifiedAt else 0,
                ))
            }
            if (before != null && before != uri.toString()) release(before)
            Connected.OK
        }
    }.also { if (it == Connected.OK && !justImported) request(now = id) }

    /** Stops saving into the file, which stays as it is. */
    fun disconnect(id: String) {
        val link = _links.value[id] ?: return
        scope.launch(Dispatchers.IO) { change { it - id }; release(link.uri) }
    }

    /** Puts the PDF back as it was before Openink wrote into it, and stops saving there. */
    suspend fun restore(id: String): Boolean = runLock.withLock {
        withContext(Dispatchers.IO) {
            val link = _links.value[id] ?: return@withContext false
            val original = File(app.notebookStore.assetsDir(id), link.asset)
            try {
                update(id) { it.copy(writing = true) }
                writeAll(Uri.parse(link.uri), original)
                check(read(Uri.parse(link.uri)).hash == hash(original)) { "The file is different after writing" }
                change { it - id }
                release(link.uri)
                true
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.w(TAG, "Restoring failed", e)
                false
            }
        }
    }

    // ---- Saving ----------------------------------------------------------------------------------

    /** The app was left (or is back). */
    fun setAway(value: Boolean) {
        away = value
        if (value) request()
    }

    private fun dueNow(): List<OriginalLink> {
        val library = app.library.state.value
        return _links.value.values.filter { l -> library.notebook(l.notebookId)?.let { l.due(it.modifiedAt) } == true && (away || l.notebookId !in OpenNotebooks.ids) }
    }

    /** Saves what's due, in the background; [now]: this notebook in any case, open or not. */
    fun request(now: String? = null) {
        if (_links.value.isEmpty()) return
        scope.launch {
            afterSaves {} // the notebook's own files first; they also say whether anything changed
            if (now == null && dueNow().isEmpty()) return@launch
            withContext(Dispatchers.IO) {
                now?.let { id -> asked += id }
                val wm = WorkManager.getInstance(app)
                val running = runCatching { wm.getWorkInfosForUniqueWork(WORK).get().any { it.state == WorkInfo.State.RUNNING } }.getOrDefault(false)
                val work = OneTimeWorkRequestBuilder<OriginalPdfWorker>().setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                    .setBackoffCriteria(androidx.work.BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build()
                wm.enqueueUniqueWork(WORK, if (running) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.REPLACE, work)
            }
        }
    }

    private val asked: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** One run, from [OriginalPdfWorker]. False: try again later. */
    suspend fun runNow(): Boolean {
        var good = true
        val first = asked.toList().also { asked.removeAll(it.toSet()) }
        for (id in (first + dueNow().map { it.notebookId }).distinct()) if (!save(id)) good = false
        return good
    }

    /**
     * Saves notebook [id] into its file. [force]: also over changes another app made. Returns false
     * when it's worth trying again later.
     */
    suspend fun save(id: String, force: Boolean = false): Boolean = runLock.withLock {
        val link = _links.value[id] ?: return true
        val meta = app.library.state.value.notebook(id) ?: return true
        _saving.value = id
        val out = File(temp, "$id.pdf")
        try {
            afterSaves {
                val generation = ExportLayerGeneration(id)
                val uri = Uri.parse(link.uri)
                if (!hasAccess(uri)) throw SecurityException("No permission any more")
                val current = read(uri)
                val known = current.hash == link.hash
                if (!known && !link.writing && !force) { update(id) { it.copy(problem = Problem.CHANGED) }; return@afterSaves true }
                temp.mkdirs()
                val original = File(app.notebookStore.assetsDir(id), link.asset)
                val more = File(temp, "$id.more")
                try {
                    original.copyTo(out, overwrite = true)
                    if (PdfOriginal.addition(app.notebookStore, id, link.asset, temp, more)) FileOutputStream(out, true).use { o -> more.inputStream().use { it.copyTo(o) } }
                } finally { more.delete() }
                // Android must be able to open it, with every page, before it goes anywhere near the file.
                val pages = app.notebookStore.readInfo(id).pages.size
                check(pageCount(out) == pages) { "The new PDF has the wrong pages" }
                val hash = hash(out)
                generation.validate()
                if (hash != current.hash) {
                    update(id) { it.copy(writing = true) }
                    // The original's bytes are in the file already: only what follows them is replaced.
                    if (!known || !writeEnd(uri, out, link.baseSize, current.size)) writeAll(uri, out)
                    if (read(uri).hash != hash) throw IOException("The file is different after writing")
                    // We did write this version successfully, even if a new layer decision
                    // has already made it stale. Record the actual hash without advancing
                    // the notebook stamp so retry still detects unrelated external changes.
                    update(id) { it.copy(hash = hash, seen = signature(uri), writing = false) }
                }
                // A concurrent hide/restore during the external write is not a completed update.
                // Keep the editable source unchanged; the worker will render its latest state.
                generation.validate()
                update(id) { it.copy(name = displayName(app, uri) ?: it.name, hash = hash, seen = signature(uri), stamp = meta.modifiedAt, writing = false, savedAt = System.currentTimeMillis(), problem = null) }
                true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Saving into the original PDF failed", e)
            val lost = e is SecurityException || e is FileNotFoundException
            withContext(Dispatchers.IO) { update(id) { it.copy(problem = if (lost) Problem.NO_ACCESS else Problem.FAILED) } }
            (e !is IOException && e !is ExportLayersChangedException) || lost
        } finally {
            out.delete()
            _saving.value = null
        }
    }

    /**
     * Looks at the file when its notebook is opened: whether it's still there and still as Openink
     * left it. Changes [links] when not.
     */
    suspend fun look(id: String) = runLock.withLock {
        withContext(Dispatchers.IO) {
            val link = _links.value[id] ?: return@withContext
            val uri = Uri.parse(link.uri)
            val problem = try {
                if (!hasAccess(uri)) throw SecurityException("No permission any more")
                when {
                    link.writing -> link.problem
                    link.seen.isNotEmpty() && link.seen == signature(uri) && link.problem != Problem.CHANGED -> link.problem.takeIf { it == Problem.FAILED }
                    read(uri).hash == link.hash -> link.problem.takeIf { it == Problem.FAILED }
                    else -> Problem.CHANGED
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.w(TAG, "Can't reach the original PDF", e)
                Problem.NO_ACCESS
            }
            // Android follows a file that was renamed or moved.
            val name = displayName(app, uri) ?: link.name
            if (problem != link.problem || name != link.name) update(id) { it.copy(problem = problem, name = name) }
        }
    }

    // ---- Files ------------------------------------------------------------------------------------

    /** [hash] of everything, [start] of the first bytes asked for, [mark]: the notebook whose writing is in it. */
    private class Content(val size: Long, val hash: String, val start: String, val mark: String?)

    private fun read(uri: Uri, first: Long = 0): Content {
        val input = app.contentResolver.openInputStream(uri) ?: throw FileNotFoundException("Can't open the file")
        return input.use {
            val all = MessageDigest.getInstance("SHA-256")
            val start = MessageDigest.getInstance("SHA-256")
            var end = ByteArray(0)
            var size = 0L
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val n = it.read(buffer)
                if (n < 0) break
                all.update(buffer, 0, n)
                if (size < first) start.update(buffer, 0, minOf(n.toLong(), first - size).toInt())
                end = (end + buffer.copyOf(n)).let { b -> b.copyOfRange(maxOf(0, b.size - PdfUpdate.MARK_BYTES), b.size) }
                size += n
            }
            Content(size, hex(all), hex(start), PdfUpdate.markOf(end))
        }
    }

    private fun hash(f: File): String = f.inputStream().use { input ->
        val d = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(1 shl 16)
        while (true) { val n = input.read(buffer); if (n < 0) break; d.update(buffer, 0, n) }
        hex(d)
    }

    private fun hex(d: MessageDigest) = d.digest().joinToString("") { "%02x".format(it) }

    /** Size and date of the file, "" if they aren't told. */
    private fun signature(uri: Uri): String = runCatching {
        app.contentResolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0) && !c.isNull(1)) "${c.getLong(0)}:${c.getLong(1)}" else ""
        }
    }.getOrNull().orEmpty()

    private fun pageCount(f: File): Int = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { fd -> PdfRenderer(fd).use { it.pageCount } }

    /** Replaces what follows the first [from] bytes. False when the file's place can't do that (cloud storage). */
    private fun writeEnd(uri: Uri, content: File, from: Long, size: Long): Boolean {
        val fd = runCatching { app.contentResolver.openFileDescriptor(uri, "rw") }.getOrNull() ?: return false
        return fd.use {
            FileOutputStream(it.fileDescriptor).use { out ->
                val target = out.channel
                if (runCatching { target.size() != size || target.position(from).position() != from }.getOrDefault(true)) return false
                FileInputStream(content).use { input -> input.channel.position(from); input.copyTo(out) }
                target.truncate(content.length())
                it.fileDescriptor.sync()
            }
            true
        }
    }

    private fun writeAll(uri: Uri, content: File) {
        val out = app.contentResolver.openOutputStream(uri, "rwt") ?: throw FileNotFoundException("Can't open the file")
        out.use { o -> content.inputStream().use { it.copyTo(o) } }
    }

    private companion object {
        const val TAG = "OpeninkOriginal"
        const val WORK = "openink-original-pdf"
        const val ACCESS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    }
}

/** Saves into original PDFs in the background, so it finishes after the app was left. */
class OriginalPdfWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun getForegroundInfo(): ForegroundInfo {
        val nm = applicationContext.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) nm.createNotificationChannel(NotificationChannel(CHANNEL, "Original PDFs", NotificationManager.IMPORTANCE_MIN))
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_sync).setContentTitle("Saving into your PDF")
            .setProgress(0, 0, true).setOngoing(true).setSilent(true).build()
        return ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    override suspend fun doWork(): Result {
        runCatching { setForeground(getForegroundInfo()) }.onFailure { if (it is CancellationException) throw it }
        return if ((applicationContext as OpeninkApp).originals.runNow()) Result.success() else Result.retry()
    }

    private companion object {
        const val CHANNEL = "original-pdf"
        const val NOTIFICATION_ID = 7303
    }
}
