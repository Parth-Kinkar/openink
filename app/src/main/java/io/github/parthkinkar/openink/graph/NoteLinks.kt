package io.github.parthkinkar.openink.graph

import io.github.parthkinkar.openink.canvas.PendingLayerReads
import io.github.parthkinkar.openink.canvas.readVisibilityKey
import io.github.parthkinkar.openink.export.ExportLayers
import io.github.parthkinkar.openink.model.Element
import io.github.parthkinkar.openink.model.LinkMarkElement
import io.github.parthkinkar.openink.model.LayerPolicy
import io.github.parthkinkar.openink.model.NotebookKind
import io.github.parthkinkar.openink.storage.ElementCodec
import io.github.parthkinkar.openink.storage.NotebookStore
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException

/** A link badge on a page: where it is and the notebook (and page) it points at. */
data class NoteLink(val markId: String, val fromNotebookId: String, val fromRegion: String, val toNotebookId: String, val toPageId: String?)

/**
 * Finds the visible link badges in saved notebooks. The pages are the only record of links,
 * so moving, deleting, undo and Drive sync need nothing extra. Ordinary notebooks still use
 * the per-object-file cache. When layers are hidden, a badge can reference hidden content in
 * another region; check its members notebook-wide rather than reusing an unfiltered cache.
 */
class NoteLinks(private val store: NotebookStore) {
    private class Cached(val stamp: Long, val version: Long?, val links: List<NoteLink>)
    private val cache = ConcurrentHashMap<String, Cached>()

    /** Reads files: call off the main thread. */
    fun of(notebookId: String): List<NoteLink> {
        if (PendingLayerReads.pending(notebookId)) return emptyList()
        val version = PendingLayerReads.version(notebookId)
        val registry = store.readLayers(notebookId)
        val visibility = registry.readVisibilityKey()
        val result = if (visibility.isEmpty()) {
            store.objectFiles(notebookId).flatMap { file ->
                val stamp = file.lastModified() * 31 + file.length()
                cache[file.path]?.takeIf { it.stamp == stamp && it.version == version }?.links
                    ?: read(notebookId, file).also { cache[file.path] = Cached(stamp, version, it) }
            }
        } else try {
            // Region-level projection is the same as the editor/visual exporters, including
            // badges whose own layer is visible but whose saved members are not.
            val info = store.readInfo(notebookId)
            if (info.kind == NotebookKind.PAGES) {
                // A graph needs objects, not ordinary page handwriting. Scan ink
                // only once, lazily, if a visible notebook badge needs member checks.
                val policy = LayerPolicy(registry)
                val projection by lazy {
                    ExportLayers.of(registry) {
                        info.pages.asSequence().map {
                            NotebookStore.RegionContent(store.readStrokes(notebookId, it.id), store.readPageElements(notebookId, it.id))
                        }
                    }
                }
                info.pages.flatMap { page ->
                    val candidates = store.readPageElements(notebookId, page.id).filterIsInstance<LinkMarkElement>()
                        .filter { it.url == null && policy.visible(it.layerId) }
                    if (candidates.isEmpty()) emptyList() else links(notebookId, page.id, projection.elements(candidates))
                }
            } else {
                // No badges in an infinite canvas means no graph links: avoid
                // decoding all its ink merely because a layer has been hidden.
                if (store.objectFiles(notebookId).none { f -> runCatching { f.readText().contains(ElementCodec.LINK_MARK) }.getOrDefault(false) }) {
                    return emptyList()
                }
                val tiles = store.readTiles(notebookId)
                val projection = ExportLayers.of(registry) { tiles.values.asSequence() }
                tiles.flatMap { (key, content) -> links(notebookId, key, projection.elements(content.elements)) }
            }
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            // Unreadable/partly replaced ink could hide a member of any saved badge.
            // Returning no derived links is safer than leaking badges or crashing Graph.
            emptyList()
        }
        return if (!PendingLayerReads.pending(notebookId) && PendingLayerReads.version(notebookId) == version && store.readLayers(notebookId).readVisibilityKey() == visibility) result else emptyList()
    }

    private fun read(notebookId: String, file: File): List<NoteLink> {
        val text = runCatching { file.readText() }.getOrNull() ?: return emptyList()
        if (!text.contains(ElementCodec.LINK_MARK)) return emptyList()
        return links(notebookId, store.regionOf(file), runCatching { ElementCodec.decode(text) }.getOrDefault(emptyList()))
    }

    private fun links(notebookId: String, region: String, elements: List<Element>): List<NoteLink> =
        elements.filterIsInstance<LinkMarkElement>()
            .filter { it.url == null } // web links lead to no notebook
            .map { NoteLink(it.id, notebookId, region, it.targetNotebookId, it.targetPageId) }
}
