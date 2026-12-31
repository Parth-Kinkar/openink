package io.github.parthkinkar.openink.graph

import android.content.Context
import io.github.parthkinkar.openink.ai.AiManager
import io.github.parthkinkar.openink.ai.CANVAS_REGION
import io.github.parthkinkar.openink.model.LinkMarkElement
import io.github.parthkinkar.openink.model.NotebookKind
import io.github.parthkinkar.openink.model.LayerPolicy
import io.github.parthkinkar.openink.canvas.PendingLayerReads
import io.github.parthkinkar.openink.model.newId
import io.github.parthkinkar.openink.storage.DiskDispatcher
import io.github.parthkinkar.openink.storage.LibraryRepository
import io.github.parthkinkar.openink.storage.NotebookStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext

/**
 * What connects the notes, read from the saved notebooks: link badges, page order and the key terms
 * notes share. Worked out on the tablet when the graph or the Related panel is shown.
 */
class GraphManager(
    context: Context,
    private val library: LibraryRepository,
    private val notebooks: NotebookStore,
    private val ai: AiManager,
    scope: CoroutineScope,
) {
    val store = GraphStore(File(context.filesDir, "graph.json"), scope)

    /** [terms]: every shared term, hidden ones too. [pages]: page ids in order (a canvas has none). */
    class Snapshot(val links: List<NoteLink>, val pages: Map<String, List<String>>, val terms: List<SharedTerm>) {
        /** 0-based page number of a page id, or null (a canvas, or a page that's gone). */
        fun page(notebookId: String, pageId: String?): Int? = pageId?.let { pages[notebookId]?.indexOf(it) }?.takeIf { it >= 0 }
    }

    private val _snapshot = MutableStateFlow<Snapshot?>(null)
    val snapshot: StateFlow<Snapshot?> = _snapshot.asStateFlow()

    private val links = NoteLinks(notebooks)
    private val refreshing = Mutex()
    private class CachedTerms(val stamp: Long, val pages: List<String>, val terms: NoteTerms)
    private val terms = ConcurrentHashMap<String, CachedTerms>()
    private class CachedPages(val stamp: Long, val pages: List<String>)
    private val pageLists = ConcurrentHashMap<String, CachedPages>()

    /** The page ids of a notebook, in order (empty for a canvas). Reads a file: off the main thread. */
    fun pageIds(notebookId: String): List<String> {
        val stamp = notebooks.infoStamp(notebookId)
        pageLists[notebookId]?.takeIf { it.stamp == stamp }?.let { return it.pages }
        val pages = runCatching { notebooks.readInfo(notebookId).pages.map { it.id } }.getOrDefault(emptyList())
        pageLists[notebookId] = CachedPages(stamp, pages)
        return pages
    }

    init {
        scope.launch {
            PendingLayerReads.versions.collect { _snapshot.value = null }
        }
    }

    /** Reads what changed since the last time. */
    suspend fun refresh() = refreshing.withLock {
        val all = library.state.value.let { s -> s.notebooks.filterNot { s.isLocked(it.id) } }
        val ids = all.map { it.id }.toSet()
        val generation = PendingLayerReads.versions.value
        val built = withContext(Dispatchers.IO) {
            terms.keys.retainAll(ids)
            val pages = all.associate { it.id to pageIds(it.id) }
            val found = all.flatMap { coroutineContext.ensureActive(); links.of(it.id) }
            val noteTerms = HashMap<String, NoteTerms>()
            for (n in all) {
                coroutineContext.ensureActive()
                val stamp = ai.textStamp(n.id)
                val order = pages.getValue(n.id)
                val known = terms[n.id]?.takeIf { it.stamp == stamp && it.pages == order }
                noteTerms[n.id] = known?.terms ?: readTerms(n.id, n.kind, order).also { terms[n.id] = CachedTerms(stamp, order, it) }
            }
            Snapshot(found, pages, KeyTerms.shared(noteTerms))
        }
        // The derived graph cannot be republished after a hide/import invalidated it.
        _snapshot.value = built.takeIf { PendingLayerReads.versions.value == generation }
    }

    private fun readTerms(id: String, kind: NotebookKind, order: List<String>): NoteTerms {
        val text = ai.textLines(id)
        return if (kind == NotebookKind.CANVAS) KeyTerms.read(listOf(text[CANVAS_REGION].orEmpty()), canvas = true)
        else KeyTerms.read(order.map { text[it].orEmpty() })
    }

    /** Puts a link badge at the top right of the first page (or the start) of a notebook that isn't open. */
    suspend fun addLinkTo(fromId: String, toId: String, toPageId: String?): Boolean {
        val ok = withContext(DiskDispatcher) {
            runCatching {
                check(!PendingLayerReads.pending(fromId))
                val policy = LayerPolicy(notebooks.readLayers(fromId))
                val layer = checkNotNull(policy.activeWritable)
                val info = notebooks.readInfo(fromId)
                val first = info.pages.firstOrNull()
                val size = 20f
                val right = first?.style?.width?.minus(14f) ?: 120f
                notebooks.editElements(fromId, first?.id, "0_0") { existing ->
                    // Below the badges already there.
                    val taken = existing.filterIsInstance<LinkMarkElement>().filter { policy.visible(it.layerId) }.map(LinkMarks::centre)
                    var top = 14f
                    while (taken.any { (x, y) -> kotlin.math.abs(x - (right - size / 2)) < size && kotlin.math.abs(y - (top + size / 2)) < size }) top += size * 1.3f
                    existing + LinkMarkElement(newId(), right - size / 2, top + size / 2, size, size, 0f, toId, toPageId, size).withLayer(layer)
                }
            }.isSuccess
        }
        if (ok) library.markModified(fromId)
        return ok
    }

    private object LinkMarks {
        fun centre(e: LinkMarkElement) = io.github.parthkinkar.openink.canvas.LinkMarks.circleCenter(e)
    }
}
