package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.export.ExportLayers
import io.github.parthkinkar.openink.export.PageExportLayers
import io.github.parthkinkar.openink.export.CanvasExportLayers
import io.github.parthkinkar.openink.export.ExportLayerGeneration
import io.github.parthkinkar.openink.export.ExportLayersChangedException
import io.github.parthkinkar.openink.canvas.PendingLayerReads
import io.github.parthkinkar.openink.model.*
import io.github.parthkinkar.openink.storage.NotebookStore
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ExportLayersTest {
    private val base = Files.createTempDirectory("export-layers").toFile()
    private val store = NotebookStore(base)
    private val notes = LayerDefinition(NOTES_LAYER_ID, "Notes")
    private val hidden = LayerDefinition("draft", "Draft", visible = false)
    private val locked = LayerDefinition("review", "Review", locked = true)
    private val registry = LayerRegistry(listOf(notes, hidden, locked))
    private val style = PageStyle()

    private fun shape(id: String, layer: String, x: Float = 50f): Element =
        ShapeElement(id, x, 50f, 20f, 20f, 0f, ShapeKind.RECTANGLE, 0, 1f, null).withLayer(layer)
    private fun badge(id: String, members: List<String>) =
        LinkMarkElement(id, 40f, 50f, 30f, 15f, 0f, "n", "p1", 12f, members = members)
    private fun region(vararg elements: Element) = NotebookStore.RegionContent(emptyList(), elements.toList())
    private fun pages(id: String = "n") {
        store.writeInfo(id, NotebookStore.Info(NotebookKind.PAGES, style, listOf(Page("p1", style), Page("p2", style))))
        store.writeLayers(id, registry)
    }

    @After fun clean() { base.deleteRecursively() }

    @Test fun ordinaryNotesDoesNotScanOrCopyContent() {
        val content = region(shape("ordinary", notes.id))
        val projection = ExportLayers.of(LayerRegistry()) { error("must not scan content for Notes-only") }
        assertSame(content, projection.project(content))
        assertSame(content.elements, projection.elements(content.elements))
    }

    @Test fun projectionOrdersVisibleBandsKeepsLockedAndDropsHiddenBeforeAnyConsumer() {
        val review = shape("review", locked.id)
        val ordinary = shape("notes", notes.id)
        val legacy = shape("legacy", "unknown")
        val draft = shape("secret", hidden.id, 1_000_000f)
        val all = region(review, draft, ordinary, legacy)
        val actual = ExportLayers.of(registry) { sequenceOf(all) }.project(all)
        assertEquals(listOf(ordinary, legacy, review), actual.elements)
        assertSame(review, actual.elements.last())
        assertEquals(listOf(review, draft, ordinary, legacy), all.elements)
    }

    @Test fun hiddenMemberBadgeAndHiddenStickyAreExcludedAcrossDifferentPages() {
        pages()
        val hiddenMember = shape("draft-shape", hidden.id)
        val bad = badge("draft-badge", listOf(hiddenMember.id))
        val good = badge("visible-badge", emptyList())
        val sticky = StickyElement("secret-note", 40f, 40f, 25f, 25f, 0f, "Secret passage", 12f, 0, 0,
            link = PassageLink("p1", listOf(LinkBox(1f, 2f, 3f, 4f)), "private quote"), layerId = hidden.id)
        store.writePageElements("n", "p1", listOf(bad, good))
        store.writePageElements("n", "p2", listOf(hiddenMember, sticky))
        val secondFile = File(store.notebookDir("n"), "pages/p2.objects.json")
        val unchanged = secondFile.readBytes()
        val projected = PageExportLayers(store, "n", listOf("p1", "p2"))
        // The annotation, its link rectangle, and source for the linked passage all disappear.
        assertEquals(listOf(good), projected.elements("p1"))
        assertEquals(listOf(good), projected.content("p1").elements)
        assertTrue(projected.elements("p2").isEmpty())
        assertTrue(projected.content("p2").elements.isEmpty())
        assertEquals(listOf(hiddenMember, sticky), store.readPageElements("n", "p2"))
        assertArrayEquals(unchanged, secondFile.readBytes())
    }

    @Test fun canvasProjectionIsGlobalAndHiddenOnlyFarAwayObjectsCannotReachBoundsOrLinks() {
        store.createNotebook("canvas", NotebookKind.CANVAS, style)
        store.writeLayers("canvas", registry)
        val distant = shape("far", hidden.id, -100_000f)
        val farBadge = badge("far-badge", listOf(distant.id)).copy(cx = -100_000f)
        store.writeTile("canvas", "-50_0", emptyList(), listOf(distant))
        store.writeTile("canvas", "-49_0", emptyList(), listOf(farBadge))
        assertTrue(CanvasExportLayers(store, "canvas").content.elements.isEmpty())
        val review = shape("locked", locked.id)
        val visible = shape("visible", notes.id)
        store.writeTile("canvas", "0_0", emptyList(), listOf(review, visible))
        assertEquals(listOf(visible, review), CanvasExportLayers(store, "canvas").content.elements)
        // The export can be retried or all layers shown without losing the saved originals.
        assertEquals(4, store.readTiles("canvas").values.sumOf { it.elements.size })
    }

    @Test fun canvasRegistryChangesInvalidateCapturedVisualCopy() {
        store.createNotebook("canvas", NotebookKind.CANVAS, style)
        store.writeLayers("canvas", registry)
        val snapshot = CanvasExportLayers(store, "canvas", expectedLayers = registry)
        store.writeLayers("canvas", LayerRegistry())
        assertThrows(IllegalStateException::class.java) { snapshot.validate() }
        assertThrows(IllegalStateException::class.java) { CanvasExportLayers(store, "canvas", expectedLayers = registry) }
    }

    @Test fun aHiddenNotesLayerReallyIsEmptyWhileLockedVisibleNotesStillExport() {
        val content = region(shape("ordinary", notes.id))
        assertTrue(ExportLayers.of(LayerRegistry(listOf(notes.copy(visible = false)))) { sequenceOf(content) }.project(content).elements.isEmpty())
        assertEquals(content.elements, ExportLayers.of(LayerRegistry(listOf(notes.copy(locked = true)))) { error("no scan needed") }.project(content).elements)
    }

    @Test fun pageVisibilityChangesRequireRetryRatherThanUsingStaleMembership() {
        pages()
        store.writePageElements("n", "p1", listOf(shape("draft", hidden.id)))
        val projected = PageExportLayers(store, "n", listOf("p1", "p2"))
        store.writeLayers("n", LayerRegistry(listOf(notes, hidden.copy(visible = true), locked)))
        assertThrows(IllegalStateException::class.java) { projected.content("p1") }
        assertThrows(IllegalStateException::class.java) { projected.validate() }
        assertEquals(1, PageExportLayers(store, "n", listOf("p1", "p2")).content("p1").elements.size)
        assertThrows(IllegalStateException::class.java) { PageExportLayers(store, "n", listOf("p1", "p2"), expectedLayers = registry) }
    }
    @Test fun pendingHideCannotExportTheOldVisibleRegistryAndRetryAfterDurableSaveWorks() {
        val id = "pending-page-export"
        pages(id)
        val before = LayerRegistry(listOf(notes, hidden.copy(visible = true), locked))
        store.writeLayers(id, before)
        store.writePageElements(id, "p1", listOf(shape("draft", hidden.id)))
        val token = PendingLayerReads.begin(id)
        try {
            assertThrows(ExportLayersChangedException::class.java) { PageExportLayers(store, id, listOf("p1", "p2")) }
            store.writeLayers(id, registry)
            assertThrows(ExportLayersChangedException::class.java) { PageExportLayers(store, id, listOf("p1", "p2")) }
            PendingLayerReads.saved(id, token)
            assertTrue(PageExportLayers(store, id, listOf("p1", "p2")).content("p1").elements.isEmpty())
        } finally { PendingLayerReads.saved(id, token) }
    }

    @Test fun sameRegistryReplacementInvalidatesPageProjectionAndAlreadyRenderedArtifact() {
        val id = "replaced-page-export"
        pages(id)
        val generation = ExportLayerGeneration(id)
        val projection = PageExportLayers(store, id, listOf("p1", "p2"), generation = generation)
        projection.elements("p1")
        val token = PendingLayerReads.begin(id)
        try {
            assertThrows(ExportLayersChangedException::class.java) { projection.content("p2") }
            assertThrows(ExportLayersChangedException::class.java) { generation.validate() }
            PendingLayerReads.saved(id, token)
            // Same durable registry doesn't make an old render safe after replacing page files.
            assertThrows(ExportLayersChangedException::class.java) { projection.validate() }
            assertThrows(ExportLayersChangedException::class.java) { generation.validate() }
            PageExportLayers(store, id, listOf("p1", "p2")).validate()
        } finally { PendingLayerReads.saved(id, token) }
    }

    @Test fun sameRegistryCanvasChangeInvalidatesBoundsAndPendingRetryIsGuarded() {
        val id = "changed-canvas-export"
        store.createNotebook(id, NotebookKind.CANVAS, style)
        store.writeLayers(id, registry)
        val projected = CanvasExportLayers(store, id)
        val token = PendingLayerReads.begin(id)
        try {
            assertThrows(ExportLayersChangedException::class.java) { CanvasExportLayers(store, id) }
            assertThrows(ExportLayersChangedException::class.java) { projected.validate() }
            PendingLayerReads.saved(id, token)
            assertThrows(ExportLayersChangedException::class.java) { projected.validate() }
            CanvasExportLayers(store, id).validate()
        } finally { PendingLayerReads.saved(id, token) }
    }
}
