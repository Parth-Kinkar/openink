package io.github.parthkinkar.openink.canvas

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.StaticLayout
import io.github.parthkinkar.openink.model.TableCell
import io.github.parthkinkar.openink.model.TableElement
import io.github.parthkinkar.openink.model.TextElement

/** A block of cells, rows [r0]..[r1] × columns [c0]..[c1] (inclusive, any order). */
data class CellRange(val r0: Int, val c0: Int, val r1: Int, val c1: Int) {
    val top get() = minOf(r0, r1)
    val bottom get() = maxOf(r0, r1)
    val left get() = minOf(c0, c1)
    val right get() = maxOf(c0, c1)
    operator fun contains(rc: Pair<Int, Int>) = rc.first in top..bottom && rc.second in left..right
}

/**
 * Table geometry, edits and drawing. Geometry is in the table's own coordinates: origin at its
 * centre, unrotated, in points (like every element's box).
 */
object Tables {
    /** Margin between a cell's lines and its text. */
    const val CELL_PAD = 4f
    const val DEFAULT_COL_WIDTH = 90f
    const val DEFAULT_ROW_HEIGHT = 28f
    const val MIN_SIZE = 24f

    /** A new table with [rows] × [cols] empty cells, [width] × [height] points. */
    fun create(id: String, rows: Int, cols: Int, width: Float, height: Float, style: TableElement? = null): TableElement {
        val t = TableElement(
            id, 0f, 0f, width, height, 0f,
            colWidths = List(cols) { 1f / cols }, rowHeights = List(rows) { 1f / rows },
            cells = List(rows * cols) { TableCell() },
        )
        return if (style == null) t else t.copy(
            headerRow = style.headerRow, headerColumn = style.headerColumn, borderWidth = style.borderWidth,
            borderArgb = style.borderArgb, outerBorderWidth = style.outerBorderWidth, fillArgb = style.fillArgb,
            fontSize = style.fontSize, textArgb = style.textArgb,
        )
    }

    /** Column edges (cols + 1 values, left to right) in table coordinates. */
    fun colEdges(t: TableElement): FloatArray {
        val out = FloatArray(t.cols + 1)
        out[0] = -t.width / 2
        for (i in 0 until t.cols) out[i + 1] = out[i] + t.colWidths[i] * t.width
        return out
    }

    fun rowEdges(t: TableElement): FloatArray {
        val out = FloatArray(t.rows + 1)
        out[0] = -t.height / 2
        for (i in 0 until t.rows) out[i + 1] = out[i] + t.rowHeights[i] * t.height
        return out
    }

    /** The cell at a point in table coordinates, or null outside. */
    fun cellAt(t: TableElement, lx: Float, ly: Float): Pair<Int, Int>? {
        if (lx < -t.width / 2 || lx > t.width / 2 || ly < -t.height / 2 || ly > t.height / 2) return null
        val cs = colEdges(t)
        val rs = rowEdges(t)
        val c = (0 until t.cols).firstOrNull { lx <= cs[it + 1] } ?: (t.cols - 1)
        val r = (0 until t.rows).firstOrNull { ly <= rs[it + 1] } ?: (t.rows - 1)
        return r to c
    }

    /** The cell's (or a range's) rectangle in table coordinates. */
    fun rangeRect(t: TableElement, range: CellRange, out: RectF): RectF {
        val cs = colEdges(t)
        val rs = rowEdges(t)
        out.set(cs[range.left], rs[range.top], cs[range.right + 1], rs[range.bottom + 1])
        return out
    }

    fun isHeader(t: TableElement, r: Int, c: Int) = (t.headerRow && r == 0) || (t.headerColumn && c == 0)

    /** Text of one cell laid out for its column. */
    fun layout(t: TableElement, r: Int, c: Int, colWidth: Float = t.colWidths[c] * t.width): StaticLayout {
        val cell = t.cell(r, c)
        val box = TextElement(
            "", 0f, 0f, colWidth, 0f, 0f, cell.text, cell.fontSize ?: t.fontSize, cell.textArgb ?: t.textArgb,
            font = cell.font ?: t.font, bold = cell.bold || isHeader(t, r, c), italic = cell.italic,
            underline = cell.underline, strike = cell.strike, align = cell.align,
        )
        return TextMeasure.layout(box, colWidth - 2 * CELL_PAD + 2 * TextMeasure.PAD)
    }

