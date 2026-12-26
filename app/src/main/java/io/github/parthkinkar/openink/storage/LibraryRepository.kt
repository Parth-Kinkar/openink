package io.github.parthkinkar.openink.storage

import io.github.parthkinkar.openink.model.Folder
import io.github.parthkinkar.openink.model.NotebookKind
import io.github.parthkinkar.openink.model.NotebookMeta
import io.github.parthkinkar.openink.model.PageTemplate
import io.github.parthkinkar.openink.model.newId
import io.github.parthkinkar.openink.model.Paper
import io.github.parthkinkar.openink.model.PageStyle
import io.github.parthkinkar.openink.model.PaperSize
import io.github.parthkinkar.openink.model.Tag
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.github.parthkinkar.openink.canvas.Brushes
import io.github.parthkinkar.openink.canvas.PagePainter
import java.io.InputStream
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The library: every folder and notebook, kept in memory and saved to `library.json`.
 *
 * Changes happen on the main thread and show up in the UI right away through [state]; the file
 * is rewritten in the background after each change.
 */
class LibraryRepository(
    root: File,
    private val notebookStore: NotebookStore,
    private val scope: CoroutineScope,
) {
    /**
     * [rev] counts structural changes (folders, titles, moves, new and deleted notebooks), so
     * Drive sync can tell whether the library changed since it last uploaded it.
     */
    data class State(
        val folders: List<Folder>,
        val notebooks: List<NotebookMeta>,
        val rev: Long = 0,
        val tags: List<Tag> = emptyList(),
    ) {
        /** Tags in list order. */
        val sortedTags: List<Tag> get() = tags.sortedWith(compareBy({ it.position }, { it.name.lowercase() }))
        fun tag(id: String) = tags.firstOrNull { it.id == id }

        /** [ids] as tags (unknown ids dropped), in the item's order. */
        fun tagsOf(ids: List<String>): List<Tag> = ids.mapNotNull { tag(it) }

        /** A folder's colour: its first coloured tag, else its own colour; null = the default. */
        fun folderColorArgb(f: Folder): Int? = tagsOf(f.tags).firstNotNullOfOrNull { it.colorArgb } ?: f.colorArgb

        /** A notebook's colour: its first coloured tag (notebooks have no colour of their own). */
        fun notebookColorArgb(n: NotebookMeta): Int? = tagsOf(n.tags).firstNotNullOfOrNull { it.colorArgb }

        /** Folders and notebooks carrying tag [id]. */
        fun tagUseCount(id: String) = folders.count { id in it.tags } + notebooks.count { id in it.tags }

        fun foldersIn(parentId: String?) = folders.filter { it.parentId == parentId }.sortedWith(compareBy(NaturalOrder) { it.name })
        fun notebooksIn(folderId: String?) = notebooks.filter { it.folderId == folderId }.sortedByDescending { it.modifiedAt }
        fun folder(id: String?) = folders.firstOrNull { it.id == id }
        fun notebook(id: String) = notebooks.firstOrNull { it.id == id }

        /** Folders from the top level down to [folderId], for the breadcrumb bar. */
        fun pathTo(folderId: String?): List<Folder> {
            val path = ArrayDeque<Folder>()
            var current = folder(folderId)
            while (current != null && path.size < 64) {
                path.addFirst(current)
                current = folder(current.parentId)
            }
            return path.toList()
        }

        /** [folderId] plus every folder nested inside it, at any depth. */
        fun subtreeIds(folderId: String): Set<String> {
            val result = mutableSetOf(folderId)
            var frontier = listOf(folderId)
            while (frontier.isNotEmpty()) {
                frontier = folders.filter { it.parentId in frontier && it.id !in result }.map { it.id }
                result += frontier
            }
            return result
        }

        /** The side notes of a notebook, if it has any (two tablets may each have made some: the first ones). */
        fun notesOf(notebookId: String) = notebooks.filter { it.notesOf == notebookId }.minByOrNull { it.createdAt }

        /** Number of folders and notebooks directly inside [folderId]. */
        fun itemCount(folderId: String) =
            folders.count { it.parentId == folderId } + notebooks.count { it.folderId == folderId }

        /** When anything in a folder last changed: its newest notebook at any depth, or when it was made. */
        fun folderModifiedAt(folderId: String): Long {
            val inside = subtreeIds(folderId)
            return notebooks.filter { it.folderId in inside }.maxOfOrNull { it.modifiedAt }
                ?: folder(folderId)?.createdAt ?: 0L
        }

        /** Next free place at the end of the hand-made order of [parentId]'s folders. */
        fun nextFolderPosition(parentId: String?) = (folders.filter { it.parentId == parentId }.maxOfOrNull { it.position } ?: 0L) + 1

        /** Next free place at the end of the hand-made order of [folderId]'s notebooks. */
        fun nextNotebookPosition(folderId: String?) = (notebooks.filter { it.folderId == folderId }.maxOfOrNull { it.position } ?: 0L) + 1
    }

    private val file = File(root, "library.json")
    private val _state = MutableStateFlow(load())
    val state: StateFlow<State> = _state.asStateFlow()

    /** Called after every change made by the user (not by sync). [content] = only a notebook's contents changed. */
    var onChanged: ((content: Boolean) -> Unit)? = null
    /** Called when the user deletes notebooks (directly or with their folder). */
    var onNotebooksDeleted: ((List<String>) -> Unit)? = null
    /** Called when the user deletes folders (with their subfolders) or tags: their ids. */
    var onItemsDeleted: ((Collection<String>) -> Unit)? = null

    // ---- Folders -----------------------------------------------------------------------------

    fun createFolder(name: String, parentId: String?): Folder {
        val folder = Folder(newId(), name.trim(), parentId, System.currentTimeMillis(),
            position = _state.value.nextFolderPosition(parentId))
        change { it.copy(folders = it.folders + folder) }
        return folder
    }

    fun renameFolder(id: String, name: String) = change { s ->
        s.copy(folders = s.folders.map { if (it.id == id) it.copy(name = name.trim()) else it })
    }

    /** Moves a folder (with everything inside it). A folder can't be moved into itself or its own subfolders. */
    fun moveFolder(id: String, newParentId: String?) = change { s ->
        if (newParentId != null && newParentId in s.subtreeIds(id)) return@change s
        val position = s.nextFolderPosition(newParentId)
        s.copy(folders = s.folders.map { if (it.id == id) it.copy(parentId = newParentId, position = position) else it })
    }

    /** Folder colour (ARGB), or null for the default. */
    fun setFolderColor(id: String, argb: Int?) = change { s ->
        s.copy(folders = s.folders.map { if (it.id == id) it.copy(colorArgb = argb) else it })
    }

    /**
     * Hand-made ("Custom") order of one folder's contents: [folderIds] (its subfolders) and
     * [notebookIds] (its notebooks) get places 1, 2, 3… in the given order. One change.
     */
    fun setOrder(folderIds: List<String>, notebookIds: List<String>) = change { s ->
        val fPlace = folderIds.withIndex().associate { it.value to it.index + 1L }
        val nPlace = notebookIds.withIndex().associate { it.value to it.index + 1L }
        s.copy(
            folders = s.folders.map { f -> fPlace[f.id]?.let { f.copy(position = it) } ?: f },
            notebooks = s.notebooks.map { n -> nPlace[n.id]?.let { n.copy(position = it) } ?: n },
        )
    }

    /**
     * Moves several folders and notebooks into [destId] in one change. Folders that would end up
     * inside themselves are skipped.
     */
    fun moveItems(folderIds: Collection<String>, notebookIds: Collection<String>, destId: String?) = change { s ->
        var next = s.nextFolderPosition(destId)
        val folders = s.folders.map { f ->
            if (f.id !in folderIds || f.parentId == destId || (destId != null && destId in s.subtreeIds(f.id))) f
            else f.copy(parentId = destId, position = next++)
        }
        var nextNb = s.nextNotebookPosition(destId)
        val notebooks = s.notebooks.map { n ->
            if (n.id !in notebookIds || n.folderId == destId) n else n.copy(folderId = destId, position = nextNb++)
        }
        s.copy(folders = folders, notebooks = notebooks)
    }

    /** Deletes several folders (with everything inside) and notebooks in one change. */
    fun deleteItems(folderIds: Collection<String>, notebookIds: Collection<String>) {
        val s = _state.value
        val doomedFolders = folderIds.flatMap { s.subtreeIds(it) }.toSet()
        val doomedNotebooks = s.notebooks.filter { it.folderId in doomedFolders || it.id in notebookIds }.map { it.id }
        change {
            it.copy(
                folders = it.folders.filter { f -> f.id !in doomedFolders },
                notebooks = it.notebooks.filter { n -> n.id !in doomedNotebooks },
            )
        }
        scope.launch(DiskDispatcher) { doomedNotebooks.forEach(notebookStore::deleteNotebook) }
        if (doomedNotebooks.isNotEmpty()) onNotebooksDeleted?.invoke(doomedNotebooks)
        if (doomedFolders.isNotEmpty()) onItemsDeleted?.invoke(doomedFolders)
    }

    /** Deletes a folder and everything inside it: subfolders and notebooks, including their ink. */
    fun deleteFolder(id: String) {
        val s = _state.value
        val doomedFolders = s.subtreeIds(id)
        val doomedNotebooks = s.notebooks.filter { it.folderId in doomedFolders }.map { it.id }
        change {
            it.copy(
                folders = it.folders.filter { f -> f.id !in doomedFolders },
                notebooks = it.notebooks.filter { n -> n.id !in doomedNotebooks },
            )
        }
        scope.launch(DiskDispatcher) { doomedNotebooks.forEach(notebookStore::deleteNotebook) }
        if (doomedNotebooks.isNotEmpty()) onNotebooksDeleted?.invoke(doomedNotebooks)
        if (doomedFolders.isNotEmpty()) onItemsDeleted?.invoke(doomedFolders)
    }

    // ---- Tags --------------------------------------------------------------------------------

    fun createTag(name: String, colorArgb: Int?): Tag {
        val s = _state.value
        val tag = Tag(newId(), name.trim(), colorArgb, (s.tags.maxOfOrNull { it.position } ?: 0L) + 1)
        change { it.copy(tags = it.tags + tag) }
        return tag
    }

    fun updateTag(id: String, name: String, colorArgb: Int?) = change { s ->
        s.copy(tags = s.tags.map { if (it.id == id) it.copy(name = name.trim(), colorArgb = colorArgb) else it })
    }

    /** Deletes a tag; the folders and notebooks that had it just lose it. */
    fun deleteTag(id: String) {
        change { s ->
            s.copy(
                tags = s.tags.filter { it.id != id },
                folders = s.folders.map { if (id in it.tags) it.copy(tags = it.tags - id) else it },
                notebooks = s.notebooks.map { if (id in it.tags) it.copy(tags = it.tags - id) else it },
            )
        }
        onItemsDeleted?.invoke(listOf(id))
    }

    /** Replaces the tags of one folder or notebook ([tagIds] in order: the first coloured one gives the colour). */
    fun setTags(folderId: String?, notebookId: String?, tagIds: List<String>) = change { s ->
        s.copy(
            folders = s.folders.map { if (it.id == folderId) it.copy(tags = tagIds.distinct()) else it },
            notebooks = s.notebooks.map { if (it.id == notebookId) it.copy(tags = tagIds.distinct()) else it },
        )
    }

    /** Adds [add] (after the existing tags) and removes [remove] on several items, in one change. */
    fun changeTags(folderIds: Collection<String>, notebookIds: Collection<String>, add: List<String>, remove: Set<String>) = change { s ->
        fun edit(tags: List<String>) = (tags.filter { it !in remove } + add).distinct()
        s.copy(
            folders = s.folders.map { if (it.id in folderIds) it.copy(tags = edit(it.tags)) else it },
            notebooks = s.notebooks.map { if (it.id in notebookIds) it.copy(tags = edit(it.tags)) else it },
        )
    }

    // ---- Notebooks ---------------------------------------------------------------------------

    fun createNotebook(title: String, folderId: String?, style: PageStyle, kind: NotebookKind): NotebookMeta {
        val now = System.currentTimeMillis()
        // A canvas has no page size or custom (PDF) size.
        val look = style.copy(customWidth = 0f, customHeight = 0f)
            .let { if (kind == NotebookKind.CANVAS) it.copy(size = PaperSize.A4, landscape = false) else it }
        val meta = NotebookMeta(newId(), title.trim(), folderId, now, now, look.template, kind,
            position = _state.value.nextNotebookPosition(folderId))
        change { it.copy(notebooks = it.notebooks + meta) }
        scope.launch(DiskDispatcher) {
            notebookStore.createNotebook(meta.id, kind, look)
            // An empty notebook still gets a thumbnail showing its paper.
            runCatching {
                val info = notebookStore.readInfo(meta.id)
                val renderer = Brushes.createOffscreenRenderer()
                val thumb = when (kind) {
                    NotebookKind.PAGES -> PagePainter.renderThumbnail(info.pages.first().style, emptyList(), emptyList(), null, renderer, THUMB_WIDTH_PX)
                    NotebookKind.CANVAS -> PagePainter.renderCanvas(info.style, emptyList(), emptyList(), null,
                        android.graphics.RectF(0f, 0f, Paper.WIDTH, Paper.HEIGHT), renderer, THUMB_WIDTH_PX, THUMB_HEIGHT_PX)
                }
                notebookStore.writeThumbnail(meta.id, thumb)
            }
        }
        return meta
    }

    /**
     * Imports one or more PDFs, one after another, as one new page notebook in [folderId] (one page
     * per PDF page, the PDF under the ink) and makes its thumbnail. PDFs that can't be read are
     * skipped and returned (by index, with the error). Throws [PdfsUnreadableException] if
     * none can be read. Call from the main thread; the work
     * runs on the disk thread.
     */
    suspend fun importPdfs(title: String, folderId: String?, inputs: List<() -> InputStream>): Pair<NotebookMeta, Map<Int, Exception>> {
        val id = newId()
        val failed = withContext(DiskDispatcher) {
            val (info, failed) = notebookStore.createFromPdfs(id, inputs)
            runCatching {
                val first = info.pages.first()
                val thumb = PagePainter.renderThumbnail(
                    first.style, emptyList(), emptyList(), null, Brushes.createOffscreenRenderer(), THUMB_WIDTH_PX,
                    pdf = first.pdf?.let { notebookStore.assetsDir(id) to it },
                )
                notebookStore.writeThumbnail(id, thumb)
            }
            failed
        }
        val now = System.currentTimeMillis()
        val meta = NotebookMeta(id, title.trim().ifEmpty { "Imported PDF" }, folderId, now, now, PageTemplate.BLANK, NotebookKind.PAGES,
            position = _state.value.nextNotebookPosition(folderId))
        change { it.copy(notebooks = it.notebooks + meta) }
        return meta to failed
    }

    /** Lists side notes in the library, once something is written in them (their files are made by the editor). */
    fun addSideNotes(id: String, of: String, nightMode: Boolean) {
        val s = _state.value
        val source = s.notebook(of) ?: return
        if (s.notebook(id) != null) return
        val now = System.currentTimeMillis()
        change {
            it.copy(notebooks = it.notebooks + NotebookMeta(id, "${source.title.ifBlank { "Untitled" }} - Notes", source.folderId, now, now, PageTemplate.RULED,
                nightMode = nightMode, position = s.nextNotebookPosition(source.folderId), notesOf = of))
        }
    }

    fun renameNotebook(id: String, title: String) = updateNotebook(id) { it.copy(title = title.trim()) }

    fun moveNotebook(id: String, folderId: String?) {
        val position = _state.value.nextNotebookPosition(folderId)
        updateNotebook(id) { if (it.folderId == folderId) it else it.copy(folderId = folderId, position = position) }
    }

    fun setFavorite(id: String, favorite: Boolean) = updateNotebook(id) { it.copy(favorite = favorite) }

    fun setViewOnly(id: String, viewOnly: Boolean) = updateNotebook(id) { it.copy(viewOnly = viewOnly) }

    fun setNightMode(id: String, nightMode: Boolean) = updateNotebook(id) { it.copy(nightMode = nightMode) }

    /** The notebook's contents were saved. Not a structural change. */
    fun markModified(id: String) = change(structural = false) { s ->
        s.copy(notebooks = s.notebooks.map { if (it.id == id) it.copy(modifiedAt = System.currentTimeMillis()) else it })
    }

    fun deleteNotebook(id: String) {
        change { s -> s.copy(notebooks = s.notebooks.filter { it.id != id }) }
        scope.launch(DiskDispatcher) { notebookStore.deleteNotebook(id) }
        onNotebooksDeleted?.invoke(listOf(id))
    }

    private fun updateNotebook(id: String, transform: (NotebookMeta) -> NotebookMeta) = change { s ->
        s.copy(notebooks = s.notebooks.map { if (it.id == id) transform(it) else it })
    }

    // ---- Changes coming from Drive sync (main thread; not reported back to sync) ---------------

    /** Adds or replaces a notebook's entry (after its files were downloaded). */
    fun upsertFromSync(meta: NotebookMeta) = change(structural = false, fromSync = true) { s ->
        s.copy(notebooks = s.notebooks.filter { it.id != meta.id } + meta)
    }

    /** Removes a notebook deleted on another device (its files are deleted too). */
    fun deleteFromSync(id: String) {
        change(structural = false, fromSync = true) { s -> s.copy(notebooks = s.notebooks.filter { it.id != id }) }
        scope.launch(DiskDispatcher) { notebookStore.deleteNotebook(id) }
    }

    /**
     * Removes folders and tags deleted on another device. The folders' notebooks were deleted
     * before; folders and notebooks that just lose a deleted tag keep everything else.
     */
    fun removeFromSync(folderIds: Set<String>, tagIds: Set<String>) = change(structural = false, fromSync = true) { s ->
        s.copy(
            folders = s.folders.filter { it.id !in folderIds }.map { f -> if (f.tags.any { it in tagIds }) f.copy(tags = f.tags - tagIds) else f },
            notebooks = s.notebooks.map { n -> if (n.tags.any { it in tagIds }) n.copy(tags = n.tags - tagIds) else n },
            tags = s.tags.filter { it.id !in tagIds },
        )
    }

    /**
     * Merges the library from Drive: folders and tags missing here are added, except [deleted] ones
     * (deleted here or on another device). With [adoptRemote]
     * (only the other device changed things since the last sync), names, parents, titles and
     * folders of existing items follow the other device too.
     */
    fun mergeFromSync(remote: State, adoptRemote: Boolean, deleted: Set<String>) = change(structural = false, fromSync = true) { s ->
        val remoteFolders = remote.folders.associateBy { it.id }
        val localIds = s.folders.map { it.id }.toSet()
        val folders = s.folders.map { f -> if (adoptRemote) remoteFolders[f.id] ?: f else f } +
            remote.folders.filter { it.id !in localIds && it.id !in deleted }
        val remoteNotebooks = remote.notebooks.associateBy { it.id }
        val notebooks = if (!adoptRemote) s.notebooks else s.notebooks.map { n ->
            remoteNotebooks[n.id]?.let { r -> n.copy(title = r.title, folderId = r.folderId, viewOnly = r.viewOnly, nightMode = r.nightMode, favorite = r.favorite, position = r.position, tags = r.tags) } ?: n
        }
        // Tags: like folders, new ones are always added; existing ones follow the other device with adoptRemote.
        val remoteTags = remote.tags.associateBy { it.id }
        val localTagIds = s.tags.map { it.id }.toSet()
        val tags = s.tags.map { t -> if (adoptRemote) remoteTags[t.id] ?: t else t } + remote.tags.filter { it.id !in localTagIds && it.id !in deleted }
        s.copy(folders = folders, notebooks = notebooks, tags = tags)
    }

    // ---- Persistence -------------------------------------------------------------------------

    private fun change(structural: Boolean = true, fromSync: Boolean = false, transform: (State) -> State) {
        _state.update { old -> transform(old).let { if (structural) it.copy(rev = old.rev + 1) else it } }
        val snapshot = _state.value
        scope.launch(DiskDispatcher) { save(snapshot) }
        if (!fromSync) onChanged?.invoke(!structural)
    }

    private fun load(): State = if (file.exists()) parse(JSONObject(file.readText())) else State(emptyList(), emptyList())

    private fun save(state: State) = writeAtomically(file) { it.write(toJson(state).toString(2).toByteArray()) }

    companion object {
        /** library.json → State. Also reads the copy kept in Google Drive. */
        fun parse(json: JSONObject): State {
            val folders = json.optJSONArray("folders").objects().map {
                Folder(
                    id = it.getString("id"),
                    name = it.getString("name"),
                    parentId = it.optStringOrNull("parentId"),
                    createdAt = it.optLong("createdAt"),
                    colorArgb = if (it.has("color") && !it.isNull("color")) it.optLong("color").toInt() else null,
                    position = it.optLong("position", 0),
                    tags = it.optJSONArray("tags").strings(),
                )
            }
            val notebooks = json.optJSONArray("notebooks").objects().map {
                NotebookMeta(
                    id = it.getString("id"),
                    title = it.getString("title"),
                    folderId = it.optStringOrNull("folderId"),
                    createdAt = it.optLong("createdAt"),
                    modifiedAt = it.optLong("modifiedAt"),
                    template = PageTemplate.entries.firstOrNull { t -> t.name == it.optString("template") }
                        ?: PageTemplate.BLANK,
                    kind = NotebookKind.entries.firstOrNull { k -> k.name == it.optString("kind") }
                        ?: NotebookKind.PAGES,
                    viewOnly = it.optBoolean("viewOnly", false),
                    nightMode = it.optBoolean("nightMode", false),
                    favorite = it.optBoolean("favorite", false),
                    tags = it.optJSONArray("tags").strings(),
                    position = it.optLong("position", 0),
                    notesOf = it.optStringOrNull("notesOf"),
                )
            }
            val tags = json.optJSONArray("tags").objects().map {
                Tag(
                    id = it.getString("id"),
                    name = it.getString("name"),
                    colorArgb = if (it.has("color") && !it.isNull("color")) it.optLong("color").toInt() else null,
                    position = it.optLong("position", 0),
                )
            }
            return State(folders, notebooks, json.optLong("rev", 0), tags)
        }

        fun toJson(state: State): JSONObject = JSONObject()
            .put("version", 1)
            .put("rev", state.rev)
            .put("folders", JSONArray(state.folders.map {
                JSONObject().put("id", it.id).put("name", it.name)
                    .put("parentId", it.parentId ?: JSONObject.NULL).put("createdAt", it.createdAt)
                    .put("position", it.position)
                    .apply { it.colorArgb?.let { c -> put("color", c.toLong() and 0xFFFFFFFFL) } }
                    .put("tags", JSONArray(it.tags))
            }))
            .put("notebooks", JSONArray(state.notebooks.map {
                JSONObject().put("id", it.id).put("title", it.title)
                    .put("folderId", it.folderId ?: JSONObject.NULL)
                    .put("createdAt", it.createdAt).put("modifiedAt", it.modifiedAt)
                    .put("template", it.template.name)
                    .put("kind", it.kind.name)
                    .put("viewOnly", it.viewOnly)
                    .put("nightMode", it.nightMode)
                    .put("favorite", it.favorite)
                    .put("position", it.position)
                    .put("tags", JSONArray(it.tags))
                    .apply { it.notesOf?.let { of -> put("notesOf", of) } }
            }))
            .put("tags", JSONArray(state.tags.map {
                JSONObject().put("id", it.id).put("name", it.name).put("position", it.position)
                    .put("color", it.colorArgb?.let { c -> c.toLong() and 0xFFFFFFFFL } ?: JSONObject.NULL)
            }))
    }
}

