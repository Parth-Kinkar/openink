package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.audio.InkDateBlock
import io.github.parthkinkar.openink.audio.InkMark
import io.github.parthkinkar.openink.audio.InkMarkBlock
import io.github.parthkinkar.openink.canvas.CellAnchor
import io.github.parthkinkar.openink.canvas.CellInk
import io.github.parthkinkar.openink.canvas.InkCellBlock
import io.github.parthkinkar.openink.canvas.InkLayerBlock
import io.github.parthkinkar.openink.canvas.InkLinkBlock
import io.github.parthkinkar.openink.canvas.InkLockBlock
import io.github.parthkinkar.openink.canvas.Tables
import io.github.parthkinkar.openink.model.NOTES_LAYER_ID
import io.github.parthkinkar.openink.model.TableElement
import io.github.parthkinkar.openink.storage.ElementCodec
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

class CellInkTest {
    // Columns 100 wide, rows 40 tall; its top-left corner at 0,0.
    private val table = Tables.create("t", 3, 3, 300f, 120f).copy(cx = 150f, cy = 60f)
    private fun cell(t: TableElement, vararg p: Float) = CellInk.cellFor(t, FloatArray(p.size / 2) { p[it * 2] }, FloatArray(p.size / 2) { p[it * 2 + 1] })

    private fun assertMoves(old: TableElement, new: TableElement, a: CellAnchor, from: Pair<Float, Float>, to: Pair<Float, Float>) {
        val m = CellInk.move(old, new, a)
        assertEquals(to.first, m.x(from.first, from.second), 0.01f)
        assertEquals(to.second, m.y(from.first, from.second), 0.01f)
    }

    @Test fun inkBelongsToTheCellItIsWrittenIn() {
        assertEquals(1 to 1, cell(table, 110f, 50f, 130f, 60f, 150f, 70f))
        // A tail over the line, and a start just outside the table, are forgiven.
        assertEquals(1 to 1, cell(table, 110f, 50f, 130f, 60f, 150f, 70f, 150f, 84f))
        assertEquals(0 to 0, cell(table, -4f, 10f, 10f, 12f, 20f, 14f))
        // Across several cells: where it starts.
        assertEquals(0 to 0, cell(table, 50f, 20f, 150f, 20f, 250f, 20f))
        // Mostly beside the table, or not on it at all.
        assertNull(cell(table, 290f, 20f, 320f, 20f, 340f, 20f))
        assertNull(cell(table, 400f, 20f, 420f, 20f))
        assertNull(cell(table))
    }

    @Test fun turnedTablesHaveTheirCellsTurned() {
        val turned = table.copy(rotation = 90f)
        // The first row runs down the right side now.
        assertEquals(0 to 0, cell(turned, 200f, -80f))
        assertEquals(0 to 2, cell(turned, 200f, 200f))
    }

    @Test fun movingKeepsInkExactlyInPlaceOnTheTable() {
        val a = CellInk.anchor(table, 1, 2)
        var t = table
        var x = 220f
        var y = 55f
        repeat(200) { i ->
            val next = t.copy(cx = t.cx + 13.7f - i % 27, cy = t.cy - 7.3f + i % 15)
            val m = CellInk.move(t, next, a)
            assertEquals(1f, m.scale, 0f)
            x = m.x(x, y).also { y = m.y(x, y) }
            t = next
        }
        assertEquals(t.cx - table.cx, x - 220f, 0.02f)
        assertEquals(t.cy - table.cy, y - 55f, 0.02f)
        assertTrue(CellInk.move(t, t, a).isNone)
    }

    @Test fun shrinkingAndGrowingBringsInkBack() {
        val a = CellInk.anchor(table, 1, 1)
        val small = Tables.resizeColumn(table, 1, 50f)
        val m = CellInk.move(table, small, a)
        assertEquals(0.5f, m.scale, 1e-4f)
        assertEquals(100f + 10f, m.x(120f, 60f), 0.01f)
        assertEquals(40f + 10f, m.y(120f, 60f), 0.01f)
        val back = Tables.resizeColumn(small, 1, 100f)
        assertMoves(small, back, a, 110f to 50f, 120f to 60f)
        // Wider or taller alone isn't larger: letters keep their proportions and stay at the corner.
        assertMoves(table, Tables.resizeColumn(table, 1, 180f), a, 120f to 60f, 120f to 60f)
        assertMoves(table, Tables.resizeRow(table, 0, 90f), a, 120f to 60f, 120f to 110f)
        // Never too small to read.
        assertTrue(CellInk.move(table, Tables.resizeColumn(table, 1, 1f), a).scale >= 0.4f)
    }

    @Test fun laterInkInAShrunkCellGrowsWithTheRest() {
        val first = CellInk.anchor(table, 0, 0)
        val small = Tables.resizeColumn(table, 0, 50f)
        assertEquals(first, CellInk.anchor(small, 0, 0, others = first))
        assertNotEquals(first, CellInk.anchor(small, 0, 1, others = first))
    }

    @Test fun rowsAndColumnsKeepTheirNames() {
        val a = CellInk.anchor(table, 1, 1)
        val more = Tables.insertColumn(Tables.insertRow(table, 0), 1)
        assertEquals(2 to 2, CellInk.cellOf(more, a))
        assertEquals(more.rows, more.rowKeys.distinct().size)
        assertFalse(CellInk.gone(table, more, a))
        // Below the new row and right of the new column.
        assertMoves(table, more, a, 120f to 60f, 220f to 100f)

        val fewer = Tables.deleteRows(more, 0, 0)!!
        assertEquals(1 to 2, CellInk.cellOf(fewer, a))
        assertTrue(CellInk.gone(more, Tables.deleteRows(more, 2, 2)!!, a))
        assertTrue(CellInk.gone(more, Tables.deleteColumns(more, 1, 2)!!, a))
        assertFalse(CellInk.gone(more, Tables.deleteColumns(more, 0, 1)!!, a))
        // An anchor the table never knew is left alone, not deleted.
        assertFalse(CellInk.gone(more, fewer, a.copy(row = "?")))
    }