    /**
     * Rows made at least tall enough for their text (never shorter): the table grows downwards,
     * keeping its top edge. Returns the table in the same coordinates.
     */
    fun fitRows(t: TableElement): TableElement {
        val heights = FloatArray(t.rows) { t.rowHeights[it] * t.height }
        var changed = false
        for (r in 0 until t.rows) {
            var need = 0f
            for (c in 0 until t.cols) if (t.cell(r, c).text.isNotEmpty()) need = maxOf(need, layout(t, r, c).height + 2 * CELL_PAD)
            if (need > heights[r] + 0.5f) { heights[r] = need; changed = true }
        }
        if (!changed) return t
        return withRowHeights(t, heights)
    }

    /** Sets absolute row heights, keeping the top edge (in rotated tables too). */
    private fun withRowHeights(t: TableElement, heights: FloatArray): TableElement {
        val h = heights.sum()
        val shift = (h - t.height) / 2
        val a = Math.toRadians(t.rotation.toDouble())
        return t.copy(
            height = h, rowHeights = heights.map { it / h },
            cx = t.cx - shift * kotlin.math.sin(a).toFloat(), cy = t.cy + shift * kotlin.math.cos(a).toFloat(),
        )
    }

    private fun withColWidths(t: TableElement, widths: FloatArray): TableElement {
        val w = widths.sum()
        val shift = (w - t.width) / 2
        val a = Math.toRadians(t.rotation.toDouble())
        return t.copy(
            width = w, colWidths = widths.map { it / w },
            cx = t.cx + shift * kotlin.math.cos(a).toFloat(), cy = t.cy + shift * kotlin.math.sin(a).toFloat(),
        )
    }

    fun distributeColumns(t: TableElement) = t.copy(colWidths = List(t.cols) { 1f / t.cols })
    fun distributeRows(t: TableElement) = fitRows(t.copy(rowHeights = List(t.rows) { 1f / t.rows }))

    /** Inserts an empty row before [at] (0..rows), as tall as its neighbour; the table grows. */
    fun insertRow(t: TableElement, at: Int): TableElement {
        val heights = FloatArray(t.rows) { t.rowHeights[it] * t.height }.toMutableList()
        val like = heights.getOrElse(if (at > 0) at - 1 else 0) { DEFAULT_ROW_HEIGHT }
        heights.add(at, like)
        val cells = t.cells.toMutableList()
        cells.addAll(at * t.cols, List(t.cols) { TableCell() })
        return withRowHeights(t.copy(cells = cells, rowHeights = List(t.rows + 1) { 0f }), heights.toFloatArray())
    }

    /** Inserts an empty column before [at] (0..cols), as wide as its neighbour; the table grows. */
    fun insertColumn(t: TableElement, at: Int): TableElement {
        val widths = FloatArray(t.cols) { t.colWidths[it] * t.width }.toMutableList()
        val like = widths.getOrElse(if (at > 0) at - 1 else 0) { DEFAULT_COL_WIDTH }
        widths.add(at, like)
        val cells = ArrayList<TableCell>()
        for (r in 0 until t.rows) for (c in 0..t.cols) {
            cells += when {
                c < at -> t.cell(r, c)
                c == at -> TableCell()
                else -> t.cell(r, c - 1)
            }
        }
        return withColWidths(t.copy(cells = cells, colWidths = List(t.cols + 1) { 0f }), widths.toFloatArray())
    }

    /** Removes rows [from]..[to]; null if none would be left. The table shrinks. */
    fun deleteRows(t: TableElement, from: Int, to: Int): TableElement? {
        val keep = (0 until t.rows).filter { it !in from..to }
        if (keep.isEmpty()) return null
        val heights = keep.map { t.rowHeights[it] * t.height }.toFloatArray()
        val cells = keep.flatMap { r -> (0 until t.cols).map { c -> t.cell(r, c) } }
        return withRowHeights(t.copy(cells = cells, rowHeights = List(keep.size) { 0f }), heights)
    }

    fun deleteColumns(t: TableElement, from: Int, to: Int): TableElement? {
        val keep = (0 until t.cols).filter { it !in from..to }
        if (keep.isEmpty()) return null
        val widths = keep.map { t.colWidths[it] * t.width }.toFloatArray()
        val cells = (0 until t.rows).flatMap { r -> keep.map { c -> t.cell(r, c) } }
        return withColWidths(t.copy(cells = cells, colWidths = List(keep.size) { 0f }), widths)
    }

    /** Changes every cell in [range]. */
    fun updateCells(t: TableElement, range: CellRange, change: (TableCell) -> TableCell): TableElement {
        val cells = t.cells.toMutableList()
        for (r in range.top..range.bottom) for (c in range.left..range.right) {
            val i = r * t.cols + c
            if (i in cells.indices) cells[i] = change(cells[i])
        }
        return t.copy(cells = cells)
    }