internal fun JSONArray?.objects(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).map { getJSONObject(it) }

internal fun JSONArray?.strings(): List<String> =
    if (this == null) emptyList() else (0 until length()).map { getString(it) }

internal fun JSONObject.optStringOrNull(key: String): String? =
    if (isNull(key)) null else optString(key).ifEmpty { null }

/** Library thumbnail size, pixels (same as the editor's). */
private const val THUMB_WIDTH_PX = 360
private const val THUMB_HEIGHT_PX = 509


/** Name order that reads runs of digits as numbers (case-insensitive): "2" before "10", "Week 2" before "Week 10". */
val NaturalOrder: Comparator<String> = Comparator { a, b ->
    var i = 0
    var j = 0
    while (i < a.length && j < b.length) {
        if (a[i].isDigit() && b[j].isDigit()) {
            var ie = i; while (ie < a.length && a[ie].isDigit()) ie++
            var je = j; while (je < b.length && b[je].isDigit()) je++
            val na = a.substring(i, ie).trimStart('0')
            val nb = b.substring(j, je).trimStart('0')
            // More digits (without leading zeros) means a bigger number; equal lengths compare digit by digit.
            val c = if (na.length != nb.length) na.length.compareTo(nb.length) else na.compareTo(nb)
            if (c != 0) return@Comparator c
            i = ie; j = je
        } else {
            val c = a[i].lowercaseChar().compareTo(b[j].lowercaseChar())
            if (c != 0) return@Comparator c
            i++; j++
        }
    }
    (a.length - i).compareTo(b.length - j).let { if (it != 0) it else String.CASE_INSENSITIVE_ORDER.compare(a, b) }
}
