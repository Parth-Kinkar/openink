package io.github.parthkinkar.openink.sync

import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.audio.Recording
import io.github.parthkinkar.openink.canvas.PendingLayerReads
import io.github.parthkinkar.openink.export.PdfExporter
import io.github.parthkinkar.openink.model.NotebookMeta
import io.github.parthkinkar.openink.model.PageTemplate
import io.github.parthkinkar.openink.model.newId
import io.github.parthkinkar.openink.storage.LayerStore
import io.github.parthkinkar.openink.storage.NotebookStore
import io.github.parthkinkar.openink.storage.NotebookZip
import io.github.parthkinkar.openink.storage.DiskDispatcher
import io.github.parthkinkar.openink.storage.afterSaves
import io.github.parthkinkar.openink.focus.FocusHistory
import io.github.parthkinkar.openink.graph.GraphStore
import io.github.parthkinkar.openink.settings.SettingsSync
import io.github.parthkinkar.openink.storage.LibraryRepository
import io.github.parthkinkar.openink.storage.TaskStore
import io.github.parthkinkar.openink.storage.FontStore
import io.github.parthkinkar.openink.storage.TemplateStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * One sync run between this device and the user's Google Drive.
 *
 * Drive layout (all inside one visible "Openink" folder):
 * - a PDF copy of every notebook, in the same folders as in the library;
 * - "Openink data (don't edit)": one `<id>.openink` zip per notebook (its files, without
 *   assets), `library.json` (folders, titles, deleted ids), and `assets/` (imported PDFs and
 *   pictures, uploaded once each since they never change).
 *
 * Rules: a notebook changed on one side only is copied to the other. Changed on both sides: both
 * are kept (the other device's version arrives as a copy). Deleting moves Drive's copy to the bin;
 * other devices delete it when it's unchanged there. A notebook open in the editor is never
 * replaced or deleted underneath the user; that waits for the next run.
 */
class SyncEngine(
    private val app: OpeninkApp,
    private val st: SyncState,
    private val save: () -> Unit,
    /** Bytes moved to and from Drive so far, of about how many this run (for the Settings card). */
    private val progress: (done: Long, total: Long) -> Unit = { _, _ -> },
) {

    private val store get() = app.notebookStore
    private val library get() = app.library

    /** Within one run: every PDF copy in Drive by notebook id, and resolved PDF folders. */
    private var pdfCopies: MutableMap<String, DriveApi.DFile>? = null
    private val resolvedFolders = mutableMapOf<String, String>()

    private fun pdfCopies(drive: DriveApi) = pdfCopies ?: drive.list("appProperties has { key='$KIND' and value='pdf' }")
        .mapNotNull { f -> f.props["notebookId"]?.let { it to f } }.toMap().toMutableMap().also { pdfCopies = it }

    /** Drive's PDF copies are drawn plain (no paper colour or lines): Settings → Google Drive. */
    private val plainPdf = !app.settings.state.value.drivePdfTemplate
    /** How sharp imported PDF pages are in them: Settings → Google Drive. */
    private val quality = app.settings.state.value.drivePdfQuality

    /** The PDF copy has to be drawn again (setting changed, or the last run stopped before it was up). */
    private fun pdfStale(id: String, known: SyncState.Synced): Boolean {
        if (known.pdfPlain != plainPdf || known.pdfOf != known.localModifiedAt) return true
        if (known.pdfHiddenLayers != LayerStore.hiddenLayerIds(store.notebookDir(id))) return true
        if (known.pdfQuality == quality.name) return false
        // Only imported PDF pages change with the quality: other notebooks just take the new setting.
        if (store.assetsDir(id).listFiles()?.any { it.name.endsWith(".pdf", ignoreCase = true) } == true) return true
        known.pdfQuality = quality.name
        return false
    }

    suspend fun run(drive: DriveApi) = withContext(Dispatchers.IO) {
        bytesDone = 0; bytesTotal = 0; estimated.clear()
        drive.onBytes = { n -> bytesDone += n; report() }
        // Files left from earlier runs, except the one an unfinished upload is still sending.
        File(app.cacheDir, "sync").listFiles()?.forEach { if (it.path != st.upload?.file) it.delete() }
        ensureFolders(drive)
        val dataFiles = drive.children(st.dataId!!)
        val remoteZips = dataFiles.filter { it.props[KIND] == "notebook" }.mapNotNull { f -> f.props["notebookId"]?.let { it to f } }.toMap()
        val remoteLibFile = dataFiles.firstOrNull { it.props[KIND] == "library" }
        val remoteLibJson = remoteLibFile?.let { JSONObject(drive.downloadText(it.id)) }
        val remoteLib = remoteLibJson?.let { LibraryRepository.parse(it) }
        remoteLibJson?.optJSONArray("deleted")?.let { a -> for (i in 0 until a.length()) st.tombstones += a.getString(i) }

        // 0. Folders and tags deleted here since the last run (in the last synced library, missing now).
        //    A folder or tag Drive still lists as live and that wasn't deleted here is no longer
        //    deleted: another device kept it (it still had notebooks changed there).
        val before = library.state.value
        val liveHere = before.folders.map { it.id }.toSet() + before.tags.map { it.id }
        val deletedHere = (st.syncedItems.orEmpty() - liveHere) + st.deletedItems.filter { it !in liveHere }
        st.tombstones += deletedHere
        remoteLib?.let { r -> (r.folders.map { it.id } + r.tags.map { it.id }).forEach { id -> if (id !in deletedHere) st.tombstones -= id } }

        // 1. Folders and titles from other devices.
        if (remoteLib != null) {
            val remoteChanged = remoteLibFile.md5 != st.libraryMd5
            val localChanged = library.state.value.rev != st.pushedRev
            val deleted = st.tombstones.toSet()
            withContext(Dispatchers.Main) { library.mergeFromSync(remoteLib, adoptRemote = remoteChanged && !localChanged, deleted = deleted) }
        }

        // 2. Notebooks deleted on another device.
        for (id in st.tombstones.toList()) {
            val local = library.state.value.notebook(id) ?: continue
            val known = st.notebooks[id]
            val unchanged = known != null && local.modifiedAt == known.localModifiedAt
            if (unchanged && !OpenNotebooks.busy(id)) {
                withContext(Dispatchers.Main) { library.deleteFromSync(id) }
                st.notebooks.remove(id)
                save()
            } else {
                st.tombstones.remove(id) // changed here since: keep it, and upload it again below
                known?.zipId = null
            }
        }

        // 2b. Folders and tags deleted on another device. A folder that still holds something
        //     (a notebook changed here, a folder made here) stays, and goes back to Drive.
        run {
            val now = library.state.value
            val doomed = now.folders.filter { it.id in st.tombstones }
            val keep = doomed.filter { f ->
                val sub = now.subtreeIds(f.id)
                now.notebooks.any { it.folderId in sub } || sub.any { it !in st.tombstones }
            }.map { it.id }.toSet()
            st.tombstones -= keep
            val folders = doomed.map { it.id }.toSet() - keep
            val tags = now.tags.map { it.id }.filter { it in st.tombstones }.toSet()
            if (folders.isNotEmpty() || tags.isNotEmpty()) withContext(Dispatchers.Main) { library.removeFromSync(folders, tags) }
            save()
        }

        libraryFileId = remoteLibFile?.id
        libraryJson = remoteLibJson?.toString()
        libraryMd5 = remoteLibFile?.md5
        // Deletes and the library go to Drive before the slow part (big notebooks can take long
        // enough for Android to stop the run), so a stopped run doesn't bring them back.
        sendDeletes(drive, remoteZips)
        pushLibrary(drive)
        syncTasks(drive, dataFiles.firstOrNull { it.props[KIND] == "tasks" })
        syncGraph(drive, dataFiles.firstOrNull { it.props[KIND] == "graph" })
        syncFocus(drive, dataFiles.firstOrNull { it.props[KIND] == "focus" })
        syncTemplates(drive, dataFiles)
        syncFonts(drive, dataFiles)
        syncSettings(drive, dataFiles)

        // About how many bytes this run moves, for the progress shown in Settings. Pictures and
        // PDFs of downloads, and the PDF copies of uploads, are added once they're known.
        for ((id, zip) in remoteZips) {
            if (id in st.pendingDeletes || id in st.tombstones || OpenNotebooks.busy(id)) continue
            val stamp = zip.props["stamp"] ?: zip.md5
            val local = library.state.value.notebook(id)
            val known = st.notebooks[id]
            val needed = when {
                local == null -> known == null
                known == null -> stamp != local.modifiedAt.toString()
                else -> stamp != known.remoteStamp
            }
            if (needed) bytesTotal += zip.size
        }
        estimateUploads()
        report(force = true)

        // 3. Notebooks added or changed on another device.
        for ((id, zip) in remoteZips) {
            if (id in st.pendingDeletes || id in st.tombstones) continue
            val stamp = zip.props["stamp"] ?: zip.md5
            val local = library.state.value.notebook(id)
            val known = st.notebooks[id]
            val remoteMeta = remoteLib?.notebook(id)
            when {
                local == null && known == null -> download(drive, id, zip, stamp, remoteMeta, asCopy = false)
                local == null -> st.pendingDeletes += id // deleted here while sync was off or interrupted
                OpenNotebooks.busy(id) -> Unit // try again after the notebook is closed
                known == null -> {
                    // Same notebook on both sides but no record (e.g. reconnected): equal → just remember it.
                    if (stamp == local.modifiedAt.toString()) {
                        st.notebooks[id] = SyncState.Synced(zip.id, null, local.modifiedAt, stamp)
                    } else {
                        download(drive, id, zip, stamp, remoteMeta, asCopy = true)
                        st.notebooks[id] = SyncState.Synced(zip.id, null, -1, stamp) // local wins: upload below
                    }
                }
                stamp != known.remoteStamp -> {
                    if (local.modifiedAt == known.localModifiedAt) {
                        download(drive, id, zip, stamp, remoteMeta ?: local, asCopy = false)
                    } else {
                        // Changed on both devices: keep both.
                        download(drive, id, zip, stamp, remoteMeta ?: local, asCopy = true)
                        known.remoteStamp = stamp // so this device's version replaces Drive's below
                    }
                }
            }
            save()
        }
        // Drive's copy disappeared without a delete record (e.g. removed by hand): upload it again.
        for ((id, known) in st.notebooks) if (known.zipId != null && id !in remoteZips) known.zipId = null

        // 4. Upload what changed here.
        estimateUploads()
        report(force = true)
        val lib = library.state.value
        for (meta in lib.notebooks) {
            if (meta.id in st.tombstones) continue
            val known = st.notebooks[meta.id]
            if (known == null || known.zipId == null || meta.modifiedAt != known.localModifiedAt) {
                upload(drive, meta, known)
            } else if (pdfStale(meta.id, known)) {
                uploadPdf(drive, meta, known)
            } else {
                placePdf(drive, meta, known)
            }
            save()
        }

        // 4b. Audio recordings, last: they're big, and the notes themselves are safe by now.
        syncRecordings(drive)

        // 5 + 6 again, for what changed meanwhile.
        sendDeletes(drive, remoteZips)
        pushLibrary(drive)
        st.lastSync = System.currentTimeMillis()
        st.lastError = null
        save()
    }

    /** 5. Moves notebooks deleted here to Drive's bin, and the PDF folders of deleted folders. */
    private fun sendDeletes(drive: DriveApi, remoteZips: Map<String, DriveApi.DFile>) {
        for (id in st.pendingDeletes.toList()) {
            val known = st.notebooks[id]
            val zipId = known?.zipId ?: remoteZips[id]?.id
            zipId?.let { ignoreMissing { drive.trash(it) } }
            (known?.pdfId ?: findPdf(drive, id))?.let { ignoreMissing { drive.trash(it) } }
            for (asset in drive.list("'${st.assetsId}' in parents and appProperties has { key='notebookId' and value=${DriveApi.q(id)} }")) {
                ignoreMissing { drive.trash(asset.id) }
            }
            st.notebooks.remove(id)
            st.pendingDeletes.remove(id)
            st.tombstones += id
            save()
        }
        // Folders removed here: remove their (now empty) PDF folders too.
        val folderIds = library.state.value.folders.map { it.id }.toSet()
        for ((folderId, driveId) in st.pdfFolders.toMap()) if (folderId !in folderIds) {
            ignoreMissing { drive.trash(driveId) }
            st.pdfFolders.remove(folderId)
        }
        save()
    }

    /** Drive's library copy (this run): its file id and its text as last downloaded or uploaded. */
    private var libraryFileId: String? = null
    private var libraryJson: String? = null
    private var libraryMd5: String? = null

    /** 6. The library itself (folders, titles, deleted ids) for other devices. */
    private fun pushLibrary(drive: DriveApi) {
        val current = library.state.value
        val sent = st.tombstones.toSet()
        // Sorted and without this device's own revision counter, so identical libraries give identical files.
        val json = LibraryRepository.toJson(current.copy(folders = current.folders.sortedBy { it.id }, notebooks = current.notebooks.sortedBy { it.id }, tags = current.tags.sortedBy { it.id }))
            .apply { remove("rev") }
            .put("deleted", JSONArray(sent.sorted()))
            .toString()
        if (libraryFileId == null || current.rev != st.pushedRev || libraryJson != json) {
            val tmp = temp("library.json").apply { writeText(json) }
            val uploaded = drive.upload(tmp, "library.json", "application/json", st.dataId!!, mapOf(KIND to "library"), libraryFileId)
            tmp.delete()
            libraryFileId = uploaded.id
            libraryJson = json
            libraryMd5 = uploaded.md5
            st.pushedRev = current.rev
        }
        st.libraryMd5 = libraryMd5
        // Drive now knows these folders and tags, and that the missing ones were deleted.
        val live = current.folders.map { it.id }.toSet() + current.tags.map { it.id }
        st.syncedItems = live
        st.deletedItems.removeAll { it in sent && it !in live }
        save()
    }

    // ---- Tasks -----------------------------------------------------------------------------

    /**
     * The to-do list: one `tasks.json` in the data folder. Drive's copy is merged in when it changed
     * (newer change per task wins), then ours goes up when it differs.
     */
    private suspend fun syncTasks(drive: DriveApi, remote: DriveApi.DFile?) {
        val tasks = app.tasks
        if (remote != null && remote.md5 != st.tasksMd5) {
            val parsed = TaskStore.parse(JSONObject(drive.downloadText(remote.id)))
            withContext(Dispatchers.Main) { tasks.merge(parsed) }
            st.tasksMd5 = remote.md5
            // Drive's copy is in ours now; upload only if ours has more.
            if (TaskStore.toJson(tasks.state.value).toString() == TaskStore.toJson(parsed).toString()) st.pushedTasksRev = tasks.state.value.rev
            save()
        }
        val current = tasks.state.value
        if (remote == null && current.tasks.isEmpty() && current.lists.isEmpty() && current.deleted.isEmpty()) return
        if (remote == null || current.rev != st.pushedTasksRev) {
            val tmp = temp("tasks.json").apply { writeText(TaskStore.toJson(current).toString()) }
            val uploaded = drive.upload(tmp, "tasks.json", "application/json", st.dataId!!, mapOf(KIND to "tasks"), remote?.id)
            tmp.delete()
            st.tasksMd5 = uploaded.md5
            st.pushedTasksRev = current.rev
            save()
        }
    }

    /** Hidden key terms: one small `graph.json` in the data folder, merged like the to-do list. */
    private suspend fun syncGraph(drive: DriveApi, remote: DriveApi.DFile?) {
        val store = app.graph.store
        if (remote != null && remote.md5 != st.graphMd5) {
            val parsed = GraphStore.parse(JSONObject(drive.downloadText(remote.id)))
            withContext(Dispatchers.Main) { store.merge(parsed) }
            st.graphMd5 = remote.md5
            if (store.state.value.terms == parsed.terms) st.pushedGraphRev = store.state.value.rev
            save()
        }
        val current = store.state.value
        if (remote == null && current.terms.isEmpty()) return
        if (remote == null || current.rev != st.pushedGraphRev) {
            val tmp = temp("graph.json").apply { writeText(GraphStore.toJson(current).toString()) }
            val uploaded = drive.upload(tmp, "graph.json", "application/json", st.dataId!!, mapOf(KIND to "graph"), remote?.id)
            tmp.delete()
            st.graphMd5 = uploaded.md5
            st.pushedGraphRev = current.rev
            save()
        }
    }

    /** The focus sessions of all tablets: one `focus_history.json` in the data folder, merged like the to-do list. */
    private suspend fun syncFocus(drive: DriveApi, remote: DriveApi.DFile?) {
        val focus = app.focus
        if (remote != null && remote.md5 != st.focusMd5) {
            val parsed = FocusHistory.from(JSONObject(drive.downloadText(remote.id)))
            withContext(Dispatchers.Main) { focus.mergeHistory(parsed) }
            st.focusMd5 = remote.md5
            val now = focus.history.value
            if (now.sameAs(parsed)) st.pushedFocusRev = now.rev
            save()
        }
        val current = focus.history.value
        if (remote == null && current.isEmpty) return
        if (remote == null || current.rev != st.pushedFocusRev) {
            val tmp = temp("focus_history.json").apply { writeText(current.json().toString()) }
            val uploaded = drive.upload(tmp, "focus_history.json", "application/json", st.dataId!!, mapOf(KIND to "focus"), remote?.id)
            tmp.delete()
            st.focusMd5 = uploaded.md5
            st.pushedFocusRev = current.rev
            save()
        }
    }

    /**
     * The user's own page templates: the list in `templates.json`, merged like the graph's choices,
     * and a PDF per background, which never changes. Backgrounds go up before the list that names them.
     */
    private suspend fun syncTemplates(drive: DriveApi, dataFiles: List<DriveApi.DFile>) {
        val store = app.templates
        val remote = dataFiles.firstOrNull { it.props[KIND] == "templates" }
        val files = dataFiles.filter { it.props[KIND] == "template" }.mapNotNull { f -> f.props["templateId"]?.let { it to f } }.toMap()
        if (remote != null && remote.md5 != st.templatesMd5) {
            val parsed = TemplateStore.parse(JSONObject(drive.downloadText(remote.id)))
            withContext(Dispatchers.Main) { store.merge(parsed) }
            st.templatesMd5 = remote.md5
            if (TemplateStore.toJson(store.state.value).toString() == TemplateStore.toJson(parsed).toString()) st.pushedTemplatesRev = store.state.value.rev
            save()
        }
        val current = store.state.value
        if (remote == null && current.templates.isEmpty() && current.deleted.isEmpty()) return
        for (t in current.templates.filter { it.hasBackground }) {
            val file = store.file(t.id)
            val there = files[t.id]
            if (file.exists()) {
                if (there == null) drive.upload(file, file.name, "application/pdf", st.dataId!!, mapOf(KIND to "template", "templateId" to t.id), null)
            } else if (there != null) {
                val part = File(file.path + ".part").apply { parentFile?.mkdirs() }
                try {
                    drive.download(there.id, part)
                    part.renameTo(file)
                } finally {
                    part.delete()
                }
                store.arrived()
            }
        }
        for ((id, f) in files) if (id in current.deleted) ignoreMissing { drive.trash(f.id) }
        if (remote == null || current.rev != st.pushedTemplatesRev) {
            val tmp = temp("templates.json").apply { writeText(TemplateStore.toJson(current).toString()) }
            val uploaded = drive.upload(tmp, "templates.json", "application/json", st.dataId!!, mapOf(KIND to "templates"), remote?.id)
            tmp.delete()
            st.templatesMd5 = uploaded.md5
            st.pushedTemplatesRev = current.rev
            save()
        }
    }

    /** The user's own fonts: like the templates, a list in `fonts.json` and the fonts' files, which never change. */
    private suspend fun syncFonts(drive: DriveApi, dataFiles: List<DriveApi.DFile>) {
        val store = app.fonts
        val remote = dataFiles.firstOrNull { it.props[KIND] == "fonts" }
        val files = dataFiles.filter { it.props[KIND] == "font" }.mapNotNull { f -> f.props["fontId"]?.let { it to f } }.toMap()
        if (remote != null && remote.md5 != st.fontsMd5) {
            val parsed = FontStore.parse(JSONObject(drive.downloadText(remote.id)))
            withContext(Dispatchers.Main) { store.merge(parsed) }
            st.fontsMd5 = remote.md5
            if (FontStore.toJson(store.state.value).toString() == FontStore.toJson(parsed).toString()) st.pushedFontsRev = store.state.value.rev
            save()
        }
        val current = store.state.value
        if (remote == null && current.fonts.isEmpty() && current.deleted.isEmpty()) return
        for (name in current.fonts.flatMap { it.files }) {
            val file = store.file(name)
            val there = files[name]
            if (file.exists()) {
                if (there == null) drive.upload(file, file.name, "application/octet-stream", st.dataId!!, mapOf(KIND to "font", "fontId" to name), null)
            } else if (there != null) {
                val part = File(file.path + ".part").apply { parentFile?.mkdirs() }
                try {
                    drive.download(there.id, part)
                    part.renameTo(file)
                } finally {
                    part.delete()
                }
                store.arrived()
            }
        }
        for ((name, f) in files) if (name.substringBefore('-') in current.deleted) ignoreMissing { drive.trash(f.id) }
        if (remote == null || current.rev != st.pushedFontsRev) {
            val tmp = temp("fonts.json").apply { writeText(FontStore.toJson(current).toString()) }
            val uploaded = drive.upload(tmp, "fonts.json", "application/json", st.dataId!!, mapOf(KIND to "fonts"), remote?.id)
            tmp.delete()
            st.fontsMd5 = uploaded.md5
            st.pushedFontsRev = current.rev
            save()
        }
    }

    /** Saved settings: one small file per device, each written only by its own device. */
    private suspend fun syncSettings(drive: DriveApi, dataFiles: List<DriveApi.DFile>) {
        fun remoteFile(f: DriveApi.DFile) = f.props["deviceId"]?.let { SettingsSync.RemoteFile(f.id, it, f.md5, f.size) }
        app.settingsSets.sync(object : SettingsSync.Remote {
            override val files = dataFiles.filter { it.props[KIND] == "settings" }.mapNotNull(::remoteFile)
            override fun text(id: String) = drive.downloadText(id)
            override fun trash(id: String) = ignoreMissing { drive.trash(id) }
            override fun upload(text: String, name: String, existingId: String?): SettingsSync.RemoteFile {
                val tmp = temp("settings.json").apply { writeText(text) }
                val props = mapOf(KIND to "settings", "deviceId" to app.settingsSets.state.value.deviceId)
                return remoteFile(drive.upload(tmp, name, "application/json", st.dataId!!, props, existingId))!!.also { tmp.delete() }
            }
        })
    }

    // ---- Folders ---------------------------------------------------------------------------

    private fun ensureFolders(drive: DriveApi) {
        val root = st.rootId?.let { id -> drive.list("appProperties has { key='$KIND' and value='root' }").firstOrNull { it.id == id } }
            ?: drive.list("appProperties has { key='$KIND' and value='root' }").firstOrNull()
            ?: drive.createFolder("Openink", null, mapOf(KIND to "root"))
        if (root.id != st.rootId) { st.rootId = root.id; st.pdfFolders.clear() }
        val data = drive.children(root.id).firstOrNull { it.props[KIND] == "data" }
            ?: drive.createFolder("Openink data (don't edit)", root.id, mapOf(KIND to "data"))
        st.dataId = data.id
        val assets = drive.children(data.id).firstOrNull { it.props[KIND] == "assets" }
            ?: drive.createFolder("assets", data.id, mapOf(KIND to "assets"))
        st.assetsId = assets.id
        save()
    }

    /** The Drive folder that mirrors library folder [folderId] (null = top level), created or fixed up as needed. */
    private fun pdfFolder(drive: DriveApi, folderId: String?, depth: Int = 0): String {
        if (folderId == null || depth > 32) return st.rootId!!
        resolvedFolders[folderId]?.let { return it }
        val folder = library.state.value.folder(folderId) ?: return st.rootId!!
        val parent = pdfFolder(drive, folder.parentId, depth + 1)
        val existing = drive.list("appProperties has { key='folderId' and value=${DriveApi.q(folderId)} }").firstOrNull()
        val driveFolder = existing ?: drive.createFolder(folder.name, parent, mapOf(KIND to "folder", "folderId" to folderId))
        if (existing != null && (existing.name != folder.name || parent !in existing.parents)) {
            drive.update(existing.id, name = folder.name, addParent = parent.takeIf { it !in existing.parents },
                removeParent = existing.parents.firstOrNull().takeIf { parent !in existing.parents })
        }
        st.pdfFolders[folderId] = driveFolder.id
        resolvedFolders[folderId] = driveFolder.id
        return driveFolder.id
    }

    // ---- Audio recordings --------------------------------------------------------------------

    /**
     * The sound files of recordings (their list is part of the notebook's zip). Sent and fetched only
     * with "Sync recordings" on (Settings -> Google Drive); a recording deleted from its list leaves
     * Drive in any case.
     */
    private suspend fun syncRecordings(drive: DriveApi) {
        val on = app.settings.state.value.driveRecordings
        class Job(val id: String, val rec: Recording, val known: SyncState.Synced, val file: File)
        val up = mutableListOf<Job>()
        val down = mutableListOf<Job>()
        for (meta in library.state.value.notebooks) {
            val known = st.notebooks[meta.id] ?: continue
            if (known.zipId == null || OpenNotebooks.busy(meta.id) && meta.id in OpenNotebooks.recording) continue
            val list = withContext(DiskDispatcher) { store.readRecordings(meta.id) }
            // Only when this list is the one in Drive: a list changed since says nothing about Drive's yet.
            if (meta.modifiedAt == known.localModifiedAt) {
                val names = list.map { it.fileName }.toSet()
                // Deleted on another device: its sound here goes too.
                val gone = store.recordingsDir(meta.id).listFiles().orEmpty().filter { it.isFile && it.name !in names && it.name in known.recordings }
                gone.forEach { it.delete() }
                for (name in known.recordings.filter { it !in names }) {
                    for (f in remoteRecordings(drive, meta.id)) if (f.props["name"] == name) ignoreMissing { drive.trash(f.id) }
                    known.recordings -= name
                    save()
                }
            }
            if (!on) continue
            for (rec in list) {
                val file = File(store.recordingsDir(meta.id), rec.fileName)
                val job = Job(meta.id, rec, known, file)
                if (!file.exists()) down += job
                else if (rec.fileName !in known.recordings) { up += job; bytesTotal += file.length() }
            }
        }
        report(force = true)
        for (job in up) {
            val name = job.rec.fileName
            // Another run may have sent it just before it was stopped.
            if (remoteRecordings(drive, job.id).none { it.props["name"] == name }) {
                sendResumable(drive, "recording:${job.id}/$name", "${job.file.length()}-${job.file.lastModified()}", job.file, "audio/mp4") {
                    drive.startUpload("${job.id}-$name", "audio/mp4", st.assetsId!!, mapOf(KIND to "recording", "notebookId" to job.id, "name" to name), null)
                }
            }
            job.known.recordings += name
            save()
        }
        for ((id, jobs) in down.groupBy { it.id }) {
            val remote = remoteRecordings(drive, id).associateBy { it.props["name"] }
            for (job in jobs) {
                val from = remote[job.rec.fileName] ?: continue // the other device doesn't send its sound
                bytesTotal += from.size
                job.file.parentFile?.mkdirs()
                // Named properly only once complete, so a stopped download is never taken for the sound.
                val part = File(job.file.path + ".part")
                drive.download(from.id, part)
                if (!part.renameTo(job.file)) continue
                job.known.recordings += job.rec.fileName
                save()
                app.recordings.reload(id)
            }
        }
    }

    private fun remoteRecordings(drive: DriveApi, id: String) =
        drive.list("'${st.assetsId}' in parents and appProperties has { key='notebookId' and value=${DriveApi.q(id)} }").filter { it.props[KIND] == "recording" }

    // ---- Upload ----------------------------------------------------------------------------

    private suspend fun upload(drive: DriveApi, meta: NotebookMeta, before: SyncState.Synced?) {
        val id = meta.id
        val known = before ?: SyncState.Synced(null, null, -1, null).also { st.notebooks[id] = it }

        // Imported PDFs and pictures: once each (they never change).
        val assetFiles = store.assetsDir(id).listFiles()?.filter { it.isFile }.orEmpty()
        for (file in assetFiles) if (file.name !in known.assets) {
            val mime = mimeOf(file.name)
            sendResumable(drive, "asset:$id/${file.name}", "${file.length()}-${file.lastModified()}", file, mime) {
                drive.startUpload("$id-${file.name}", mime, st.assetsId!!, mapOf(KIND to "asset", "notebookId" to id, "name" to file.name), null)
            }
            known.assets += file.name
            save()
        }

        // The notebook's own files, zipped (read on the disk thread, after any pending save). A zip
        // of this same version whose upload was cut off last run is sent on, not made again.
        val stamp = meta.modifiedAt.toString()
        val zip = temp("$id-$stamp.openink")
        val dir = store.notebookDir(id)
        if (!resuming("zip:$id", stamp, zip)) withContext(DiskDispatcher) { NotebookZip.zip(dir, zip) }
        // The progress total counted the unzipped files: use the zip's real size instead.
        bytesTotal += zip.length() - dir.walkTopDown().filter { it.isFile && NotebookZip.holds(it.relativeTo(dir).invariantSeparatorsPath) }.sumOf { it.length() }
        val props = mapOf(KIND to "notebook", "notebookId" to id, "stamp" to stamp, "title" to meta.title.take(60))
        val uploaded = uploadOrCreate(known.zipId) { existing ->
            sendResumable(drive, "zip:$id", stamp, zip, "application/zip") {
                drive.startUpload("$id.openink", "application/zip", st.dataId!!, props, existing)
            }
        }
        zip.delete()
        known.zipId = uploaded.id
        known.remoteStamp = stamp
        // The notebook itself is in Drive now; if the run stops during its PDF copy, the next run
        // only does the PDF copy.
        known.localModifiedAt = meta.modifiedAt
        save()

        // Only the zip was missing in Drive (the PDF copy of this version is there): just place it.
        if (pdfStale(id, known)) uploadPdf(drive, meta, known) else placePdf(drive, meta, known)
    }

    /** The PDF copy, next to its folder-mates. A notebook that can't be exported still syncs. */
    private suspend fun uploadPdf(drive: DriveApi, meta: NotebookMeta, known: SyncState.Synced) {
        val id = meta.id
        // Drawn from the files on this device, which are the version uploaded last (localModifiedAt).
        val layerVersion = PendingLayerReads.version(id)
        if (PendingLayerReads.pending(id)) return
        val layers = store.readLayers(id)
        fun layersStillCurrent() = !PendingLayerReads.pending(id) &&
            PendingLayerReads.version(id) == layerVersion && store.readLayers(id) == layers
        val hidden = layers.layers.filterNot { it.visible }.mapTo(HashSet()) { it.id }
        fun privacyFenceChanged() = PendingLayerReads.pending(id) ||
            PendingLayerReads.version(id) != layerVersion ||
            LayerStore.hiddenLayerIds(store.notebookDir(id)) != hidden
        // Don't resume a pre-Layers or different layer-state PDF upload with the same stamp.
        // Hash the whole ordered registry (length-prefixed fields; names never occur in paths).
        val registryKey = java.security.MessageDigest.getInstance("SHA-256")
            .digest(buildString {
                for (layer in layers.layers) {
                    append(layer.id.length).append(':').append(layer.id)
                    append(layer.name.length).append(':').append(layer.name)
                    append(if (layer.visible) '1' else '0').append(if (layer.locked) '1' else '0')
                }
            }.toByteArray()).joinToString("") { "%02x".format(it) }
        val version = "${known.localModifiedAt}-${if (plainPdf) "plain" else "template"}-${quality.name.lowercase()}-layers1-$registryKey"
        val pdf = temp("$id-$version.pdf")
        val options = PdfExporter.Options(includeBackground = !plainPdf, pdfPagePxPerPt = quality.pxPerPt, expectedLayers = layers)
        val resumed = resuming("pdf:$id", version, pdf)
        val exported = resumed || afterSaves {
            runCatching { pdf.outputStream().use { PdfExporter.export(store, id, options, it) } }.isSuccess
        }
        // A stale queued or newly rendered copy is not current once another layer decision
        // starts. Let the next run render again from the confirmed native save.
        if (!layersStillCurrent()) {
            known.pdfOf = -1
            if (!resumed) pdf.delete()
            return
        }
        if (exported) {
            bytesTotal += pdf.length()
            val parent = pdfFolder(drive, meta.folderId)
            val existingPdf = known.pdfId ?: pdfCopies(drive)[id]?.id
            val pdfFile = uploadOrCreate(existingPdf) { existing ->
                sendResumable(drive, "pdf:$id", version, pdf, "application/pdf") {
                    drive.startUpload(pdfName(meta), "application/pdf", parent, mapOf(KIND to "pdf", "notebookId" to id), existing)
                }
            }
            known.pdfId = pdfFile.id
            // Upload and move are network operations too; a new visibility decision can land
            // during either. Keep only a verified copy that still has the same decision.
            if (parent !in pdfFile.parents) drive.update(pdfFile.id, addParent = parent, removeParent = pdfFile.parents.firstOrNull())
            if (!layersStillCurrent()) {
                known.pdfOf = -1
                known.pdfHiddenLayers = hidden
                save()
                // Another device may have written newer bytes to the same file ID. Trash
                // only the just-uploaded tagged revision, never its replacement or native ZIP.
                val current = if (privacyFenceChanged()) drive.get(pdfFile.id) else null
                if (current != null && current.props[KIND] == "pdf" &&
                    current.props["notebookId"] == id && pdfFile.md5 != null && current.md5 == pdfFile.md5
                ) {
                    ignoreMissing { drive.trash(current.id) }
                    pdfCopies?.remove(id)
                    known.pdfId = null
                    known.pdfHiddenLayers = emptySet()
                }
                save()
                pdf.delete()
                return
            }
            known.pdfPlain = plainPdf
            known.pdfHiddenLayers = hidden
        } else if (hidden.isNotEmpty() || LayerStore.hiddenLayerIds(store.notebookDir(id)).isNotEmpty()) {
            // Rendering failed, but the native ZIP already reached Drive. A stale generated
            // visual PDF could still expose hidden ink. Trash only the app's tagged PDF copy,
            // never the editable ZIP, an imported asset, or any other file, and retry later.
            val existing = pdfCopies(drive)[id] ?: known.pdfId?.let { drive.get(it) }
            if (existing != null && existing.props[KIND] == "pdf" && existing.props["notebookId"] == id) {
                ignoreMissing { drive.trash(existing.id) }
                pdfCopies?.remove(id)
            }
            known.pdfId = null
            known.pdfOf = -1
            known.pdfHiddenLayers = emptySet()
            save()
            pdf.delete()
            return
        }
        known.pdfQuality = quality.name
        // Can't be exported: it still syncs, just without a PDF copy (and isn't tried every run).
        known.pdfOf = known.localModifiedAt
        pdf.delete()
    }

    /** Only the title or folder changed: rename/move the PDF copy. */
    private fun placePdf(drive: DriveApi, meta: NotebookMeta, known: SyncState.Synced) {
        // Drive's search can lag behind a file made moments ago: ask for the one we know by id too.
        val current = pdfCopies(drive)[meta.id] ?: known.pdfId?.let { drive.get(it) } ?: run {
            known.pdfId = null
            known.pdfOf = -1 // no PDF copy in Drive (e.g. deleted by hand): the next run makes it again
            known.pdfHiddenLayers = emptySet()
            return
        }
        known.pdfId = current.id
        val pdfId = current.id
        val parent = pdfFolder(drive, meta.folderId)
        if (current.name != pdfName(meta) || parent !in current.parents) {
            drive.update(pdfId, name = pdfName(meta), addParent = parent.takeIf { it !in current.parents },
                removeParent = current.parents.firstOrNull().takeIf { parent !in current.parents })
        }
    }

    private fun findPdf(drive: DriveApi, id: String): String? = pdfCopies(drive)[id]?.id

    /** True when the last run stopped while sending this very file ([key], [version]), and it's still here. */
    private fun resuming(key: String, version: String, file: File): Boolean {
        val p = st.upload ?: return false
        return p.key == key && p.version == version && p.file == file.path && file.exists() && file.length() == p.size
    }

    /**
     * Uploads [file] in a resumable session that outlives this run ([start] opens one). Android
     * stops long runs (time limits, a warm tablet); the next run asks Drive how much arrived and
     * sends only the rest, so a big file never starts over and over.
     */
    private fun sendResumable(drive: DriveApi, key: String, version: String, file: File, mime: String, start: () -> String): DriveApi.DFile {
        val size = file.length()
        var session: String? = null
        var offset = 0L
        st.upload?.takeIf { it.key == key && it.version == version && it.file == file.path && it.size == size }?.let { p ->
            when (val s = drive.uploadStatus(p.session, size)) {
                is DriveApi.UploadStatus.Done -> { bytesDone += size; uploadFinished(); return s.file }
                is DriveApi.UploadStatus.Partial -> { session = p.session; offset = s.received }
                DriveApi.UploadStatus.Gone -> Unit
            }
        }
        val url = session ?: start().also { st.upload = SyncState.PendingUpload(key, it, file.path, size, version); save() }
        bytesDone += offset
        val done = drive.sendFrom(url, file, mime, offset)
        uploadFinished()
        return done
    }

    private fun uploadFinished() {
        st.upload = null
        save()
    }

    /** Updates [existingId], or creates a new file when it was deleted from Drive by hand. */
    private inline fun uploadOrCreate(existingId: String?, upload: (String?) -> DriveApi.DFile): DriveApi.DFile {
        if (existingId == null) return upload(null)
        return try {
            upload(existingId)
        } catch (e: DriveException) {
            if (e.status == 404) upload(null) else throw e
        }
    }

    // ---- Download --------------------------------------------------------------------------

    /**
     * Brings Drive's copy of notebook [id] here: as the notebook itself, or with [asCopy] as a new
     * notebook "… (other device)" so nothing is lost when both sides changed.
     */
    // ---- Progress --------------------------------------------------------------------------

    @Volatile private var bytesDone = 0L
    @Volatile private var bytesTotal = 0L
    private var lastReport = 0L
    /** Notebooks whose upload is already in [bytesTotal]. */
    private val estimated = mutableSetOf<String>()

    private fun report(force: Boolean = false) {
        val now = System.nanoTime()
        if (!force && now - lastReport < 300_000_000L) return
        lastReport = now
        progress(bytesDone, maxOf(bytesTotal, bytesDone))
    }

    /** Adds the notebooks that need uploading and aren't counted yet: their data and new pictures/PDFs. */
    private fun estimateUploads() {
        for (meta in library.state.value.notebooks) {
            if (meta.id in st.tombstones || meta.id in estimated) continue
            val known = st.notebooks[meta.id]
            if (known != null && known.zipId != null && meta.modifiedAt == known.localModifiedAt) continue
            estimated += meta.id
            val dir = store.notebookDir(meta.id)
            bytesTotal += dir.walkTopDown().filter { it.isFile && NotebookZip.holds(it.relativeTo(dir).invariantSeparatorsPath) }.sumOf { it.length() }
            bytesTotal += store.assetsDir(meta.id).listFiles()?.filter { it.isFile && it.name !in known?.assets.orEmpty() }?.sumOf { it.length() } ?: 0
        }
    }

    private suspend fun download(drive: DriveApi, id: String, zip: DriveApi.DFile, stamp: String?, remoteMeta: NotebookMeta?, asCopy: Boolean) {
        val targetId = if (asCopy) newId() else id
        val assetsDir = store.assetsDir(targetId).apply { mkdirs() }
        val remoteAssets = drive.list("'${st.assetsId}' in parents and appProperties has { key='notebookId' and value=${DriveApi.q(id)} }")
            .filter { it.props[KIND] != "recording" }
        bytesTotal += remoteAssets.filter { a -> a.props["name"]?.let { !File(assetsDir, it).exists() } == true }.sumOf { it.size }
        for (asset in remoteAssets) {
            val name = asset.props["name"] ?: continue
            val file = File(assetsDir, name)
            if (!file.exists()) drive.download(asset.id, file)
        }
        val tmp = temp("$targetId.openink")
        drive.download(zip.id, tmp)
        withContext(DiskDispatcher) {
            val token = PendingLayerReads.begin(targetId)
            app.ai.invalidateForReplacement(targetId)
            NotebookZip.unzip(tmp, store.notebookDir(targetId))
            // If installation throws, keep derived readers guarded until a successful save.
            PendingLayerReads.saved(targetId, token)
        }
        tmp.delete()

        val info = withContext(DiskDispatcher) { store.readInfo(targetId) }
        val now = System.currentTimeMillis()
        val modifiedAt = stamp?.toLongOrNull() ?: remoteMeta?.modifiedAt ?: now
        val title = remoteMeta?.title ?: zip.props["title"] ?: "Notebook"
        val meta = NotebookMeta(
            id = targetId,
            title = if (asCopy) "$title (other device)" else title,
            folderId = remoteMeta?.folderId?.takeIf { library.state.value.folder(it) != null },
            createdAt = remoteMeta?.createdAt ?: now,
            modifiedAt = if (asCopy) now else modifiedAt,
            template = remoteMeta?.template ?: PageTemplate.BLANK,
            kind = info.kind,
            viewOnly = remoteMeta?.viewOnly ?: false,
            nightMode = remoteMeta?.nightMode ?: false,
            favorite = remoteMeta?.favorite ?: false,
            tags = remoteMeta?.tags ?: emptyList(),
            position = remoteMeta?.position ?: 0,
            notesOf = remoteMeta?.notesOf?.takeIf { !asCopy },
            // The lock belongs to this tablet; an app without locks must not take it off.
            locked = library.state.value.let { s -> if (s.notebook(id) != null) s.isLocked(id) else remoteMeta?.locked ?: false },
        )
        if (asCopy) withContext(DiskDispatcher) {
            // The copy lists the same recordings: give it their sound, as far as it's here.
            for (rec in store.readRecordings(targetId)) {
                val from = File(store.recordingsDir(id), rec.fileName)
                if (from.exists()) from.copyTo(File(store.recordingsDir(targetId).apply { mkdirs() }, rec.fileName), overwrite = true)
            }
        }
        withContext(Dispatchers.Main) { library.upsertFromSync(meta) }
        if (!asCopy) {
            val known = st.notebooks.getOrPut(id) { SyncState.Synced(zip.id, null, modifiedAt, stamp) }
            known.zipId = zip.id
            known.localModifiedAt = modifiedAt
            known.pdfOf = modifiedAt // Drive's PDF copy is the other device's, of this version
            // The other device may run an older version without layer-aware PDF export.
            known.pdfHiddenLayers = emptySet()
            known.pdfQuality = quality.name
            known.remoteStamp = stamp
            known.assets += remoteAssets.mapNotNull { it.props["name"] }
        }
    }

    // ---- Files -----------------------------------------------------------------------------

    private fun temp(name: String) = File(app.cacheDir, "sync").apply { mkdirs() }.let { File(it, name) }

    private fun pdfName(meta: NotebookMeta) = "${meta.title.ifBlank { "Notebook" }}.pdf"

    private fun mimeOf(name: String) = when (name.substringAfterLast('.').lowercase()) {
        "pdf" -> "application/pdf"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        else -> "application/octet-stream"
    }

    private inline fun ignoreMissing(block: () -> Unit) {
        try { block() } catch (e: DriveException) { if (e.status != 404) throw e }
    }

    private companion object {
        /** appProperties key marking what an Openink file in Drive is. */
        const val KIND = "openink"
    }
}
