package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.canvas.EraseOrder
import io.github.parthkinkar.openink.canvas.ObjectEraser
import io.github.parthkinkar.openink.canvas.StickyInkHistory
import io.github.parthkinkar.openink.model.*
import org.junit.Assert.*
import org.junit.Test

class TargetFilterTest {
    private val picture = ImageElement("p", 50f, 50f, 40f, 40f, 0f, "a.png")
    private val table = TableElement("t", 100f, 100f, 100f, 60f, 0f, listOf(0.5f, 0.5f), listOf(0.5f, 0.5f), List(4) { TableCell() })
    private val note = StickyElement("n", 50f, 50f, 40f, 40f, 0f, "hi", 12f, 0, 0, link = PassageLink("page", listOf(LinkBox(0f, 0f, 9f, 9f))))
    private val text = TextElement("x", 50f, 50f, 40f, 20f, 0f, "words", 12f, 0)
    private val shape = ShapeElement("s", 50f, 50f, 40f, 40f, 0f, ShapeKind.RECTANGLE, 0, 1f, null)
    private val tape = TapeElement("k", 50f, 50f, 40f, 10f, 0f, 0, TapePattern.SOLID)
    private val badge = LinkMarkElement("l", 50f, 50f, 20f, 20f, 0f, "nb", null, 15f)
    private val tick = TaskMarkElement("d", 50f, 50f, 20f, 20f, 0f, "task", 12f)
    private val sheet = PdfPageElement("f", 50f, 50f, 40f, 40f, 0f, "a.pdf", 0)

    @Test fun usualEraserLeavesTheRiskyKinds() {
        val f = TargetFilter.ERASER_DEFAULT
        for (e in listOf(text, shape, tape, badge)) assertTrue(e.id, f.erases(e))
        for (e in listOf(picture, table, note)) assertFalse(e.id, f.erases(e))
        assertTrue(f.allInk)
        assertTrue(TargetFilter.LASSO_DEFAULT.isAll)
    }

    @Test fun ticksAndPdfPagesAreNeverErased() {
        assertFalse(TargetFilter.ALL.erases(tick))
        assertFalse(TargetFilter.ALL.erases(sheet))
        assertTrue(TargetFilter.ALL.allows(tick))
        assertTrue(TargetFilter.ALL.allows(sheet))
    }

    @Test fun highlighterOnlyTouchesNothingElse() {
        val f = TargetFilter.ERASER_PRESETS.first { it.first == "Highlighter only" }.second
        assertTrue(f.allowsInk(highlighter = true))
        assertFalse(f.allowsInk(highlighter = false))
        assertFalse(f.allInk)
        for (e in listOf(text, shape, tape, badge, picture, table, note)) assertFalse(e.id, f.erases(e))
    }

    @Test fun eraserStartsAsItAlwaysWas() = assertEquals(TargetFilter.ERASER_DEFAULT, TargetFilter.ERASER_START)

    @Test fun inkOnlyTakesNoObjects() {
        val f = TargetFilter.INK_ONLY
        assertTrue(f.allInk)
        for (e in listOf(text, shape, tape, badge, picture, table, note)) assertFalse(e.id, f.erases(e))
    }

    /** A line or shape made by holding the pen still goes with the writing, not with the shapes. */
    @Test fun whatThePenDrewCountsAsHandwriting() {
        val line = ShapeElement("h", 50f, 50f, 40f, 12f, 30f, ShapeKind.LINE, 0, 1f, null, byPen = true)
        assertEquals(TargetType.HANDWRITING, TargetType.of(line))
        assertTrue(TargetFilter.INK_ONLY.erases(line))
        assertFalse(TargetFilter.HIGHLIGHTER_ONLY.erases(line))
        assertEquals("changing it keeps that", TargetType.HANDWRITING, TargetType.of(line.placed(60f, 50f, 90f, 12f, 0f)))
        assertEquals(TargetType.SHAPES, TargetType.of(shape))
    }