    // ---- Drawing ---------------------------------------------------------------------------

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.SQUARE }

    /** Draws [t] into [box] (table coordinates, already moved and turned). */
    fun draw(canvas: Canvas, box: RectF, t: TableElement) {
        val cs = colEdges(t)
        val rs = rowEdges(t)
        t.fillArgb?.let { fill.color = it; canvas.drawRect(box, fill) }
        // Header tint: the border colour, faint.
        val headerTint = (t.borderArgb and 0x00FFFFFF) or (0x2E shl 24)
        for (r in 0 until t.rows) for (c in 0 until t.cols) {
            val cell = t.cell(r, c)
            val color = cell.fillArgb ?: if (isHeader(t, r, c)) headerTint else null
            if (color != null) {
                fill.color = color
                canvas.drawRect(cs[c], rs[r], cs[c + 1], rs[r + 1], fill)
            }
            if (cell.text.isNotEmpty()) {
                val layout = layout(t, r, c, cs[c + 1] - cs[c])
                canvas.save()
                canvas.clipRect(cs[c], rs[r], cs[c + 1], rs[r + 1])
                canvas.translate(cs[c] + CELL_PAD, rs[r] + CELL_PAD)
                layout.draw(canvas)
                canvas.restore()
            }
        }
        line.color = t.borderArgb
        // See-through lines would be darker where they cross: they're drawn solid and faded together.
        val clear = line.alpha
        val faded = if (clear < 255) maxOf(t.borderWidth, t.outerBorderWidth).let { canvas.saveLayerAlpha(box.left - it, box.top - it, box.right + it, box.bottom + it, clear) } else null
        line.alpha = 255
        if (t.borderWidth > 0f) {
            line.strokeWidth = t.borderWidth
            for (i in 1 until t.cols) canvas.drawLine(cs[i], rs[0], cs[i], rs[t.rows], line)
            for (i in 1 until t.rows) canvas.drawLine(cs[0], rs[i], cs[t.cols], rs[i], line)
        }
        if (t.outerBorderWidth > 0f) {
            line.strokeWidth = t.outerBorderWidth
            canvas.drawRect(box, line)
        }
        faded?.let(canvas::restoreToCount)
    }
}

/** A table's text, one line per row, cells separated by " | " (search, AI summaries). */
fun tableText(t: TableElement): String = (0 until t.rows).joinToString("\n") { r ->
    (0 until t.cols).joinToString(" | ") { c -> t.cell(r, c).text.replace('\n', ' ') }
}.trim()

/** How a cell's text looks (its own values or the table's), for the text card. [fillArgb] = the cell's (or table's) background. */
data class CellLook(
    val fontSize: Float,
    val font: String,
    val bold: Boolean,
    val italic: Boolean,
    val underline: Boolean,
    val strike: Boolean,
    val align: String,
    val colorArgb: Int,
    val fillArgb: Int?,
)

object TableLooks {
    fun of(t: TableElement, r: Int, c: Int): CellLook {
        val cell = t.cell(r, c)
        return CellLook(
            cell.fontSize ?: t.fontSize, cell.font ?: t.font, cell.bold, cell.italic, cell.underline, cell.strike,
            cell.align, cell.textArgb ?: t.textArgb, cell.fillArgb,
        )
    }

    /** The look of a range's first cell, or of the whole table ([range] null: the table's fill). */
    fun of(t: TableElement, range: CellRange?): CellLook =
        if (range != null) of(t, range.top, range.left) else of(t, 0, 0).copy(fillArgb = t.fillArgb)

    /**
     * Applies [change] to every cell of [range] (null = the whole table: its own defaults and fill
     * too), then makes rows tall enough for the text.
     */
    fun apply(t: TableElement, range: CellRange?, change: (CellLook) -> CellLook): TableElement {
        val all = range ?: CellRange(0, 0, t.rows - 1, t.cols - 1)
        val cells = t.cells.toMutableList()
        for (r in all.top..all.bottom) for (c in all.left..all.right) {
            val i = r * t.cols + c
            if (i !in cells.indices) continue
            val look = change(of(t, r, c))
            cells[i] = cells[i].copy(
                fontSize = look.fontSize, font = look.font, bold = look.bold, italic = look.italic, underline = look.underline,
                strike = look.strike, align = look.align, textArgb = look.colorArgb,
                fillArgb = if (range == null) cells[i].fillArgb else look.fillArgb,
            )
        }
        var next = t.copy(cells = cells)
        if (range == null) {
            val base = change(of(t, null))
            next = next.copy(fontSize = base.fontSize, font = base.font, textArgb = base.colorArgb, fillArgb = base.fillArgb)
        }
        return Tables.fitRows(next)
    }
}