    @Test fun turningAndResizingTheWholeTable() {
        val a = CellInk.anchor(table, 0, 0)
        val turned = table.copy(rotation = 90f)
        // 10,10 from the corner, which is at the top right now.
        assertMoves(table, turned, a, 10f to 10f, 200f, -80f)
        val twice = table.placed(150f, 60f, 600f, 240f, 0f)
        val m = CellInk.follow(table, twice)
        assertEquals(2f, m.scale, 0f)
        assertEquals(-130f, m.x(10f, 10f), 0.01f)
        assertEquals(1f, CellInk.scale(a.scaled(2f), 200f, 80f), 0f)
    }

    private fun assertMoves(old: TableElement, new: TableElement, a: CellAnchor, from: Pair<Float, Float>, x: Float, y: Float) = assertMoves(old, new, a, from, x to y)

    @Test fun onlyLayoutChangesMoveInk() {
        assertTrue(CellInk.sameLayout(table, table.copy(fillArgb = 5, cells = table.cells.map { it.copy(text = "a") })))
        assertTrue(CellInk.sameLayout(table, table.copy(rowIds = table.rowKeys)))
        assertFalse(CellInk.sameLayout(table, table.copy(cx = 151f)))
        assertFalse(CellInk.sameLayout(table, Tables.insertRow(table, 1)))
    }

    @Test fun idsAreSavedOnlyOnceTheyMatter() {
        val plain = ElementCodec.encode(listOf(table))
        assertFalse("rowIds" in plain)
        assertEquals(table, ElementCodec.decode(plain).single())
        val changed = Tables.insertRow(table, 1)
        assertEquals(changed.rowKeys, (ElementCodec.decode(ElementCodec.encode(listOf(changed))).single() as TableElement).rowKeys)
        // Names that don't fit the table (another app version changed it) are ignored.
        val odd = ElementCodec.encode(listOf(changed)).replace(changed.rowIds[1], "r0")
        assertEquals(listOf("r0", "r1", "r2", "r3"), (ElementCodec.decode(odd).single() as TableElement).rowKeys)
    }

    private fun file(marks: List<InkMark?>, dates: List<Long>, cells: List<CellAnchor?>) = ByteArrayOutputStream().also {
        val out = DataOutputStream(it)
        InkMarkBlock.write(out, marks); InkDateBlock.write(out, dates); InkCellBlock.write(out, cells)
    }.toByteArray()

    @Test fun anchorsAreReadWhateverComesBefore() {
        val a = CellInk.anchor(table, 1, 1)
        val b = CellInk.anchor(table, 2, 0)
        val cells = listOf(a, null, b, a)
        for (marks in listOf(List(4) { null }, listOf(null, InkMark("r", 5), null, null))) for (dates in listOf(List(4) { 0L }, listOf(0L, 9L, 0L, 0L))) {
            val data = DataInputStream(ByteArrayInputStream(file(marks, dates, cells)))
            assertEquals(marks.count { it != null }, InkMarkBlock.read(data).size)
            assertEquals(dates.count { it != 0L }, InkDateBlock.read(data).size)
            assertEquals(mapOf(0 to a, 2 to b, 3 to a), InkCellBlock.read(data))
        }
        // Links, layers and locks come first, where versions that don't know tables look for them.
        val links = listOf(null, "l", "l", null)
        val layers = listOf(NOTES_LAYER_ID, NOTES_LAYER_ID, "highlights", NOTES_LAYER_ID)
        val locks = listOf(false, true, false, true)
        for (withLinks in listOf(true, false)) for (withLayers in listOf(true, false)) for (withLocks in listOf(true, false)) {
            val out = ByteArrayOutputStream(); val to = DataOutputStream(out)
            if (withLinks) InkLinkBlock.write(to, links)
            if (withLayers) InkLayerBlock.write(to, layers)
            if (withLocks) InkLockBlock.write(to, locks)
            InkCellBlock.write(to, cells)
            to.write(7)
            val data = DataInputStream(ByteArrayInputStream(out.toByteArray()))
            assertEquals(if (withLinks) mapOf(1 to "l", 2 to "l") else emptyMap<Int, String>(), InkLinkBlock.read(data))
            assertEquals(if (withLayers) mapOf(2 to "highlights") else emptyMap<Int, String>(), InkLayerBlock.read(data, 4))
            assertEquals(if (withLocks) setOf(1, 3) else emptySet<Int>(), InkLockBlock.read(data))
            assertEquals(mapOf(0 to a, 2 to b, 3 to a), InkCellBlock.read(data))
            assertEquals("the next part is still there", 7, data.read())
        }
        // Nothing to save, nothing written: files without tables stay as they were. A cut-off block is no error.
        assertEquals(0, file(List(2) { null }, List(2) { 0L }, List(2) { null }).size)
        val cut = file(List(4) { null }, List(4) { 0L }, cells).let { it.copyOf(it.size - 3) }
        assertTrue(InkCellBlock.read(DataInputStream(ByteArrayInputStream(cut))).isEmpty())
    }
}
