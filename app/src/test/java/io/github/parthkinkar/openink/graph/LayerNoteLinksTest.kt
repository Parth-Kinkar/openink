package io.github.parthkinkar.openink.graph

import io.github.parthkinkar.openink.canvas.PendingLayerReads
import io.github.parthkinkar.openink.model.*
import io.github.parthkinkar.openink.storage.NotebookStore
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class LayerNoteLinksTest {
    private val base = Files.createTempDirectory("graph-layers").toFile()
    private val store = NotebookStore(base)
    private val notes = LayerDefinition(NOTES_LAYER_ID, "Notes")
    private val draft = LayerDefinition("draft", "Draft")
    private val locked = LayerDefinition("locked", "Locked", locked = true)
    private val style = PageStyle()
    private fun badge(id: String, layer: String = NOTES_LAYER_ID, members: List<String> = emptyList()) =
        LinkMarkElement(id, 40f, 50f, 30f, 15f, 0f, "target", "p1", 12f, members = members).withLayer(layer)

    @After fun clean() { base.deleteRecursively() }

    @Test fun registryOnlyHideInvalidatesCachedBadgeAndHidesVisibleBadgeAboutAnotherRegion() {
        val id = "paged"
        store.writeInfo(id, NotebookStore.Info(NotebookKind.PAGES, style, listOf(Page("p1", style), Page("p2", style))))
        store.writeLayers(id, LayerRegistry(listOf(notes, draft, locked)))
        val hiddenMember = TextElement("draft-text", 20f, 30f, 40f, 20f, 0f, "secret", 10f, 0).withLayer(draft.id)
        store.writePageElements(id, "p1", listOf(badge("draft", draft.id), badge("member-link", members = listOf(hiddenMember.id)), badge("locked", locked.id)))
        store.writePageElements(id, "p2", listOf(hiddenMember))
        val links = NoteLinks(store)
        assertEquals(setOf("draft", "member-link", "locked"), links.of(id).map { it.markId }.toSet())
        store.writeLayers(id, LayerRegistry(listOf(notes, draft.copy(visible = false), locked)))
        assertEquals(listOf("locked"), links.of(id).map { it.markId })
        assertEquals(setOf("draft", "member-link", "locked"), store.readPageElements(id, "p1").map { it.id }.toSet())
        store.writeLayers(id, LayerRegistry(listOf(notes, draft, locked)))
        assertEquals(setOf("draft", "member-link", "locked"), links.of(id).map { it.markId }.toSet())
    }

    @Test fun pendingSameIdImportCannotServeOldGraphCache() {
        val id = "canvas-links"
        store.createNotebook(id, NotebookKind.CANVAS, style)
        store.writeTile(id, "0_0", emptyList(), listOf(badge("before")))
        val links = NoteLinks(store)
        assertEquals(listOf("before"), links.of(id).map { it.markId })
        val token = PendingLayerReads.begin(id)
        try {
            assertTrue(links.of(id).isEmpty())
            store.writeTile(id, "0_0", emptyList(), listOf(badge("after")))
        } finally { PendingLayerReads.saved(id, token) }
        assertEquals(listOf("after"), links.of(id).map { it.markId })
    }

    @Test fun hiddenLayerWithoutBadgeDoesNotDecodeUnrelatedPagedInk() {
        val id = "paged-no-badge"
        store.writeInfo(id, NotebookStore.Info(NotebookKind.PAGES, style, listOf(Page("p1", style), Page("p2", style))))
        store.writeLayers(id, LayerRegistry(listOf(notes, draft.copy(visible = false))))
        // A deliberately invalid .ink would throw if NoteLinks unnecessarily decoded it.
        val ink = java.io.File(store.notebookDir(id), "pages/p2.ink")
        requireNotNull(ink.parentFile).mkdirs()
        ink.writeBytes(byteArrayOf(1, 2, 3))
        assertTrue(NoteLinks(store).of(id).isEmpty())
    }

    @Test fun hiddenLayerWithoutBadgeDoesNotDecodeCanvasInk() {
        val id = "canvas-no-badge"
        store.createNotebook(id, NotebookKind.CANVAS, style)
        store.writeLayers(id, LayerRegistry(listOf(notes, draft.copy(visible = false))))
        val ink = java.io.File(store.notebookDir(id), "tiles/0_0.ink")
        requireNotNull(ink.parentFile).mkdirs()
        ink.writeBytes(byteArrayOf(1, 2, 3))
        assertTrue(NoteLinks(store).of(id).isEmpty())
    }

    @Test fun unreadableMemberRegionFailsClosedInsteadOfCrashingGraph() {
        val id = "paged-unreadable-member"
        store.writeInfo(id, NotebookStore.Info(NotebookKind.PAGES, style, listOf(Page("p1", style), Page("p2", style))))
        store.writeLayers(id, LayerRegistry(listOf(notes, draft.copy(visible = false))))
        store.writePageElements(id, "p1", listOf(badge("possibly-hidden")))
        val ink = java.io.File(store.notebookDir(id), "pages/p2.ink")
        requireNotNull(ink.parentFile).mkdirs()
        ink.writeBytes(byteArrayOf(1, 2, 3))
        assertTrue(NoteLinks(store).of(id).isEmpty())
        assertEquals("possibly-hidden", store.readPageElements(id, "p1").single().id)
    }
}
