package io.github.parthkinkar.openink.ui

import android.graphics.Bitmap
import io.github.parthkinkar.openink.canvas.Brushes
import io.github.parthkinkar.openink.canvas.InfiniteCanvasView
import io.github.parthkinkar.openink.canvas.InkSurfaceView
import io.github.parthkinkar.openink.canvas.PagedCanvasView
import io.github.parthkinkar.openink.model.NotebookKind
import io.github.parthkinkar.openink.model.PageTemplate
import io.github.parthkinkar.openink.storage.DiskDispatcher
import io.github.parthkinkar.openink.storage.LibraryRepository
import io.github.parthkinkar.openink.storage.NotebookStore
import androidx.ink.strokes.Stroke
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Loading and autosave for one open notebook (pages or infinite canvas).
 *
 * The surface reports what changed; a save runs [SAVE_DELAY_MS] after the last change, so a burst of
 * strokes produces one save. [flush] saves right away; it runs when leaving the notebook or when
 * the app goes to the background.
 */
class EditorSession(
    private val notebookId: String,
    private val store: NotebookStore,
    private val library: LibraryRepository,
    /** App-wide scope, so a save in flight finishes even after the screen closes. */
    private val scope: CoroutineScope,
    /** Side notes: the notebook they belong to. They're listed in the library once something is written. */
    private val notesOf: String? = null,
) {
    lateinit var surface: InkSurfaceView
    /** Night mode of side notes that aren't in the library yet. */
    var nightMode = false

    private val dirtyRegions = mutableSetOf<String>()
    private var structureDirty = false
    private var thumbnailDirty = false
    private var pending: Job? = null

    /** Loads the notebook from disk (on the disk thread) into [surface]. */
    suspend fun load() {
        val info = withContext(DiskDispatcher) { store.readInfo(notebookId) }
        when (val s = surface) {
            is PagedCanvasView -> {
                val pages = withContext(DiskDispatcher) {
                    info.pages.map {
                        PagedCanvasView.PageState(
                            it,
                            store.readStrokes(notebookId, it.id).toMutableList(),
                            store.readPageElements(notebookId, it.id).toMutableList(),
                        )
                    }
                }
                s.setPages(pages)
            }
            is InfiniteCanvasView -> {
                val tiles = withContext(DiskDispatcher) { store.readTiles(notebookId) }
                s.setContent(info.style, tiles)
            }
        }
    }

    fun regionModified(key: String) {
        dirtyRegions += key
        // A page notebook's thumbnail shows its first page only.
        if ((surface as? PagedCanvasView)?.isCover(key) != false) thumbnailDirty = true
        schedule()
    }

    fun structureChanged() {
        structureDirty = true
        thumbnailDirty = true
        schedule()
    }

    private fun schedule() {
        pending?.cancel()
        pending = scope.launch {
            delay(SAVE_DELAY_MS)
            flush()
        }
    }

    /** Must be called on the main thread: it takes a copy of the changed data, then writes it in the background. */
    fun flush() {
        pending?.cancel()
        pending = null
        if (!::surface.isInitialized) return
        if (dirtyRegions.isEmpty() && !structureDirty && !thumbnailDirty) return

        val writes: List<() -> Unit>
        val thumbnail: ((Bitmap) -> Unit) -> Unit
        when (val s = surface) {
            is PagedCanvasView -> {
                val pages = if (structureDirty) s.savedPages() else null
                val strokes = dirtyRegions.mapNotNull { id -> s.strokesOf(id)?.let { id to it } }
                val elements = dirtyRegions.mapNotNull { id -> s.elementsOf(id)?.let { id to it } }
                // The notebook's default style for new pages follows the first page.
                val defaultStyle = s.pageList().firstOrNull()?.style ?: io.github.parthkinkar.openink.model.PageStyle()
                writes = buildList {
                    // Page list first: it also deletes files of removed pages.
                    pages?.let { add { store.writeInfo(notebookId, NotebookStore.Info(NotebookKind.PAGES, defaultStyle, it)) } }
                    for ((pageId, list) in strokes) add { store.writeStrokes(notebookId, pageId, list) }
                    for ((pageId, list) in elements) add { store.writePageElements(notebookId, pageId, list) }
                }
                val job = if (thumbnailDirty) s.thumbnailJob() else null
                thumbnail = { save -> job?.invoke(offscreenRenderer, THUMB_WIDTH_PX)?.let(save) }
            }
            is InfiniteCanvasView -> {
                val style = s.style
                val tiles = dirtyRegions.map { Triple(it, s.strokesOf(it), s.elementsOf(it)) }
                writes = buildList {
                    if (structureDirty) add { store.writeInfo(notebookId, NotebookStore.Info(NotebookKind.CANVAS, style, emptyList())) }
                    for ((key, list, objects) in tiles) add { store.writeTile(notebookId, key, list, objects) }
                }
                val job = if (thumbnailDirty) s.thumbnailJob() else null
                thumbnail = { save -> job?.invoke(offscreenRenderer, THUMB_WIDTH_PX, THUMB_HEIGHT_PX)?.let(save) }
            }
            else -> return
        }
        dirtyRegions.clear()
        structureDirty = false
        thumbnailDirty = false

        scope.launch(DiskDispatcher) {
            writes.forEach { it() }
            thumbnail { bitmap ->
                store.writeThumbnail(notebookId, bitmap)
                bitmap.recycle()
            }
            // After the files are written, so the library reloads the new thumbnail.
            withContext(Dispatchers.Main) {
                notesOf?.let { library.addSideNotes(notebookId, it, nightMode) }
                library.markModified(notebookId)
            }
        }
    }

    private companion object {
        const val SAVE_DELAY_MS = 1200L
        const val THUMB_WIDTH_PX = 360
        const val THUMB_HEIGHT_PX = 509 // A4 proportions, like page thumbnails
        val offscreenRenderer by lazy { Brushes.createOffscreenRenderer() }
    }
}
