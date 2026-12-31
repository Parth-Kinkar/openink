package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.canvas.Stretch
import io.github.parthkinkar.openink.canvas.Flip
import io.github.parthkinkar.openink.canvas.ObjectErasing
import io.github.parthkinkar.openink.canvas.ShapeOutlines
import io.github.parthkinkar.openink.storage.ElementCodec
import io.github.parthkinkar.openink.model.*
import org.junit.Assert.*
import org.junit.Test

/** The #68 free-resize path must retain layer membership, identity and saved associations. */
class LayerArrangeBoundaryTest {
    private val members: List<Element> = listOf(
        ImageElement("image", 50f, 50f, 40f, 40f, 0f, "a.png"),
        ShapeElement("shape", 50f, 50f, 40f, 40f, 0f, ShapeKind.RECTANGLE, 0, 1f, null),
        ShapeElement("line", 50f, 50f, 40f, 12f, 20f, ShapeKind.LINE, 0, 1f, null),
        TapeElement("tape", 50f, 50f, 40f, 10f, 0f, 0xFFFFD43B.toInt(), TapePattern.SOLID),
        StickyElement("note", 50f, 50f, 40f, 40f, 0f, "hi", 12f, 0, 0),
        TableElement("table", 100f, 100f, 100f, 60f, 0f, listOf(0.5f, 0.5f), listOf(0.5f, 0.5f), List(4) { TableCell() }),
        PdfPageElement("pdf", 50f, 50f, 40f, 40f, 0f, "a.pdf", 0),
        TaskMarkElement("task", 50f, 50f, 20f, 20f, 0f, "task-id", 12f),
        LinkMarkElement("link", 50f, 50f, 20f, 20f, 0f, "nb", "page", 15f,
            targetY = 57f, targetX = -18f, targetZoom = 1.8f, members = listOf("shape", "line")),
    ).map { it.withLayer("revision") }

    @Test fun resizeRetainsEveryNonTextElementMembershipAndIdentity() {
        for (before in members) {
            val resized = Stretch.element(before, 4f, 1.5f, 140f, 210f)
            assertEquals(before::class, resized::class)
            assertEquals(before.id, resized.id)
            assertEquals("revision", resized.layerId)
            assertEquals(140f, resized.cx, 0.01f)
            assertEquals(210f, resized.cy, 0.01f)
            assertEquals(NOTES_LAYER_ID, Stretch.element(before.withLayer(NOTES_LAYER_ID), 1.5f, 4f, 5f, 6f).layerId)
        }
    }

    @Test fun resizedLinkRetainsTargetAndMemberIds() {
        val before = members.filterIsInstance<LinkMarkElement>().single()
        val resized = Stretch.element(before, 4f, 1f, 40f, 60f) as LinkMarkElement
        assertEquals(before.targetNotebookId, resized.targetNotebookId)
        assertEquals(before.targetPageId, resized.targetPageId)
        assertEquals(before.targetX, resized.targetX)
        assertEquals(before.targetY, resized.targetY)
        assertEquals(before.targetZoom, resized.targetZoom)
        assertEquals(before.members, resized.members)
        assertEquals(before.markSize * 2, resized.markSize, 0.01f)
    }
    @Test fun newShapeKindsKeepTheirLayerFillAndBorderThroughTransformsAndStorage() {
        val fill = 0x804488CC.toInt()
        val arrow = ShapeElement("double", 50f, 50f, 70f, 10f, 15f, ShapeKind.DOUBLE_ARROW,
            0xFF121212.toInt(), 2f, null, layerId = "revision")
        val semicircle = ShapeElement("half", 50f, 50f, 70f, 40f, 15f, ShapeKind.SEMICIRCLE,
            0x00121212, 2f, fill, layerId = "revision")
        for (shape in listOf(arrow, semicircle)) {
            val moved = Flip.element(shape, true, 100f, 80f) as ShapeElement
            val scaled = Stretch.element(moved, 2f, 1.5f, 120f, 90f) as ShapeElement
            assertEquals("revision", scaled.layerId)
            assertEquals(shape.shape, scaled.shape)
            assertEquals(shape.fillArgb, scaled.fillArgb)
            assertEquals(shape.strokeArgb, scaled.strokeArgb)
            assertEquals(scaled, ElementCodec.decode(ElementCodec.encode(listOf(scaled))).single())
        }
    }

    @Test fun fillOnlyShapeDoesNotCreatePhantomInkDuringPartialErase() {
        val shape = ShapeElement("filled", 50f, 50f, 80f, 60f, 0f, ShapeKind.RECTANGLE,
            0x00121212, 2f, 0x804488CC.toInt(), layerId = "revision")
        assertTrue(ShapeOutlines.borderless(shape))
        assertTrue(ObjectErasing.shapeAsInk(shape).isEmpty())
    }
}
