package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.canvas.CellInk
import io.github.parthkinkar.openink.canvas.Flip
import io.github.parthkinkar.openink.model.Element
import io.github.parthkinkar.openink.model.ImageElement
import io.github.parthkinkar.openink.model.LinkMarkElement
import io.github.parthkinkar.openink.model.ShapeElement
import io.github.parthkinkar.openink.model.ShapeKind
import io.github.parthkinkar.openink.model.StickyElement
import io.github.parthkinkar.openink.model.TableCell
import io.github.parthkinkar.openink.model.TableElement
import io.github.parthkinkar.openink.model.TaskMarkElement
import io.github.parthkinkar.openink.model.TextElement
import io.github.parthkinkar.openink.storage.ElementCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

/** Lasso → Flip: what each kind of object looks like afterwards. */
class FlipTest {
    private fun picture(rotation: Float = 0f) = ImageElement("i", 100f, 200f, 80f, 40f, rotation, "a.png", cropLeft = 0.1f, cropRight = 0.6f)
    private fun shape(kind: ShapeKind, rotation: Float) = ShapeElement("s", 100f, 200f, 80f, 40f, rotation, kind, 0, 2f, null)
    private fun text(rotation: Float = 0f) = TextElement("t", 100f, 200f, 80f, 40f, rotation, "Hello", 16f, 0)

    /** Flips around x = 150 or y = 150. */
    private fun flip(e: Element, horizontal: Boolean) =
        Flip.element(e, horizontal, if (horizontal) 300f - e.cx else e.cx, if (horizontal) e.cy else 300f - e.cy)

    /** Where a point of the box (from its centre) is on the page; a mirrored picture's content is mirrored in its box. */
    private fun place(e: Element, x: Float, y: Float): Pair<Float, Float> {
        val lx = if (e is ImageElement && e.mirrored) -x else x
        val a = Math.toRadians(e.rotation.toDouble())
        return (e.cx + lx * cos(a) - y * sin(a)).toFloat() to (e.cy + lx * sin(a) + y * cos(a)).toFloat()
    }

    private fun assertAt(x: Float, y: Float, p: Pair<Float, Float>) { assertEquals(x, p.first, 0.01f); assertEquals(y, p.second, 0.01f) }

    @Test fun everyPointOfAPictureLandsInItsMirroredPlace() {
        for (turn in listOf(0f, 30f, 90f, -135f, 180f)) for (horizontal in listOf(true, false)) for (start in listOf(picture(turn), picture(turn).copy(mirrored = true))) {
            val after = flip(start, horizontal)
            for ((x, y) in listOf(-40f to -20f, 40f to -20f, 40f to 20f, 7f to 3f)) {
                val (px, py) = place(start, x, y)
                assertAt(if (horizontal) 300f - px else px, if (horizontal) py else 300f - py, place(after, x, y))
            }
        }
    }

    @Test fun arrowsPointTheOtherWay() {
        for (kind in listOf(ShapeKind.ARROW, ShapeKind.DOUBLE_ARROW)) for (turn in listOf(0f, 25f, 90f, -160f)) for (horizontal in listOf(true, false)) {
            val start = shape(kind, turn)
            val (px, py) = place(start, 40f, 0f)
            assertAt(if (horizontal) 300f - px else px, if (horizontal) py else 300f - py, place(flip(start, horizontal), 40f, 0f))
        }
    }

    @Test fun textStaysReadableAndLeansTheOtherWay() {
        for (horizontal in listOf(true, false)) {
            assertEquals(0f, flip(text(), horizontal).rotation, 0f)
            assertEquals(-20f, flip(text(20f), horizontal).rotation, 0.01f)
        }
        val moved = flip(text(), true) as TextElement
        assertEquals(200f, moved.cx, 0f); assertEquals(200f, moved.cy, 0f)
        assertEquals(text().copy(cx = 200f), moved)
    }

    @Test fun flippingTwiceGivesTheSameThing() {
        val sticky = StickyElement("n", 100f, 200f, 180f, 180f, 10f, "Hi", 16f, 0, 0)
        for (e in listOf(picture(30f), picture(), shape(ShapeKind.LINE, 25f), shape(ShapeKind.DOUBLE_ARROW, 25f), shape(ShapeKind.RECTANGLE, 25f), shape(ShapeKind.SEMICIRCLE, 25f), text(20f), sticky, sticky.fold()))
            for (horizontal in listOf(true, false)) {
                val twice = flip(flip(e, horizontal), horizontal)
                assertEquals(e.rotation, twice.rotation, 0.01f)
                assertEquals(e, twice.placed(e.cx, e.cy, e.width, e.height, e.rotation))
            }
    }

