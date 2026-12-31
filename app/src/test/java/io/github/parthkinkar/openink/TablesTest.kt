package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.canvas.CellInk
import io.github.parthkinkar.openink.canvas.CellRange
import io.github.parthkinkar.openink.canvas.Flip
import io.github.parthkinkar.openink.canvas.Tables
import io.github.parthkinkar.openink.canvas.tableText
import io.github.parthkinkar.openink.model.TableElement
import io.github.parthkinkar.openink.model.TableMerge
import io.github.parthkinkar.openink.storage.ElementCodec
import org.junit.Assert.*
import org.junit.Test

class TablesTest {
    /** Cells named by row and column: "00", "01"… Columns 100 wide, rows 40 tall. */
    private fun table(rows: Int = 4, cols: Int = 4): TableElement = Tables.create("t", rows, cols, cols * 100f, rows * 40f).let { t ->
        t.copy(cx = 200f, cy = 100f, headerRow = false, cells = t.cells.mapIndexed { i, c -> c.copy(text = "${i / cols}${i % cols}") })
    }
    private fun join(t: TableElement, r0: Int, c0: Int, r1: Int, c1: Int) = Tables.joined(t, CellRange(r0, c0, r1, c1))
    private fun one(r: Int, c: Int) = CellRange(r, c, r, c)

    @Test fun joiningGathersTheText() {
        val t = join(table(), 1, 1, 2, 2)
        assertEquals(listOf(TableMerge(1, 1, 2, 2)), t.merges)
        assertEquals("11\n12\n21\n22", t.cell(1, 1).text)
        assertEquals("", t.cell(2, 2).text)
        assertEquals(1 to 1, Tables.head(t, 2, 2)); assertEquals(0 to 0, Tables.head(t, 0, 0))
        assertTrue(Tables.isCovered(t, 1, 2)); assertFalse(Tables.isCovered(t, 1, 1))
        assertEquals("10 | 11 12 21 22 | 13", tableText(t).lines()[1]); assertEquals("20 | 23", tableText(t).lines()[2])
        assertFalse(Tables.canMerge(t, one(1, 1))); assertTrue(Tables.canSplit(t, one(2, 2))); assertFalse(Tables.canSplit(t, one(0, 0)))
        assertSame("one cell is nothing to join", t, Tables.joined(t, one(0, 0)))
    }

    @Test fun rangesNeverCutJoinedCells() {
        val t = join(join(table(), 0, 0, 0, 1), 1, 1, 2, 2)
        assertEquals(CellRange(1, 1, 2, 2), Tables.whole(t, one(2, 1)))
        // Growing over one block reaches the next.
        assertEquals(CellRange(0, 0, 2, 2), Tables.whole(t, CellRange(1, 1, 0, 1)))
        // Joining over a block swallows it.
        assertEquals(listOf(TableMerge(0, 0, 3, 3)), join(t, 0, 0, 1, 1).merges)
    }

    @Test fun splittingGivesTheCellsBack() {
        val fill = 0xFFABCDEF.toInt()
        val t = Tables.updateCells(join(table(), 1, 1, 2, 2), one(1, 1)) { it.copy(fillArgb = fill) }
        val apart = Tables.parted(t, one(2, 2))
        assertTrue(apart.merges.isEmpty())
        assertEquals("11\n12\n21\n22", apart.cell(1, 1).text)
        assertEquals("", apart.cell(2, 2).text); assertEquals(fill, apart.cell(2, 2).fillArgb)
    }

    @Test fun rowsAndColumnsComeAndGoAroundJoinedCells() {
        val t = join(table(), 1, 1, 2, 2)
        assertEquals("before", TableMerge(2, 1, 2, 2), Tables.insertRow(t, 1).merges.single())
        assertEquals("inside", TableMerge(1, 1, 3, 2), Tables.insertRow(t, 2).merges.single())
        assertEquals("after", TableMerge(1, 1, 2, 2), Tables.insertRow(t, 3).merges.single())
        assertEquals("inside", TableMerge(1, 1, 2, 3), Tables.insertColumn(t, 2).merges.single())
        val less = Tables.deleteRows(t, 1, 1)!!
        assertEquals(TableMerge(1, 1, 1, 2), less.merges.single())
        assertEquals("its text stays", "11\n12\n21\n22", less.cell(1, 1).text)
        val single = Tables.deleteColumns(less, 2, 2)!!
        assertTrue("one cell isn't a joined one", single.merges.isEmpty()); assertEquals("11\n12\n21\n22", single.cell(1, 1).text)
        assertTrue(Tables.deleteRows(t, 1, 2)!!.merges.isEmpty())
    }

    @Test fun flippingTakesJoinedCellsAlong() {
        val t = join(table(), 0, 0, 1, 1)
        val f = Flip.element(t, true, t.cx, t.cy) as TableElement
        assertEquals(TableMerge(0, 2, 2, 2), f.merges.single()); assertEquals("00\n01\n10\n11", f.cell(0, 2).text); assertEquals("03", f.cell(0, 0).text)
        assertEquals("", f.cell(0, 3).text)
        assertEquals("and back", t.merges, (Flip.element(f, true, t.cx, t.cy) as TableElement).merges)
    }

