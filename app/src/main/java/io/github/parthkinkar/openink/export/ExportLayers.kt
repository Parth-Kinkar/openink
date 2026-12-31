package io.github.parthkinkar.openink.export

import io.github.parthkinkar.openink.canvas.HiddenLinkMembers
import io.github.parthkinkar.openink.canvas.InkMarks
import io.github.parthkinkar.openink.canvas.LayerDrawing
import io.github.parthkinkar.openink.canvas.PendingLayerReads
import io.github.parthkinkar.openink.model.Element
import io.github.parthkinkar.openink.model.LayerPolicy
import io.github.parthkinkar.openink.model.LayerRegistry
import io.github.parthkinkar.openink.model.LinkMarkElement
import io.github.parthkinkar.openink.storage.NotebookStore

/**
 * The same stable visible drawing projection as the editor. Compute it before *any* bounds,
 * emptiness, link measurement, or PDF link/appendix generation, not just before rendering.
 * Locked visible items still appear; a badge around hidden members must not disclose their shape.
 *
 * Read-only: the original strokes, object ids, metadata and files remain intact. One registry is
 * captured per visual export. Native editable backups deliberately do not use this projection.
 */
internal class ExportLayers private constructor(private val policy: LayerPolicy, private val hidden: HiddenLinkMembers?) {
    fun project(content: NotebookStore.RegionContent): NotebookStore.RegionContent {
        if (policy.notesOnly) return content
        return NotebookStore.RegionContent(LayerDrawing.strokes(policy, content.strokes), elements(content.elements))
    }

    fun elements(input: List<Element>): List<Element> {
        if (policy.notesOnly) return input
        val elements = if (hidden == null) input else input.filterNot {
            it is LinkMarkElement && hidden.hides(it.id, it.members)
        }
        return LayerDrawing.elements(policy, elements)
    }

    companion object {
        /** Only the small membership sets, never the pages' ink or pictures, survive this scan. */
        fun of(registry: LayerRegistry, regions: () -> Sequence<NotebookStore.RegionContent>): ExportLayers {
            val policy = LayerPolicy(registry)
            if (registry.layers.all { it.visible }) return ExportLayers(policy, null)
            val links = HashSet<String>()
            val objects = HashSet<String>()
            for (region in regions()) {
                for (stroke in region.strokes) if (!policy.visible(InkMarks.layerOf(stroke))) {
                    InkMarks.linkOf(stroke)?.let(links::add)
                }
                for (e in region.elements) if (!policy.visible(e.layerId)) objects += e.id
            }
            return ExportLayers(policy, HiddenLinkMembers(links, objects))
        }
    }
}

/** A pending visibility/membership save or same-id replacement invalidates disk exports even
 * when layers.json still has the old registry. Capture before reading any page data. */
internal class ExportLayersChangedException : IllegalStateException("Layers changed while exporting; please try again.")

internal class ExportLayerGeneration(private val notebookId: String) {
    private val version = PendingLayerReads.version(notebookId)

    init { validate() }

    /** An atomic, non-blocking publication check, never hold the layer's lock during I/O. */
    fun validate() {
        if (!PendingLayerReads.publishIfUnchanged(notebookId, version) {}) throw ExportLayersChangedException()
    }
}

/** A notebook-wide visibility snapshot. Page files are read on demand, avoiding an unbounded
 * in-memory snapshot of all ink in a long PDF. If visibility changes on disk during an export,
 * stop rather than using the wrong registry. The output can be retried with the new state.
 */
internal class PageExportLayers(
    private val store: NotebookStore,
    private val id: String,
    pageIds: List<String>,
    expectedLayers: LayerRegistry? = null,
    private val generation: ExportLayerGeneration = ExportLayerGeneration(id),
) {
    private val registry = store.readLayers(id).also {
        generation.validate()
        if (expectedLayers != null && expectedLayers != it) throw ExportLayersChangedException()
    }
    private val withoutBadges = ExportLayers.of(registry) { emptySequence() }
    private val withBadges by lazy { ExportLayers.of(registry) { pageIds.asSequence().map(::read) } }

    /** Scan hidden membership just once, and only if a badge needs it. */
    private fun projection(elements: List<Element>): ExportLayers =
        if (registry.layers.any { !it.visible } && elements.any { it is LinkMarkElement }) withBadges
        else withoutBadges

    private fun ensureRegistry() {
        generation.validate()
        if (store.readLayers(id) != registry) throw ExportLayersChangedException()
        generation.validate()
    }

    private fun read(pageId: String): NotebookStore.RegionContent {
        ensureRegistry()
        val content = NotebookStore.RegionContent(store.readStrokes(id, pageId), store.readPageElements(id, pageId))
        ensureRegistry()
        return content
    }

    fun content(pageId: String) = read(pageId).let { projection(it.elements).project(it) }

    fun isEmpty(pageId: String): Boolean {
        if (elements(pageId).isNotEmpty()) return false
        ensureRegistry()
        val result = withoutBadges.project(NotebookStore.RegionContent(store.readStrokes(id, pageId), emptyList())).strokes.isEmpty()
        ensureRegistry()
        return result
    }

    /** A link/appendix pass only needs objects; do not decode every .ink file again. */
    fun elements(pageId: String): List<Element> {
        ensureRegistry()
        val elements = store.readPageElements(id, pageId)
        ensureRegistry()
        return projection(elements).elements(elements)
    }

    /** Check the registry before publishing a completed artifact. */
    fun validate() = ensureRegistry()
}

/** Read the tiles once, then order globally rather than independently in each tile. */
internal class CanvasExportLayers(
    private val store: NotebookStore, private val id: String, expectedLayers: LayerRegistry? = null,
    private val generation: ExportLayerGeneration = ExportLayerGeneration(id),
) {
    private val registry = store.readLayers(id).also {
        generation.validate()
        if (expectedLayers != null && expectedLayers != it) throw ExportLayersChangedException()
    }
    val content: NotebookStore.RegionContent = run {
        val tiles = store.readTiles(id).values
        validate()
        val layers = ExportLayers.of(registry) { tiles.asSequence() }
        layers.project(NotebookStore.RegionContent(tiles.flatMap { it.strokes }, tiles.flatMap { it.elements }))
    }

    /** If the registry changed before publishing, retry with the newly visible content. */
    fun validate() {
        generation.validate()
        if (store.readLayers(id) != registry) throw ExportLayersChangedException()
        generation.validate()
    }
}
