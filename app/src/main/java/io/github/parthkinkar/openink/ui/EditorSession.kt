package io.github.parthkinkar.openink.ui

import android.graphics.Bitmap
import android.util.Log
import io.github.parthkinkar.openink.canvas.Brushes
import io.github.parthkinkar.openink.canvas.InfiniteCanvasView
import io.github.parthkinkar.openink.canvas.InkSurfaceView
import io.github.parthkinkar.openink.canvas.PagedCanvasView
import io.github.parthkinkar.openink.canvas.LinkMarks
import io.github.parthkinkar.openink.canvas.PendingLayerReads
import io.github.parthkinkar.openink.canvas.readVisibilityKey
import io.github.parthkinkar.openink.model.NOTES_LAYER_ID
import io.github.parthkinkar.openink.model.NotebookKind
import io.github.parthkinkar.openink.model.Page
import io.github.parthkinkar.openink.model.PageTemplate
import io.github.parthkinkar.openink.storage.DiskDispatcher
import io.github.parthkinkar.openink.storage.LibraryRepository
import io.github.parthkinkar.openink.storage.NotebookStore
import androidx.ink.strokes.Stroke
import kotlinx.coroutines.CancellationException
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
    /** Is no other note beside it? Then it may open with all the processor's power; otherwise writing there comes first. */
    private val alone: () -> Boolean = { true },
) {
    lateinit var surface: InkSurfaceView
    /** Night mode of side notes that aren't in the library yet. */
    var nightMode = false

    private val dirtyRegions = mutableSetOf<String>()
    private var structureDirty = false
    private val layerSaves = LayerSaveRevisions()
    private val inFlight = LayerSaveInFlight()
    private var attached = false
    private var layerRetryCount = 0
    /** A layer-related save failed. True when a retry was scheduled while this editor is open. */
    var onLayerSaveFailed: (Boolean) -> Unit = {}
    private var loadingLayers = false
    private val readVisibility = LayerReadVisibilityRevision()
    private var pendingReadToken: Long? = null
    private var readDirty = false
    private var thumbnailDirty = false
    private var pending: Job? = null

    /**
     * Loads the notebook from disk (on the disk thread) into [surface]. With [onFirstPages], the
     * pages around [firstPage] (its id) are shown as soon as they're there, then it's called, and the
     * others follow, the nearest first. Until this returns, nothing may be edited: the surface is view-only.
     */
    suspend fun load(firstPage: String? = null, onFirstPages: (() -> Unit)? = null) {
        val pendingAtLoad = PendingLayerReads.token(notebookId)
        val (info, layers) = withContext(DiskDispatcher) { store.readInfo(notebookId) to store.readLayers(notebookId) }
        // Resolve layer membership before any content or input reaches the surface. Loading is not an edit.
        loadingLayers = true
        readVisibility.reset(layers.readVisibilityKey())
        try {
            surface.setLayerState(layers, NOTES_LAYER_ID)
        } finally {
            loadingLayers = false
        }
        when (val s = surface) {
            is PagedCanvasView -> {
                fun read(page: Page): PagedCanvasView.PageState {
                    val strokes = store.readStrokes(notebookId, page.id, opening = alone())
                    val elements = LinkMarks.measured(store.readPageElements(notebookId, page.id), strokes, page.style.width)
                    return PagedCanvasView.PageState(page, strokes.toMutableList(), elements.toMutableList())
                }
                if (onFirstPages == null) s.setPages(withContext(DiskDispatcher) { info.pages.map(::read) })
                else {
                    val start = info.pages.indexOfFirst { it.id == firstPage }.coerceAtLeast(0)
                    val left = info.pages.indices.toMutableSet()
                    /** Reads pages around [at] for a short while, at least [atLeast]. */
                    suspend fun some(at: Int, atLeast: Int) = withContext(DiskDispatcher) {
                        val until = System.nanoTime() + READ_NS
                        buildMap {
                            while (size < atLeast || System.nanoTime() < until) {
                                val next = PagedCanvasView.PageState.nextToRead(left - keys, at) ?: break
                                put(next, read(info.pages[next]))
                            }
                        }
                    }
                    val first = some(start, 1)
                    left -= first.keys
                    s.viewOnly = true
                    s.setPages(info.pages.mapIndexed { i, page -> first[i] ?: PagedCanvasView.PageState.unread(page) })
                    onFirstPages()
                    if (first.values.any { it.strokes.size >= MUCH_INK }) delay(DRAW_FIRST_MS)
                    while (left.isNotEmpty()) {
                        val more = some(if (s.width == 0) start else s.currentPageIndex(), 1)
                        left -= more.keys
                        for (state in more.values) s.fillPage(state.page.id, state.strokes, state.elements)
                    }
                }
            }
            is InfiniteCanvasView -> {
                val tiles = withContext(DiskDispatcher) { store.readTiles(notebookId, alone) }
                s.setContent(info.style, tiles)
            }
        }
        PendingLayerReads.recoveredRegistry(notebookId, readVisibility.key, pendingAtLoad)
    }

    /** Layer membership can also change in a region-only save (e.g. Undo of Move). */
    private fun protectReadOfEdits() {
        if (readVisibility.key.isNotEmpty() && !readDirty) {
            pendingReadToken = PendingLayerReads.begin(notebookId, readVisibility.key)
            readDirty = true
        }
    }

    fun regionModified(key: String) {
        protectReadOfEdits()
        dirtyRegions += key
        // A page notebook's thumbnail shows its first page only.
        if ((surface as? PagedCanvasView)?.isCover(key) != false) thumbnailDirty = true
        schedule()
    }

    fun structureChanged() {
        protectReadOfEdits()
        structureDirty = true
        thumbnailDirty = true
        schedule()
    }

    /** The registry is notebook-wide; a change without any changed ink still needs saving.
     * Return true only when the visible text projection changed, not for rename/lock/reorder. */
    fun layersChanged(): Boolean {
        if (loadingLayers) return false
        val key = surface.layerRegistry.readVisibilityKey()
        val visibilityChanged = readVisibility.update(key)
        if (visibilityChanged) {
            pendingReadToken = PendingLayerReads.begin(notebookId, key)
            readDirty = true
        }
        layerSaves.changed()
        layerRetryCount = 0
        thumbnailDirty = true
        schedule()
        return visibilityChanged
    }

    /** A kept tab can resume a failed save when it is opened again. Don't replay a closed
     * editor's snapshots behind a newly opened session for the same notebook. */
    fun attach() {
        attached = true
        layerRetryCount = 0
        if (layerSaves.capture() != null || dirtyRegions.isNotEmpty() || structureDirty || thumbnailDirty) schedule()
    }

    fun detach() {
        attached = false
        pending?.cancel()
        pending = null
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
        val layerRevision = layerSaves.capture()
        if (dirtyRegions.isEmpty() && !structureDirty && !thumbnailDirty && layerRevision == null) return
        // Keep including the registry while an earlier registry write is unconfirmed. This
        // lets a newer queued region save recover even if the previous definition write failed.
        val layers = surface.layerRegistry.takeIf { layerRevision != null }
        val readToken = pendingReadToken.takeIf { readDirty }
        val footprint = inFlight.current(
            LayerSaveFootprint(dirtyRegions.toSet(), structureDirty, thumbnailDirty),
            registryUnconfirmed = layerRevision != null || readToken != null,
        )
        val savedDirtyRegions = footprint.regions
        val savedStructureDirty = footprint.structure
        val savedThumbnailDirty = footprint.thumbnail

        val writes: List<() -> Unit>
        val thumbnail: ((Bitmap) -> Unit) -> Unit
        when (val s = surface) {
            is PagedCanvasView -> {
                val pages = if (savedStructureDirty) s.savedPages() else null
                val strokes = savedDirtyRegions.mapNotNull { id -> s.strokesOf(id)?.let { id to it } }
                val elements = savedDirtyRegions.mapNotNull { id -> s.elementsOf(id)?.let { id to it } }
                // The notebook's default style for new pages follows the first page.
                val defaultStyle = s.pageList().firstOrNull()?.style ?: io.github.parthkinkar.openink.model.PageStyle()
                writes = buildList {
                    // Page list first: it also deletes files of removed pages.
                    pages?.let { add { store.writeInfo(notebookId, NotebookStore.Info(NotebookKind.PAGES, defaultStyle, it)) } }
                    for ((pageId, list) in strokes) add { store.writeStrokes(notebookId, pageId, list) }
                    for ((pageId, list) in elements) add { store.writePageElements(notebookId, pageId, list) }
                }
                val job = if (savedThumbnailDirty) s.thumbnailJob() else null
                thumbnail = { save -> job?.invoke(offscreenRenderer, THUMB_WIDTH_PX)?.let(save) }
            }
            is InfiniteCanvasView -> {
                val style = s.style
                val tiles = savedDirtyRegions.map { Triple(it, s.strokesOf(it), s.elementsOf(it)) }
                writes = buildList {
                    if (savedStructureDirty) add { store.writeInfo(notebookId, NotebookStore.Info(NotebookKind.CANVAS, style, emptyList())) }
                    for ((key, list, objects) in tiles) add { store.writeTile(notebookId, key, list, objects) }
                }
                val job = if (savedThumbnailDirty) s.thumbnailJob() else null
                thumbnail = { save -> job?.invoke(offscreenRenderer, THUMB_WIDTH_PX, THUMB_HEIGHT_PX)?.let(save) }
            }
            else -> return
        }
        val saveId = inFlight.queued(footprint)
        dirtyRegions.clear()
        readDirty = false
        structureDirty = false
        thumbnailDirty = false

        scope.launch(DiskDispatcher) {
            try {
                saveLayersAroundRegions(
                    layers,
                    read = { store.readLayers(notebookId) },
                    write = { store.writeLayers(notebookId, it) },
                    saveRegions = { writes.forEach { it() } },
                )
                thumbnail { bitmap ->
                    try { store.writeThumbnail(notebookId, bitmap) } finally { bitmap.recycle() }
                }
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                val handled = withContext(Dispatchers.Main) {
                    inFlight.done(saveId)
                    // An earlier ordinary region job can fail while a registry change is
                    // now pending. Treat that as part of the same outstanding layer save.
                    if (layerRevision == null && layerSaves.capture() == null && readToken == null) return@withContext false
                    Log.e("OpeninkLayers", "Couldn't save layer changes", failure)
                    // Mark the *keys*, not the snapshots, dirty again; the next flush must
                    // capture current geometry and registry, never overwrite later edits.
                    dirtyRegions += savedDirtyRegions
                    // Retry includes the newest outstanding read fence, not a stale snapshot.
                    if (pendingReadToken != null) readDirty = true
                    structureDirty = structureDirty || savedStructureDirty
                    thumbnailDirty = thumbnailDirty || savedThumbnailDirty
                    // Revision remains unconfirmed. Retry once while this editor is open;
                    // an explicitly triggered newer save will also reconcile the registry.
                    val retry = attached && (pending != null || layerRetryCount == 0)
                    if (retry && pending == null) {
                        layerRetryCount++
                        schedule()
                    }
                    onLayerSaveFailed(retry)
                    true
                }
                if (!handled) throw failure
                return@launch
            }
            // After the files are written, so the library reloads the new thumbnail.
            withContext(Dispatchers.Main) {
                inFlight.done(saveId)
                layerSaves.persisted(layerRevision)
                if (readToken != null) {
                    PendingLayerReads.saved(notebookId, readToken)
                    if (pendingReadToken == readToken) pendingReadToken = null
                }
                if (layerSaves.capture() == null) layerRetryCount = 0
                notesOf?.let { library.addSideNotes(notebookId, it, nightMode) }
                library.markModified(notebookId)
            }
        }
    }

    private companion object {
        const val SAVE_DELAY_MS = 1200L
        /** A page with this much ink gets a moment to be drawn before the next ones are read. */
        const val MUCH_INK = 300
        const val DRAW_FIRST_MS = 200L
        /** How long pages are read before what's there is shown. */
        const val READ_NS = 40_000_000L
        const val THUMB_WIDTH_PX = 360
        const val THUMB_HEIGHT_PX = 509 // A4 proportions, like page thumbnails
        val offscreenRenderer by lazy { Brushes.createOffscreenRenderer() }
    }
}
