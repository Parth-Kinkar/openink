package io.github.parthkinkar.openink.folder

import io.github.parthkinkar.openink.folder.NotesFolderNames.DATA
import io.github.parthkinkar.openink.folder.NotesFolderNames.DELETED
import io.github.parthkinkar.openink.folder.NotesFolderState.Saved
import io.github.parthkinkar.openink.model.NotebookMeta
import io.github.parthkinkar.openink.model.newId
import io.github.parthkinkar.openink.storage.LibraryRepository
import io.github.parthkinkar.openink.storage.NotebookStore
import io.github.parthkinkar.openink.storage.NotebookZip
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.coroutines.coroutineContext

/** What the engine needs from the app. */
interface NotesSource {
    fun library(): LibraryRepository.State
    fun notebookDir(id: String): File
    /** Zips the notebook's own files, after any save that's under way. */
    suspend fun zip(id: String, to: File, about: String)
    /** Draws the PDF copy; false when the notebook can't be exported. */
    suspend fun pdf(id: String, to: File): Boolean
    /** Being written in right now: its PDF copy waits. */
    fun writing(meta: NotebookMeta): Boolean
    /** A recording is being made: its sound file isn't finished. */
    fun recording(id: String): Boolean
    /** Other files kept beside the notebooks: name → contents. */
    fun extras(): Map<String, String>

    // Restoring
    suspend fun unzip(zip: File, id: String)
    /** Folders and tags that aren't here yet. */
    suspend fun addFoldersAndTags(from: LibraryRepository.State)
    suspend fun addNotebook(meta: NotebookMeta)
    suspend fun mergeExtra(name: String, contents: String)
    /** A notebook that couldn't be brought in completely: removes what was copied. */
    suspend fun discard(id: String)
}

/** Another tablet has made this folder its own since. */
class OtherTablet(val name: String) : IOException("Folder in use by $name")
class NewerFormat : IOException("Written by a newer version of Openink")

/**
 * Backs the library up into a folder the user picked, and brings it back from there.
 *
 * In the folder: a PDF copy of every notebook in the library's own folders; [DATA] with
 * `library.json`, `tasks.json`, `graph.json` and `notebooks/<id>/` (`notebook.openink`, `assets/`,
 * `recordings/`); [DELETED] with what was deleted in the last [KEEP_DAYS] days. One way: only a
 * restore reads notes from it. Files Openink didn't make are never touched.
 */