    @Test fun eraserModesSwitchOnAndOff() {
        val ink = TargetFilter.INK_ONLY
        val marker = TargetFilter.HIGHLIGHTER_ONLY
        assertEquals(TargetFilter.ERASER_DEFAULT, ink.eraserMode(ink))
        assertEquals(ink, TargetFilter.ERASER_DEFAULT.eraserMode(ink))
        assertEquals(marker, ink.eraserMode(marker))
        assertEquals(TargetFilter.ERASER_DEFAULT, marker.eraserMode(marker))
    }

    @Test fun savedEraserChoiceIsKept() {
        val usual = TargetFilter.ERASER_DEFAULT
        val own = usual.toggled(TargetType.TABLES)
        assertEquals(TargetFilter.ERASER_START, TargetFilter.savedEraser(null, inkOnlyKnown = false))
        assertEquals(TargetFilter.ERASER_START, TargetFilter.savedEraser(usual, inkOnlyKnown = false))
        assertEquals(own, TargetFilter.savedEraser(own, inkOnlyKnown = false))
        // Switched off on purpose: stays off after a restart.
        assertEquals(usual, TargetFilter.savedEraser(usual, inkOnlyKnown = true))
    }

    @Test fun lassoPresetsPickOneKind() {
        assertEquals(listOf(1, 1, 1, 1), TargetFilter.LASSO_PRESETS.map { it.second.mask.countOneBits() })
        assertTrue(TargetFilter.LASSO_PRESETS.last().second.allows(picture))
    }

    @Test fun savedFilterComesBack() {
        val f = TargetFilter.ERASER_DEFAULT.toggled(TargetType.TABLES).toggled(TargetType.TEXT)
        val saved = f.toMap()
        assertEquals(f, TargetFilter.read(TargetFilter.ERASER_DEFAULT) { saved[it] })
        // A kind the saved settings don't know keeps its safe default.
        assertEquals(f.with(TargetType.STICKY_NOTES, false), TargetFilter.read(TargetFilter.ERASER_DEFAULT) { if (it == "STICKY_NOTES") null else saved[it] })
    }

    @Test fun allAndResetDiffer() {
        assertTrue(TargetType.TABLES in TargetFilter.ALL)
        assertFalse(TargetType.TABLES in TargetFilter.ERASER_DEFAULT)
        assertTrue(TargetFilter(0).isEmpty)
    }

    @Test fun eraserHitsTablesPicturesAndNotesInside() {
        assertTrue(ObjectEraser.touches(table, 100f, 100f, 100f, 100f, 1f))
        assertFalse(ObjectEraser.touches(table, 100f, 140f, 110f, 140f, 1f))
        assertTrue(ObjectEraser.touches(picture, 0f, 50f, 100f, 50f, 1f))
        assertTrue(ObjectEraser.touches(note, 31f, 31f, 31f, 31f, 1f))
    }

    /** One swipe over several objects, undone in one step: all back, in their places. */
    @Test fun undoPutsErasedObjectsBackInOrder() {
        val before = listOf<Element>(shape, picture, text, table, tape, note)
        val now = before.toMutableList()
        val order = EraseOrder()
        val removed = ArrayList<Element>()
        // Erased in the order the eraser met them, not the order they lie in; the text only loses a word.
        for (e in listOf(note, picture, table)) { order.note("page", now); now.remove(e); removed += e }
        order.note("page", now)
        val shorter = text.copy(text = "wor")
        now[now.indexOf(text)] = shorter
        removed += text
        val after = now.toList()

        val gone = order.sorted("page", removed)
        val (left, leftAt) = EraseOrder.after(now, listOf(shorter))
        val history = StickyInkHistory()
        history.apply(now, left, gone, order.positions("page", gone))
        assertEquals(before, now)
        assertEquals(note.link, (now.last() as StickyElement).link)
        history.apply(now, gone, left, leftAt)
        assertEquals(after, now)
    }
}