    @Test fun flippingTakesTheHeaderAlong() {
        val t = table().copy(headerRow = true, headerColumn = true)
        fun flip(e: TableElement, across: Boolean) = Flip.element(e, across, e.cx, e.cy) as TableElement
        val down = flip(t, false)
        assertEquals("every row changes places", listOf("30", "20", "10", "00"), (0..3).map { down.cell(it, 0).text })
        assertTrue(Tables.isHeader(down, 3, 2)); assertFalse(Tables.isHeader(down, 0, 2)); assertTrue(Tables.isHeader(down, 0, 0))
        assertEquals("and back", t.copy(rowIds = t.rowKeys, colIds = t.colKeys), flip(down, false))
        val across = flip(t, true)
        assertEquals("03", across.cell(0, 0).text); assertTrue(Tables.isHeader(across, 2, 3)); assertFalse(Tables.isHeader(across, 2, 0))
        assertEquals(down, ElementCodec.decode(ElementCodec.encode(listOf(down))).single())
        // Rows and columns come and go before a header at the end.
        val both = flip(down, true)
        val more = Tables.grown(both, 6, 5)
        assertEquals("03", both.cell(3, 0).text); assertEquals("03", more.cell(5, 0).text); assertEquals("00", more.cell(5, 4).text); assertEquals("", more.cell(4, 0).text)
        val less = Tables.grown(both, 2, 1)
        assertEquals(2, less.rows); assertEquals(1, less.cols); assertEquals("30", less.cell(0, 0).text); assertEquals("00", less.cell(1, 0).text)
        assertEquals("00", Tables.grown(both, 1, 1).cell(0, 0).text)
        // Without a header nothing is at the end.
        assertFalse(flip(table().copy(headerRow = false), false).headerBottom)
    }

    @Test fun draggingThePlus() {
        val t = table()
        val edges = Tables.colEdges(t)
        assertEquals(4, Tables.countAt(edges, 200f)); assertEquals(4, Tables.countAt(edges, 249f)); assertEquals(5, Tables.countAt(edges, 251f)); assertEquals(7, Tables.countAt(edges, 500f))
        assertEquals(3, Tables.countAt(edges, 140f)); assertEquals(1, Tables.countAt(edges, -5000f)); assertEquals(60, Tables.countAt(edges, 1e6f))
        val more = Tables.grown(t, 6, 5)
        assertEquals(6, more.rows); assertEquals(5, more.cols); assertEquals(30, more.cells.size)
        assertEquals(500f, more.width, 0.01f); assertEquals(240f, more.height, 0.01f)
        assertEquals("the corner stays", t.cx - t.width / 2, more.cx - more.width / 2, 0.01f); assertEquals(t.cy - t.height / 2, more.cy - more.height / 2, 0.01f)
        for (w in more.colWidths) assertEquals(100f, w * more.width, 0.01f)
        assertEquals("33", more.cell(3, 3).text); assertEquals("", more.cell(3, 4).text)
        val least = Tables.grown(t, 0, -3)
        assertEquals(1, least.rows); assertEquals(1, least.cols); assertEquals("00", least.cell(0, 0).text)
        assertEquals("nothing changed", t, Tables.grown(t, 4, 4))
    }

    @Test fun linesOfJoinedAndOwnBorders() {
        val t = table(2, 2).copy(borderWidth = 1f, outerBorderWidth = 2f)
        // Pieces in a row are one line: 2 across the inside, 4 for the frame.
        assertEquals(6, Tables.edges(t).size)
        val joined = Tables.edges(join(t, 0, 0, 0, 1))
        val upright = joined.filter { it.x0 == 0f && it.x1 == 0f }.single()
        assertEquals("only below the joined cells", 0f, upright.y0, 0.01f); assertEquals(40f, upright.y1, 0.01f)
        // A cell's own border is on all four sides, over its neighbours'.
        val red = 0xFFFF0000.toInt()
        val own = Tables.edges(Tables.updateCells(t, one(0, 0)) { it.copy(borderArgb = red, borderWidth = 3f) }).filter { it.own }
        assertEquals(4, own.size); assertTrue(own.all { it.argb == red && it.width == 3f })
        assertEquals("drawn last", own, Tables.edges(Tables.updateCells(t, one(0, 0)) { it.copy(borderArgb = red, borderWidth = 3f) }).takeLast(4))
        assertTrue(Tables.edges(Tables.updateCells(t, one(0, 0)) { it.copy(borderWidth = 0f) }).none { it.y0 == -40f && it.y1 == -40f && it.x0 < 0f })
        assertTrue(Tables.bordered(Tables.updateCells(t, one(0, 0)) { it.copy(borderArgb = red) }, argb = 5).cells.all { it.borderArgb == null })
    }

    @Test fun savedAndReadBack() {
        val t = Tables.updateCells(join(table(), 1, 1, 2, 2), one(0, 3)) { it.copy(borderArgb = 7, borderWidth = 2.5f) }
        assertEquals(t, ElementCodec.decode(ElementCodec.encode(listOf(t))).single())
        assertFalse("older tables stay as they were", "merges" in ElementCodec.encode(listOf(table())))
        val broken = ElementCodec.encode(listOf(t)).replace("\"merges\":[[1,1,2,2]]", "\"merges\":[[1,1,2,2],[2,2,2,2],[0,0,9,9],[-1,0,2,2],[3,3,1,1],5]")
        assertTrue("[0,0,9,9]" in broken)
        assertEquals(listOf(TableMerge(1, 1, 2, 2)), (ElementCodec.decode(broken).single() as TableElement).merges)
    }

    @Test fun inkAcrossJoinedCells() {
        val t = join(table(), 0, 0, 0, 2).copy(cx = 200f, cy = 80f)
        val xs = floatArrayOf(60f, 90f, 120f, 150f, 180f, 210f, 240f)
        val ys = FloatArray(7) { 20f }
        assertEquals(0 to 1, CellInk.cellFor(t, xs, ys))
        assertEquals("apart: where it starts", 0 to 0, CellInk.cellFor(t.copy(merges = emptyList()), floatArrayOf(60f, 80f, 90f, 120f, 150f, 210f, 240f), ys))
    }
}
