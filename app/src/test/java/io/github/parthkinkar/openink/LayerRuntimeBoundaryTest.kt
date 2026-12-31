package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.canvas.LinkRegions
import io.github.parthkinkar.openink.canvas.StickyInkHistory
import io.github.parthkinkar.openink.model.Element
import io.github.parthkinkar.openink.model.LinkBox
import io.github.parthkinkar.openink.model.LinkMarkElement
import io.github.parthkinkar.openink.model.StickyElement
import io.github.parthkinkar.openink.model.NOTES_LAYER_ID
import io.github.parthkinkar.openink.model.PassageLink
import org.junit.Assert.*
import org.junit.Test

/**
 * The layer-aware runtime reuses these existing history and link geometry paths.
 * The ordinary JVM cannot create native Ink strokes; these tests use objects only.
 */
class LayerRuntimeBoundaryTest {
    private val note = StickyElement(
        "note", 90f, 90f, 180f, 180f, 0f, "keep", 12f,
        0xff000000.toInt(), 0xffffe08a.toInt(), writeMode = true,
        link = PassageLink("p1", listOf(LinkBox(1f, 2f, 30f, 40f)), "source"),
    )
    private val badge = LinkMarkElement(
        "badge", 94f, 50f, 50f, 20f, 0f, "n1", "p1", 12f,
        targetY = 57f, targetX = -18f, targetZoom = 1.8f, members = listOf("shape", "text"),
        layerId = "revision",
    )

    @Test fun moveStickyUndoRedoPreservesLayerIdAndAuthoritativeInkSidecarWidth() {
        val history = StickyInkHistory()
        val neighbour = note.copy(id = "another")
        val before = note.copy(inkBaseWidth = 180f)
        val moved = before.withLayer("revision") as StickyElement
        val elements = mutableListOf<Element>(neighbour, moved)
        val positions = mapOf(note.id to 1)
        // The historical snapshot may predate discovery of the authoritative empty ink width.
        history.apply(elements, listOf(moved), listOf(note), positions)
        assertEquals(listOf(neighbour, before), elements)
        assertEquals(NOTES_LAYER_ID, elements[1].layerId)

        history.apply(elements, listOf(note), listOf(moved.copy(inkBaseWidth = 0f)), positions)
        assertEquals(listOf(neighbour, moved), elements)
        assertEquals("revision", elements[1].layerId)
        val restored = elements[1] as StickyElement
        assertEquals(180f, restored.inkBaseWidth)
        assertEquals(note.link, restored.link)
        assertEquals(note.text, restored.text)
    }

    @Test fun stickyHistoryDoesNotMatchOtherwiseEqualSnapshotsOnDifferentLayers() {
        val unknownWidth = note
        val authoritative = note.copy(inkBaseWidth = 180f)
        val onOtherLayer = authoritative.withLayer("revision")
        val history = StickyInkHistory()
        assertTrue(history.sameState(unknownWidth, authoritative))
        assertFalse(history.sameState(unknownWidth, onOtherLayer))
        val elements = mutableListOf(onOtherLayer)
        history.apply(elements, listOf(unknownWidth), emptyList(), emptyMap())
        assertEquals(listOf(onOtherLayer), elements)
    }

    @Test fun linkMemberGeometryFollowAndRemeasureNeverChangeLayerOrTarget() {
        val memberBox = LinkBox(80f, 40f, 100f, 60f)
        val moved = LinkRegions.follow(badge, listOf(memberBox), lost = true, limit = 106f)!!
        assertEquals("revision", moved.layerId)
        assertEquals(badge.id, moved.id)
        assertEquals(badge.targetNotebookId, moved.targetNotebookId)
        assertEquals(badge.targetPageId, moved.targetPageId)
        assertEquals(badge.targetX, moved.targetX)
        assertEquals(badge.targetY, moved.targetY)
        assertEquals(badge.targetZoom, moved.targetZoom)
        assertEquals(badge.members, moved.members)
        // #66 legacy edge-room correction still preserves the assigned layer.
        val legacy = badge.copy(cx = 81f, width = 50f, room = null)
        val remeasured = LinkRegions.measured(legacy, 106f, listOf("shape" to memberBox))
        assertEquals("revision", remeasured.layerId)
        assertEquals(6f, remeasured.room ?: -1f)
        assertEquals(legacy.copy(room = 6f), remeasured)
    }

    @Test fun reassignedOrCopiedLinksRetainOnlyIntendedMembership() {
        val revised = LinkRegions.without(badge, setOf("shape"))
        assertEquals(listOf("text"), revised.members)
        assertEquals("revision", revised.layerId)
        val copied = LinkRegions.copied(revised, "newbadge", mapOf("text" to "newtext"))
            .withLayer("practice") as LinkMarkElement
        assertEquals("newbadge", copied.id)
        assertEquals(listOf("newtext"), copied.members)
        assertEquals("practice", copied.layerId)
        assertEquals("revision", badge.layerId)
        assertEquals(listOf("shape", "text"), badge.members)
    }
}