    @Test fun bothDirectionsAreHalfATurn() {
        val both = flip(flip(picture(), true), false) as ImageElement
        assertFalse(both.mirrored)
        assertEquals(180f, both.rotation, 0f)
    }

    @Test fun marksStayBesideTheirInk() {
        // Ink from 100 to 200, a 10-point tick 16 points to its left, a badge 13.5 points to its right.
        val tick = TaskMarkElement("k", (84f + 200f) / 2, 50f, 116f, 20f, 0f, "task", 10f)
        val badge = LinkMarkElement("l", (100f + 213.5f) / 2, 50f, 113.5f, 20f, 0f, "note", null, 10f)
        // Flipped around the ink's middle, 150: both stay where they are.
        assertEquals(tick.cx, flip(tick, true).cx, 0.01f)
        assertEquals(badge.cx, flip(badge, true).cx, 0.01f)
        // A badge on its own has no ink beside it.
        val alone = LinkMarkElement("l", 100f, 50f, 10f, 10f, 0f, "note", null, 10f)
        assertEquals(200f, flip(alone, true).cx, 0.01f)
    }

    @Test fun aTablesColumnsOrRowsChangePlaces() {
        val cells = List(6) { TableCell(text = "$it") }
        val t = TableElement("t", 150f, 150f, 90f, 40f, 0f, listOf(0.2f, 0.3f, 0.5f), listOf(0.25f, 0.75f), cells, headerRow = false)
        fun text(e: TableElement) = e.cells.map { it.text }.joinToString("")
        val h = flip(t, true) as TableElement
        assertEquals("210543", text(h)); assertEquals(listOf(0.5f, 0.3f, 0.2f), h.colWidths); assertEquals(t.colKeys.reversed(), h.colKeys)
        assertEquals(t.rowHeights, h.rowHeights)
        val v = flip(t, false) as TableElement
        assertEquals("345012", text(v)); assertEquals(listOf(0.75f, 0.25f), v.rowHeights); assertEquals(t.rowKeys.reversed(), v.rowKeys)
        assertEquals("a header goes along", "210543", text(flip(t.copy(headerColumn = true), true) as TableElement))
        assertEquals("345012", text(flip(t.copy(headerRow = true), false) as TableElement))
        for (horizontal in listOf(true, false)) assertEquals("012345", text(flip(flip(t, horizontal), horizontal) as TableElement))
    }

    @Test fun inkInACellIsFlippedWithIt() {
        // Columns from 105, 123 and 150 to 195; rows from 130 and 140 to 170.
        val t = TableElement("t", 150f, 150f, 90f, 40f, 0f, listOf(0.2f, 0.3f, 0.5f), listOf(0.25f, 0.75f), List(6) { TableCell() }, headerRow = false)
        val (from, to) = CellInk.flipped(t, flip(t, true) as TableElement, CellInk.anchor(t, 1, 0))!!
        assertAt(114f, 155f, from)
        assertAt(186f, 155f, to)
        val (_, down) = CellInk.flipped(t, flip(t, false) as TableElement, CellInk.anchor(t, 1, 0))!!
        assertAt(114f, 145f, down)
    }

    @Test fun mirroredPicturesAreSaved() {
        val saved = ElementCodec.encode(listOf(picture().copy(mirrored = true)))
        assertTrue((ElementCodec.decode(saved).single() as ImageElement).mirrored)
        val plain = ElementCodec.encode(listOf(picture()))
        assertFalse(plain.contains("mirrored"))
        assertFalse((ElementCodec.decode(plain).single() as ImageElement).mirrored)
    }

    @Test fun theCropFrameIsMirroredToo() {
        val p = picture().copy(mirrored = true)
        assertEquals(0.4f, p.shownLeft, 0.001f); assertEquals(0.9f, p.shownRight, 0.001f)
        assertEquals(0.1f, picture().shownLeft, 0f); assertEquals(0.6f, picture().shownRight, 0f)
    }
}
