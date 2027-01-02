package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.canvas.AlignTo
import io.github.parthkinkar.openink.canvas.ShapeDrag
import io.github.parthkinkar.openink.canvas.ShapeHandles
import io.github.parthkinkar.openink.canvas.Stretch
import io.github.parthkinkar.openink.canvas.reordered
import io.github.parthkinkar.openink.model.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.hypot

/** What More does: lining up, order, resizing freely. */
class ArrangeTest {
    private val everything: List<Element> = listOf(
        ImageElement("p", 50f, 50f, 40f, 40f, 0f, "a.png"), TextElement("x", 50f, 50f, 40f, 20f, 0f, "words", 12f, 0),
        ShapeElement("s", 50f, 50f, 40f, 40f, 0f, ShapeKind.RECTANGLE, 0, 1f, null), TapeElement("k", 50f, 50f, 40f, 10f, 0f, 0xFFFFD43B.toInt(), TapePattern.SOLID),
        StickyElement("n", 50f, 50f, 40f, 40f, 0f, "hi", 12f, 0, 0), TableElement("t", 100f, 100f, 100f, 60f, 0f, listOf(0.5f, 0.5f), listOf(0.5f, 0.5f), List(4) { TableCell() }),
        PdfPageElement("f", 50f, 50f, 40f, 40f, 0f, "a.pdf", 0), TaskMarkElement("d", 50f, 50f, 20f, 20f, 0f, "task", 12f), LinkMarkElement("l", 50f, 50f, 20f, 20f, 0f, "nb", null, 15f),
        io.github.parthkinkar.openink.model.RecordingMarkElement("r", 50f, 50f, 80f, 18f, 0f, "rec", "Lecture", 65_000),
    )

    @Test fun liningUp() {
        val all = LinkBox(0f, 0f, 100f, 200f)
        val b = LinkBox(30f, 50f, 50f, 60f)
        assertEquals(-30f to 0f, AlignTo.LEFT.shift(b, all)); assertEquals(10f to 0f, AlignTo.CENTER.shift(b, all)); assertEquals(50f to 0f, AlignTo.RIGHT.shift(b, all))
        assertEquals(0f to -50f, AlignTo.TOP.shift(b, all)); assertEquals(0f to 45f, AlignTo.MIDDLE.shift(b, all)); assertEquals(0f to 140f, AlignTo.BOTTOM.shift(b, all))
    }

    @Test fun frontAndBack() {
        fun move(front: Boolean, vararg ids: Int) = reordered(listOf(0, 1, 2, 3, 4), front, { it == 0 }) { it in ids }
        assertEquals(listOf(0, 2, 4, 1, 3), move(true, 3, 1)); assertEquals("not behind the PDF page", listOf(0, 1, 3, 2, 4), move(false, 1, 3))
        assertEquals(listOf(0, 1, 2, 3, 4), move(true, 4))
    }

    @Test fun resizingFreely() {
        val r = ShapeElement("s", 0f, 0f, 40f, 30f, 0f, ShapeKind.RECTANGLE, 0, 2f, null, cornerRadius = 4f)
        val wide = Stretch.element(r, 4f, 1f, 10f, 20f) as ShapeElement
        assertEquals(160f, wide.width, 0.01f); assertEquals(30f, wide.height, 0.01f); assertEquals(4f, wide.strokeWidth, 0.01f); assertEquals(8f, wide.cornerRadius, 0.01f); assertEquals(10f, wide.cx, 0f)
        val turned = Stretch.element(r.copy(rotation = 90f), 4f, 1f, 0f, 0f)
        assertEquals("its height lies sideways", 40f, turned.width, 0.01f); assertEquals(120f, turned.height, 0.01f)
        // A line ends exactly where its ends went.
        val line = ShapeElement("l", 0f, 0f, hypot(60f, 80f), 12f, Math.toDegrees(Math.atan2(80.0, 60.0)).toFloat(), ShapeKind.LINE, 0, 2f, null)
        val end = ShapeHandles.end(Stretch.element(line, 2f, 0.5f, 0f, 0f) as ShapeElement, 1)
        assertEquals(60f, end.x, 0.01f); assertEquals(20f, end.y, 0.01f)
        val t = Stretch.element(everything.first { it is TableElement }, 2f, 3f, 5f, 6f) as TableElement
        assertEquals(200f, t.width, 0.01f); assertEquals(180f, t.height, 0.5f); assertEquals(5f, t.cx, 0.01f)
        val note = Stretch.element(everything.first { it is StickyElement }, 4f, 1f, 0f, 0f)
        assertEquals("notes stay as they are for their size", note.width, note.height, 0.01f); assertEquals(80f, note.width, 0.01f)
    }

    @Test fun aShapeKeepsItsProportions() {
        for (turn in listOf(0f, 30f)) {
            val e = ShapeElement("s", 200f, 200f, 100f, 60f, turn, ShapeKind.STAR, 0, 2f, null)
            for (h in ShapeHandles.box(e)) {
                val still = ShapeHandles.box(e).first { it.id == ShapeHandles.opposite(h.id) }
                val now = ShapeDrag(e, h, emptyList(), 8f, evenly = true).by((h.x - still.x) * 0.5f, (h.y - still.y) * 0.5f, 4f).shape
                assertEquals("$turn ${h.id}", 150f, now.width, 0.05f); assertEquals("$turn ${h.id}", 90f, now.height, 0.05f)
                val after = ShapeHandles.box(now).first { it.id == still.id }
                assertEquals("$turn ${h.id}", still.x, after.x, 0.05f); assertEquals("$turn ${h.id}", still.y, after.y, 0.05f)
            }
        }
    }
}
