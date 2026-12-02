package io.github.parthkinkar.openink.storage

import io.github.parthkinkar.openink.model.Folder
import io.github.parthkinkar.openink.model.NotebookKind
import io.github.parthkinkar.openink.model.NotebookMeta
import io.github.parthkinkar.openink.model.PageTemplate
import io.github.parthkinkar.openink.model.newId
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
    data class State(val folders: List<Folder>, val notebooks: List<NotebookMeta>) {
        fun foldersIn(parentId: String?) = folders.filter { it.parentId == parentId }.sortedBy { it.name.lowercase() }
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

        /** Number of folders and notebooks directly inside [folderId]. */
        fun itemCount(folderId: String) =
            folders.count { it.parentId == folderId } + notebooks.count { it.folderId == folderId }
    }

    private val file = File(root, "library.json")
    private val _state = MutableStateFlow(load())
    val state: StateFlow<State> = _state.asStateFlow()

    // ---- Folders -----------------------------------------------------------------------------

    fun createFolder(name: String, parentId: String?): Folder {
        val folder = Folder(newId(), name.trim(), parentId, System.currentTimeMillis())
        change { it.copy(folders = it.folders + folder) }
        return folder
    }

    fun renameFolder(id: String, name: String) = change { s ->
        s.copy(folders = s.folders.map { if (it.id == id) it.copy(name = name.trim()) else it })
    }

    /** Moves a folder (with everything inside it). A folder can't be moved into itself or its own subfolders. */
    fun moveFolder(id: String, newParentId: String?) = change { s ->
        if (newParentId != null && newParentId in s.subtreeIds(id)) return@change s
        s.copy(folders = s.folders.map { if (it.id == id) it.copy(parentId = newParentId) else it })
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
    }

    // ---- Notebooks ---------------------------------------------------------------------------

    fun createNotebook(title: String, folderId: String?, template: PageTemplate, kind: NotebookKind): NotebookMeta {
        val now = System.currentTimeMillis()
        val meta = NotebookMeta(newId(), title.trim(), folderId, now, now, template, kind)
        change { it.copy(notebooks = it.notebooks + meta) }
        scope.launch(DiskDispatcher) { notebookStore.createNotebook(meta.id, kind, template) }
        return meta
    }

    /**
     * Imports a PDF as a new page notebook in [folderId] (one page per PDF page, the PDF under the
     * ink) and makes its thumbnail. Call from the main thread; the work runs on the disk thread.
     * Throws if the PDF can't be read ([PdfPasswordException] for password-protected files).
     */
    suspend fun importPdf(title: String, folderId: String?, input: () -> InputStream): NotebookMeta {
        val id = newId()
        withContext(DiskDispatcher) {
            val info = input().use { notebookStore.createFromPdf(id, it) }
            runCatching {
                val first = info.pages.first()
                val thumb = PagePainter.renderThumbnail(
                    first.style, emptyList(), emptyList(), null, Brushes.createOffscreenRenderer(), THUMB_WIDTH_PX,
                    pdf = first.pdf?.let { notebookStore.assetsDir(id) to it },
                )
                notebookStore.writeThumbnail(id, thumb)
            }
        }
        val now = System.currentTimeMillis()
        val meta = NotebookMeta(id, title.trim().ifEmpty { "Imported PDF" }, folderId, now, now, PageTemplate.BLANK, NotebookKind.PAGES)
        change { it.copy(notebooks = it.notebooks + meta) }
        return meta
    }

    fun renameNotebook(id: String, title: String) = updateNotebook(id) { it.copy(title = title.trim()) }

    fun moveNotebook(id: String, folderId: String?) = updateNotebook(id) { it.copy(folderId = folderId) }

    fun setViewOnly(id: String, viewOnly: Boolean) = updateNotebook(id) { it.copy(viewOnly = viewOnly) }

    fun markModified(id: String) = updateNotebook(id) { it.copy(modifiedAt = System.currentTimeMillis()) }

    fun deleteNotebook(id: String) {
        change { s -> s.copy(notebooks = s.notebooks.filter { it.id != id }) }
        scope.launch(DiskDispatcher) { notebookStore.deleteNotebook(id) }
    }

    private fun updateNotebook(id: String, transform: (NotebookMeta) -> NotebookMeta) = change { s ->
        s.copy(notebooks = s.notebooks.map { if (it.id == id) transform(it) else it })
    }

    // ---- Persistence -------------------------------------------------------------------------

    private fun change(transform: (State) -> State) {
        _state.update(transform)
        val snapshot = _state.value
        scope.launch(DiskDispatcher) { save(snapshot) }
    }

    private fun load(): State {
        if (!file.exists()) return State(emptyList(), emptyList())
        val json = JSONObject(file.readText())
        val folders = json.optJSONArray("folders").objects().map {
            Folder(
                id = it.getString("id"),
                name = it.getString("name"),
                parentId = it.optStringOrNull("parentId"),
                createdAt = it.optLong("createdAt"),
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
            )
        }
        return State(folders, notebooks)
    }

    private fun save(state: State) {
        val json = JSONObject()
            .put("version", 1)
            .put("folders", JSONArray(state.folders.map {
                JSONObject().put("id", it.id).put("name", it.name)
                    .put("parentId", it.parentId ?: JSONObject.NULL).put("createdAt", it.createdAt)
            }))
            .put("notebooks", JSONArray(state.notebooks.map {
                JSONObject().put("id", it.id).put("title", it.title)
                    .put("folderId", it.folderId ?: JSONObject.NULL)
                    .put("createdAt", it.createdAt).put("modifiedAt", it.modifiedAt)
                    .put("template", it.template.name)
                    .put("kind", it.kind.name)
                    .put("viewOnly", it.viewOnly)
            }))
        writeAtomically(file) { it.write(json.toString(2).toByteArray()) }
    }
}

internal fun JSONArray?.objects(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).map { getJSONObject(it) }

internal fun JSONObject.optStringOrNull(key: String): String? =
    if (isNull(key)) null else optString(key).ifEmpty { null }

/** Library thumbnail width, pixels (same as the editor's). */
private const val THUMB_WIDTH_PX = 360