class NotesFolderEngine(
    tree: FolderTree,
    private val source: NotesSource,
    /** This tablet's own random id and its name, to notice when another one uses the folder. */
    private val device: String,
    private val deviceName: String,
    private val temp: File,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val walker = TreeWalker(tree)
    private val rootId = tree.rootId

    // ---- Finding our place -------------------------------------------------------------------

    /** Our folder inside the picked one: itself when it's ours or empty, else "Openink" in it. */
    private fun home(make: Boolean): String? {
        if (walker.child(rootId, DATA)?.folder == true) return rootId
        val inside = walker.child(rootId, HOME)?.takeIf { it.folder }
        if (inside != null && walker.child(inside.id, DATA)?.folder == true) return inside.id
        if (!make) return null
        // Hidden files (Syncthing's marker) don't count.
        if (walker.list(rootId).all { it.name.startsWith(".") }) return rootId
        return walker.folder(rootId, HOME)
    }

    private fun readText(parent: String, name: String): String? =
        walker.child(parent, name)?.takeIf { !it.folder }?.let { f -> walker.tree.read(f.id).use { it.readBytes().decodeToString() } }

    // ---- Backing up --------------------------------------------------------------------------

    /**
     * One run. [full]: also checks that every file is really there, and draws every PDF copy that's
     * behind. Returns whether PDF copies wait for the user to stop writing.
     */
    suspend fun save(st: NotesFolderState, full: Boolean, persist: () -> Unit, progress: (done: Int, total: Int) -> Unit = { _, _ -> }): Boolean {
        temp.mkdirs()
        temp.listFiles()?.forEach { it.delete() }
        val home = home(make = true)!!
        val data = walker.folder(home, DATA)
        val notebooks = walker.folder(data, NOTEBOOKS)
        if (st.takeOver) {
            writeLibrary(st, data)
            st.takeOver = false
            persist()
        } else checkOwner(data)

        val lib = source.library()
        val live = lib.notebooks.map { it.id }.toSet()
        for (id in st.notebooks.keys - live) { putAway(st, home, notebooks, id); persist() }
        removeOld(home)

        for ((name, text) in source.extras()) writeIfChanged(st, data, name, text)
        val places = NotesFolderNames.plan(lib)
        val byNewest = lib.notebooks.sortedByDescending { it.modifiedAt }
        val work = byNewest.filter { full || needsSaving(st, notebooks, it) }
        val pdfWork = if (st.pdfCopies) byNewest.filter { m -> m in work || st.notebooks[m.id]?.let { it.pdfOf != it.modifiedAt } == true } else emptyList()
        val total = work.size + pdfWork.size
        var done = 0
        progress(0, total)
        for (meta in work) {
            coroutineContext.ensureActive()
            // The notebook may have been deleted since this run began.
            if (source.library().notebook(meta.id) != null) saveNotebook(st, lib, notebooks, meta, full)
            persist()
            progress(++done, total)
        }
        var waiting = false
        for (meta in byNewest) {
            coroutineContext.ensureActive()
            if (source.library().notebook(meta.id) != null && placePdf(st, home, meta, places.getValue(meta.id), full)) waiting = true
            if (meta in pdfWork) { persist(); progress(minOf(++done, total), total) }
        }
        tidyFolders(st, home, places)
        writeLibrary(st, data)
        st.lastSaved = now()
        st.error = null
        persist()
        return waiting
    }

    private fun checkOwner(data: String) {
        val o = runCatching { JSONObject(readText(data, LIBRARY) ?: return) }.getOrNull() ?: return
        if (o.optInt("format", 1) > FORMAT) throw NewerFormat()
        if (o.optString("device") != device) throw OtherTablet(o.optString("deviceName").ifEmpty { "another tablet" })
    }

    /** Sound and picture files of a notebook on this tablet, as "assets/name" and "recordings/name". */
    private fun localFiles(id: String): Map<String, File> {
        val dir = source.notebookDir(id)
        val kinds = if (source.recording(id)) listOf("assets") else listOf("assets", NotebookStore.RECORDINGS)
        return kinds.flatMap { k -> File(dir, k).listFiles()?.filter { it.isFile && !it.name.endsWith(".tmp") }.orEmpty().map { "$k/${it.name}" to it } }.toMap()
    }

    private fun needsSaving(st: NotesFolderState, notebooks: String, meta: NotebookMeta): Boolean {
        val known = st.notebooks[meta.id] ?: return true
        if (known.modifiedAt != meta.modifiedAt || walker.child(notebooks, meta.id) == null) return true
        val local = localFiles(meta.id).keys
        return if (source.recording(meta.id)) !known.files.containsAll(local) else known.files != local
    }

    private suspend fun saveNotebook(st: NotesFolderState, lib: LibraryRepository.State, notebooks: String, meta: NotebookMeta, full: Boolean) {
        val known = st.notebooks[meta.id]
        val dir = walker.folder(notebooks, meta.id)
        val local = localFiles(meta.id)
        for ((path, file) in local) {
            coroutineContext.ensureActive()
            val (kind, name) = path.split('/', limit = 2)
            val parent = walker.folder(dir, kind)
            val there = walker.child(parent, name)
            // They never change once written, so the name and the size tell enough.
            if (there == null || (there.size >= 0 && there.size != file.length())) {
                walker.write(parent, name, file.length()) { out -> file.inputStream().use { it.copyTo(out) } }
            }
        }
        val recording = source.recording(meta.id)
        val keep = if (recording) known?.files.orEmpty().filter { it.startsWith("${NotebookStore.RECORDINGS}/") }.toSet() else emptySet()
        // The notebook itself last: once it's there, everything it needs is too.
        if (known?.modifiedAt != meta.modifiedAt || walker.child(dir, NOTEBOOK) == null || known.files != local.keys + keep) {
            val zip = File(temp, "${meta.id}.openink")
            source.zip(meta.id, zip, about(lib, meta, local.keys + keep))
            walker.write(dir, NOTEBOOK, zip.length()) { out -> zip.inputStream().use { it.copyTo(out) } }
            zip.delete()
        }
        for (gone in known?.files.orEmpty() - local.keys - keep) {
            val (kind, name) = gone.split('/', limit = 2)
            walker.child(dir, kind)?.let { k -> walker.child(k.id, name)?.let { walker.delete(k.id, it) } }
        }
        st.notebooks[meta.id] = (known ?: Saved(meta.title, 0)).copy(title = meta.title, modifiedAt = meta.modifiedAt, files = local.keys + keep)
    }

    /** What the notebook's own zip says about it, so it can be restored even without `library.json`. */
    private fun about(lib: LibraryRepository.State, meta: NotebookMeta, files: Set<String>): String =
        LibraryRepository.toJson(LibraryRepository.State(lib.pathTo(meta.folderId), listOf(meta), tags = lib.tagsOf(meta.tags)))
            .apply { remove("rev") }.put("files", JSONArray(files.sorted())).toString()

    /** Draws, moves, renames or removes the PDF copy. True: it's behind, but has to wait. */
    private suspend fun placePdf(st: NotesFolderState, home: String, meta: NotebookMeta, place: List<String>, full: Boolean): Boolean {
        val known = st.notebooks[meta.id] ?: return false
        val oldPath = known.pdf?.split('/')
        val oldParent = oldPath?.let { p -> if (p.size == 1) home else walker.find(home, p.dropLast(1))?.id }
        var old = oldParent?.let { walker.child(it, oldPath.last()) }
        if (!st.pdfCopies) {
            if (old != null) walker.delete(oldParent!!, old)
            if (known.pdf != null || known.pdfOf != -1L) st.notebooks[meta.id] = known.copy(pdf = null, pdfWanted = null, pdfOf = -1)
            return false
        }
        val wanted = place.joinToString("/")
        val behind = known.pdfOf != known.modifiedAt || (known.pdf != null && old == null)
        if (!behind && (known.pdf == null || known.pdfWanted == wanted)) return false
        val wait = behind && !full && source.writing(meta)
        if (old == null && wait) return true

        var parent = home
        for (i in 0 until place.size - 1) {
            parent = walker.folder(parent, place[i])
            st.pdfFolders += place.take(i + 1).joinToString("/")
        }
        var name = old?.name
        if (old != null && known.pdfWanted != wanted) {
            if (parent != oldParent) {
                // The name on the way must be free in both folders.
                val free = walker.freeName(parent, place.last().removeSuffix(".pdf"), ".pdf")
                if (walker.child(parent, old.name) != null || !free.equals(old.name, true)) {
                    old = walker.rename(oldParent!!, old, "${meta.id}.pdf")
                    old = walker.move(old, oldParent, parent)
                    old = walker.rename(parent, old, free)
                } else old = walker.move(old, oldParent!!, parent)
                name = free
            } else if (!place.last().equals(old.name, true)) {
                name = walker.freeName(parent, place.last().removeSuffix(".pdf"), ".pdf")
                old = walker.rename(parent, old, name)
            }
        }
        fun at(n: String) = (place.dropLast(1) + n).joinToString("/")
        if (name != null) st.notebooks[meta.id] = known.copy(pdf = at(name), pdfWanted = wanted)
        if (!behind) return false
        if (wait) return true
        val pdf = File(temp, "${meta.id}.pdf")
        if (source.pdf(meta.id, pdf)) {
            val to = name ?: walker.freeName(parent, place.last().removeSuffix(".pdf"), ".pdf")
            walker.write(parent, to, pdf.length()) { out -> pdf.inputStream().use { it.copyTo(out) } }
            st.notebooks[meta.id] = known.copy(pdf = at(to), pdfWanted = wanted, pdfOf = known.modifiedAt)
        } else st.notebooks[meta.id] = st.notebooks.getValue(meta.id).copy(pdfOf = known.modifiedAt) // not tried again until it changes
        pdf.delete()
        return false
    }

    /** Removes folders made for PDF copies that are empty now. */
    private fun tidyFolders(st: NotesFolderState, home: String, places: Map<String, List<String>>) {
        val used = if (!st.pdfCopies) emptySet() else places.values.flatMap { p -> (1 until p.size).map { p.take(it).joinToString("/") } }.toSet()
        for (path in (st.pdfFolders - used).sortedByDescending { p -> p.count { it == '/' } }) {
            val parts = path.split('/')
            val parent = if (parts.size == 1) home else walker.find(home, parts.dropLast(1))?.id
            val item = parent?.let { walker.child(it, parts.last()) }
            if (item != null && item.folder) {
                if (walker.tree.list(item.id).isNotEmpty()) continue // something else is in it
                walker.delete(parent, item)
            }
            st.pdfFolders -= path
        }
    }

    private fun writeIfChanged(st: NotesFolderState, data: String, name: String, text: String, compare: String = text) {
        val print = java.security.MessageDigest.getInstance("SHA-256").digest(compare.toByteArray()).joinToString("") { "%02x".format(it) }
        if (st.written[name] == print && walker.child(data, name) != null) return
        val bytes = text.toByteArray()
        walker.write(data, name, bytes.size.toLong()) { it.write(bytes) }
        st.written[name] = print
    }

    /** Folders, titles, tags, what's saved where, and whose folder this is. */
    private fun writeLibrary(st: NotesFolderState, data: String) {
        val lib = source.library()
        val json = LibraryRepository.toJson(lib.copy(folders = lib.folders.sortedBy { it.id }, notebooks = lib.notebooks.sortedBy { it.id }, tags = lib.tags.sortedBy { it.id }))
            .apply { remove("rev") }
            .put("format", FORMAT).put("device", device).put("deviceName", deviceName)
            .put("saved", NotesFolderState.savedToJson(st.notebooks)).put("pdfFolders", JSONArray(st.pdfFolders.sorted()))
        val same = json.toString()
        writeIfChanged(st, data, LIBRARY, json.put("savedAt", now()).toString(), compare = same)
    }

    // ---- Deleted notebooks -------------------------------------------------------------------

    private fun today() = Instant.ofEpochMilli(now()).atZone(ZoneId.systemDefault()).toLocalDate()

    /** Moves a notebook and its PDF copy into [DELETED]. */
    private fun putAway(st: NotesFolderState, home: String, notebooks: String, id: String) {
        val known = st.notebooks[id] ?: return
        val dir = walker.child(notebooks, id)
        val pdfPath = known.pdf?.split('/')
        val pdfParent = pdfPath?.let { p -> if (p.size == 1) home else walker.find(home, p.dropLast(1))?.id }
        val pdf = pdfParent?.let { walker.child(it, pdfPath.last()) }
        if (dir != null || pdf != null) {
            val deleted = walker.folder(home, DELETED)
            val entry = walker.folder(deleted, walker.freeName(deleted, "${today()} ${NotesFolderNames.clean(known.title, "Notebook")}"))
            val info = JSONObject().put("id", id).put("title", known.title).put("deletedAt", now()).toString().toByteArray()
            walker.write(entry, INFO, info.size.toLong()) { it.write(info) }
            if (pdf != null) walker.move(pdf, pdfParent, entry)
            if (dir != null) walker.move(dir, notebooks, entry)
        }
        st.notebooks.remove(id)
    }

    /** Deleted for more than [KEEP_DAYS] days: gone for good. Only folders this app made. */
    private fun removeOld(home: String) {
        val deleted = walker.child(home, DELETED)?.takeIf { it.folder } ?: return
        for (item in walker.list(deleted.id)) {
            val day = item.name.takeIf { item.folder && it.length > 10 && it[10] == ' ' }?.let { n -> runCatching { LocalDate.parse(n.take(10)) }.getOrNull() } ?: continue
            if (day.plusDays(KEEP_DAYS) < today() && walker.child(item.id, INFO) != null) walker.delete(deleted.id, item)
        }
        if (walker.list(deleted.id).isEmpty()) walker.delete(home, deleted)
    }

    class DeletedNotebook(val entryId: String, val notebookId: String, val title: String, val deletedAt: Long)

    /** Deleted notebooks that can still be brought back, newest first. */
    fun deleted(): List<DeletedNotebook> {
        val deleted = home(make = false)?.let { walker.child(it, DELETED) } ?: return emptyList()
        return walker.list(deleted.id).filter { it.folder }.mapNotNull { e ->
            runCatching {
                val o = JSONObject(readText(e.id, INFO) ?: return@mapNotNull null)
                val id = o.getString("id").takeIf(ID::matches) ?: return@mapNotNull null
                if (walker.child(e.id, id)?.folder != true) return@mapNotNull null
                DeletedNotebook(e.id, id, o.optString("title"), o.optLong("deletedAt"))
            }.getOrNull()
        }.sortedByDescending { it.deletedAt }
    }

    /** Brings a deleted notebook back into the library; the next run saves it again. */
    suspend fun undelete(d: DeletedNotebook) {
        temp.mkdirs()
        val home = home(make = false) ?: throw IOException("Folder is empty")
        val deleted = walker.child(home, DELETED) ?: throw IOException("Nothing deleted")
        val dir = walker.child(d.entryId, d.notebookId) ?: throw IOException("Notebook is gone")
        bring(dir, null, d.title, asCopy = source.library().notebook(d.notebookId) != null, incomplete = true, null)
        walker.list(deleted.id).firstOrNull { it.id == d.entryId }?.let { walker.delete(deleted.id, it) }
    }

    // ---- Restoring ---------------------------------------------------------------------------

    /** What a picked folder holds. */
    class Found(
        /** Notebooks in it that aren't on this tablet, and ones another tablet has in another version. */
        val missing: List<String>,
        val different: List<String>,
        val total: Int,
        val savedAt: Long,
        val deviceName: String,
        internal val library: JSONObject?,
        internal val own: Boolean,
    ) {
        val news get() = missing.size + different.size
    }

    /** Looks what's in the folder; null when Openink never saved there. */
    fun look(): Found? {
        val data = home(make = false)?.let { walker.child(it, DATA) } ?: return null
        val library = readText(data.id, LIBRARY)?.let { t -> runCatching { JSONObject(t) }.getOrNull() }
        if ((library?.optInt("format", 1) ?: 1) > FORMAT) throw NewerFormat()
        val ids = walker.child(data.id, NOTEBOOKS)?.let { n -> walker.list(n.id).filter { it.folder && ID.matches(it.name) }.map { it.name } }.orEmpty()
        val here = source.library()
        val own = library?.optString("device") == device
        val versions = NotesFolderState.savedFromJson(library?.optJSONObject("saved"))
        return Found(
            missing = ids.filter { here.notebook(it) == null },
            // This tablet's own earlier copies are just older: its notes replace them.
            different = if (own) emptyList() else ids.filter { id -> here.notebook(id)?.let { it.modifiedAt != versions[id]?.modifiedAt } == true },
            total = ids.size, savedAt = library?.optLong("savedAt") ?: 0, deviceName = library?.optString("deviceName").orEmpty(),
            library = library, own = own,
        )
    }

    /** Takes over what the folder says is saved, so nothing is written twice. */
    fun adopt(st: NotesFolderState, found: Found, except: Collection<String> = emptyList()) {
        val lib = found.library ?: return
        st.pdfFolders += lib.optJSONArray("pdfFolders").let { a -> if (a == null) emptyList() else (0 until a.length()).map { a.getString(it) } }
        val here = source.library()
        // Records of notebooks that aren't here would count as deleted.
        for ((id, s) in NotesFolderState.savedFromJson(lib.optJSONObject("saved"))) if (here.notebook(id) != null && id !in except) st.notebooks[id] = s
    }

    /** Moves the folder's copies of [ids] into [DELETED], instead of overwriting or forgetting them. */
    fun setAside(st: NotesFolderState, found: Found, ids: Collection<String>) {
        val home = home(make = false) ?: return
        val notebooks = walker.child(home, DATA)?.let { walker.child(it.id, NOTEBOOKS) } ?: return
        val saved = NotesFolderState.savedFromJson(found.library?.optJSONObject("saved"))
        for (id in ids) {
            st.notebooks[id] = saved[id] ?: Saved("Notebook", 0)
            putAway(st, home, notebooks.id, id)
        }
    }

    /** A notebook that couldn't be brought in. */
    class Failed(val id: String, val title: String, val reason: String)

    /**
     * Brings the notebooks of [found] into the library. Ones another tablet has in another version
     * arrive as a copy. Returns what couldn't be brought in; it stays in the folder.
     */
    suspend fun restore(found: Found, incomplete: Boolean, progress: (done: Int, title: String) -> Unit): List<Failed> {
        temp.mkdirs()
        val failed = mutableListOf<Failed>()
        val data = home(make = false)?.let { walker.child(it, DATA) } ?: return failed
        val notebooks = walker.child(data.id, NOTEBOOKS) ?: return failed
        val library = found.library?.let { runCatching { LibraryRepository.parse(it) }.getOrNull() }
        library?.let { source.addFoldersAndTags(it) }
        val saved = NotesFolderState.savedFromJson(found.library?.optJSONObject("saved"))
        for ((n, id) in (found.missing + found.different).withIndex()) {
            coroutineContext.ensureActive()
            val title = library?.notebook(id)?.title ?: saved[id]?.title
            progress(n, title.orEmpty())
            val dir = walker.child(notebooks.id, id) ?: continue
            try {
                bring(dir, library?.notebook(id), title, asCopy = id in found.different, incomplete, library)
            } catch (e: IOException) {
                failed += Failed(id, title ?: UNNAMED, e.message ?: "It couldn't be read")
            } catch (e: org.json.JSONException) {
                failed += Failed(id, title ?: UNNAMED, "It couldn't be read")
            }
        }
        for (name in EXTRAS) runCatching { readText(data.id, name) }.getOrNull()?.let { t -> runCatching { source.mergeExtra(name, t) } }
        return failed
    }

    private suspend fun bring(dir: TreeItem, listed: NotebookMeta?, title: String?, asCopy: Boolean, incomplete: Boolean, library: LibraryRepository.State?) {
        val id = dir.name
        val file = walker.child(dir.id, NOTEBOOK) ?: throw IOException("Its notes haven't arrived in the folder yet")
        val zip = File(temp, "$id.openink")
        val target = if (asCopy) newId() else id
        var finished = false
        try {
            walker.tree.read(file.id).use { input -> zip.outputStream().use { input.copyTo(it) } }
            val about = try { NotebookZip.about(zip)?.let(::JSONObject) } catch (e: java.util.zip.ZipException) { throw IOException("Its file is damaged or not complete yet") }
            val own = about?.let { LibraryRepository.parse(it) }
            val meta = own?.notebooks?.firstOrNull() ?: listed ?: throw IOException("Its details are missing")
            val files = about?.optJSONArray("files").let { a -> if (a == null) emptyList() else (0 until a.length()).map { a.getString(it) } }
            val there = files.mapNotNull { path -> walker.find(dir.id, path.split('/'))?.let { path to it } }
            if (there.size < files.size && !incomplete) throw Incomplete(files.size - there.size)
            // Checked before anything is made here: a cut-off zip has no list of contents and fails above.
            val into = source.notebookDir(target)
            for ((path, item) in there) {
                coroutineContext.ensureActive()
                val to = File(into, path)
                if (!to.canonicalPath.startsWith(into.canonicalPath + File.separator)) continue
                to.parentFile?.mkdirs()
                walker.tree.read(item.id).use { input -> to.outputStream().use { input.copyTo(it) } }
            }
            source.unzip(zip, target)
            if (library == null && own != null) source.addFoldersAndTags(own)
            val lib = source.library()
            val base = listed ?: meta
            val name = title ?: meta.title
            source.addNotebook(
                base.copy(
                    id = target, title = if (asCopy) "$name (from folder)" else name,
                    folderId = base.folderId?.takeIf { lib.folder(it) != null },
                    tags = base.tags.filter { lib.tag(it) != null },
                    kind = meta.kind, modifiedAt = if (asCopy) now() else meta.modifiedAt,
                    notesOf = if (asCopy) null else meta.notesOf,
                ),
            )
            finished = true
        } finally {
            zip.delete()
            if (!finished) withContext(NonCancellable) { source.discard(target) }
        }
    }

    class Incomplete(missing: Int) : IOException(if (missing == 1) "1 of its files hasn't arrived in the folder yet" else "$missing of its files haven't arrived in the folder yet")

    companion object {
        const val HOME = "Openink"
        const val NOTEBOOKS = "notebooks"
        const val NOTEBOOK = "notebook.openink"
        const val LIBRARY = "library.json"
        const val TASKS = "tasks.json"
        const val GRAPH = "graph.json"
        private val EXTRAS = listOf(TASKS, GRAPH)
        private const val INFO = "deleted.json"
        const val FORMAT = 1
        private const val UNNAMED = "Notebook without a name"
        /** Names become file paths on this tablet: only ids Openink makes. */
        private val ID = Regex("[A-Za-z0-9-]{1,64}")
        const val KEEP_DAYS = 30L
    }
}
