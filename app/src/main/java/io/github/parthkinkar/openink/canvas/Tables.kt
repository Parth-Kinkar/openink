package io.github.parthkinkar.openink.canvas

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.StaticLayout
import io.github.parthkinkar.openink.model.TableCell
import io.github.parthkinkar.openink.model.TableElement
import io.github.parthkinkar.openink.model.TableMerge
import io.github.parthkinkar.openink.model.TextElement
import io.github.parthkinkar.openink.model.newId
import kotlin.math.abs
import kotlin.math.roundToInt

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

    // ---- Joined cells ------------------------------------------------------------------------

    fun mergeAt(t: TableElement, r: Int, c: Int): TableMerge? = if (t.merges.isEmpty()) null else t.merges.firstOrNull { it.covers(r, c) }

    /** The cell that holds the text at [r], [c]: itself, or the top-left one of the cells it's joined with. */
    fun head(t: TableElement, r: Int, c: Int): Pair<Int, Int> = mergeAt(t, r, c)?.let { it.row to it.col } ?: (r to c)

    fun isCovered(t: TableElement, r: Int, c: Int) = head(t, r, c) != r to c

    /** The cells that show as one at [r], [c]. */
    fun span(t: TableElement, r: Int, c: Int): CellRange =
        mergeAt(t, r, c)?.let { CellRange(it.row, it.col, it.row + it.rows - 1, it.col + it.cols - 1) } ?: CellRange(r, c, r, c)

    /** [range] made larger until it cuts through no joined cells. */
    fun whole(t: TableElement, range: CellRange): CellRange {
        var (top, left, bottom, right) = CellRange(range.top, range.left, range.bottom, range.right)
        do {
            val hit = t.merges.filter { m ->
                m.row <= bottom && m.row + m.rows > top && m.col <= right && m.col + m.cols > left &&
                    (m.row < top || m.row + m.rows - 1 > bottom || m.col < left || m.col + m.cols - 1 > right)
            }
            for (m in hit) { top = minOf(top, m.row); left = minOf(left, m.col); bottom = maxOf(bottom, m.row + m.rows - 1); right = maxOf(right, m.col + m.cols - 1) }
        } while (hit.isNotEmpty())
        return CellRange(top, left, bottom, right)
    }

    /** Whether [range] is more than one visible cell. */
    fun canMerge(t: TableElement, range: CellRange): Boolean {
        val r = whole(t, range)
        return span(t, r.top, r.left) != r
    }

    fun canSplit(t: TableElement, range: CellRange): Boolean = whole(t, range).let { r -> t.merges.any { it.row in r.top..r.bottom && it.col in r.left..r.right } }

    /** Joins the cells of [range]. Their texts go into the first one, one below the other. */
    fun merge(t: TableElement, range: CellRange): TableElement = joined(t, range).let { if (it === t) t else fitRows(it) }

    internal fun joined(t: TableElement, range: CellRange): TableElement {
        if (!canMerge(t, range)) return t
        val r = whole(t, range)
        val text = (r.top..r.bottom).flatMap { row -> (r.left..r.right).map { t.cell(row, it).text } }.filter { it.isNotBlank() }.joinToString("\n")
        val first = updateCells(updateCells(t, r) { it.copy(text = "") }, CellRange(r.top, r.left, r.top, r.left)) { it.copy(text = text) }
        return first.copy(
            merges = t.merges.filterNot { it.row in r.top..r.bottom && it.col in r.left..r.right } + TableMerge(r.top, r.left, r.bottom - r.top + 1, r.right - r.left + 1),
        )
    }

    /** Takes joined cells in [range] apart again; the text stays in the first one, all keep its colours. */
    fun split(t: TableElement, range: CellRange): TableElement = parted(t, range).let { if (it === t) t else fitRows(it) }

    internal fun parted(t: TableElement, range: CellRange): TableElement {
        val r = whole(t, range)
        val apart = t.merges.filter { it.row in r.top..r.bottom && it.col in r.left..r.right }
        if (apart.isEmpty()) return t
        var next = t.copy(merges = t.merges - apart.toSet())
        for (m in apart) {
            val look = t.cell(m.row, m.col)
            next = updateCells(next, CellRange(m.row, m.col, m.row + m.rows - 1, m.col + m.cols - 1)) { look.copy(text = "") }
            next = updateCells(next, CellRange(m.row, m.col, m.row, m.col)) { look }
        }
        return next
    }

    /**
     * The cells and joins of [t] with only its rows [rows] and columns [cols], in that order. Joined
     * cells that are no longer side by side come apart; their text stays with the first one left.
     */
    fun rearranged(t: TableElement, rows: List<Int>, cols: List<Int>): Pair<List<TableCell>, List<TableMerge>> {
        val cells = rows.flatMap { r -> cols.map { c -> t.cell(r, c) } }.toMutableList()
        val merges = ArrayList<TableMerge>()
        for (m in t.merges) {
            val rs = rows.indices.filter { rows[it] in m.row until m.row + m.rows }
            val cs = cols.indices.filter { cols[it] in m.col until m.col + m.cols }
            if (rs.isEmpty() || cs.isEmpty()) continue
            val first = rs.first() * cols.size + cs.first()
            val was = rows.indexOf(m.row) * cols.size + cols.indexOf(m.col)
            if (rows.indexOf(m.row) >= 0 && cols.indexOf(m.col) >= 0 && was != first) cells[was] = cells[was].copy(text = "")
            cells[first] = t.cell(m.row, m.col)
            val together = rs.last() - rs.first() == rs.size - 1 && cs.last() - cs.first() == cs.size - 1
            if (together && rs.size * cs.size > 1) merges += TableMerge(rs.first(), cs.first(), rs.size, cs.size)
        }
        return cells to merges
    }

    fun isHeader(t: TableElement, r: Int, c: Int) =
        (t.headerRow && r == if (t.headerBottom) t.rows - 1 else 0) || (t.headerColumn && c == if (t.headerRight) t.cols - 1 else 0)

    /** Where rows and columns are added or taken away at the end: before a header there, which stays the last. */
    fun endRow(t: TableElement) = if (t.headerRow && t.headerBottom) t.rows - 1 else t.rows
    fun endColumn(t: TableElement) = if (t.headerColumn && t.headerRight) t.cols - 1 else t.cols

    /** Text of one cell laid out for its column. */
    fun layout(t: TableElement, r: Int, c: Int, colWidth: Float = span(t, r, c).let { s -> (s.left..s.right).sumOf { t.colWidths[it].toDouble() }.toFloat() * t.width }): StaticLayout {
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
            for (c in 0 until t.cols) if (t.cell(r, c).text.isNotEmpty() && mergeAt(t, r, c).let { it == null || it.rows == 1 && it.col == c }) need = maxOf(need, layout(t, r, c).height + 2 * CELL_PAD)
            if (need > heights[r] + 0.5f) { heights[r] = need; changed = true }
        }
        // Cells joined over several rows: what's missing goes to the last one.
        for (m in t.merges) if (m.rows > 1 && t.cell(m.row, m.col).text.isNotEmpty()) {
            val missing = layout(t, m.row, m.col).height + 2 * CELL_PAD - (m.row until m.row + m.rows).sumOf { heights[it].toDouble() }.toFloat()
            if (missing > 0.5f) { heights[m.row + m.rows - 1] += missing; changed = true }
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
        // Between joined cells the new row joins them.
        val merges = t.merges.map { if (it.row >= at) it.copy(row = it.row + 1) else if (it.row + it.rows > at) it.copy(rows = it.rows + 1) else it }
        return withRowHeights(t.copy(cells = cells, rowHeights = List(t.rows + 1) { 0f }, rowIds = withNew(t.rowKeys, at), merges = merges), heights.toFloatArray())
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
        val merges = t.merges.map { if (it.col >= at) it.copy(col = it.col + 1) else if (it.col + it.cols > at) it.copy(cols = it.cols + 1) else it }
        return withColWidths(t.copy(cells = cells, colWidths = List(t.cols + 1) { 0f }, colIds = withNew(t.colKeys, at), merges = merges), widths.toFloatArray())
    }

    /** [t] with [rows] rows and [cols] columns: added or removed at the end, the others keep their size. At least one of each. */
    fun grown(t: TableElement, rows: Int, cols: Int): TableElement {
        val r = rows.coerceAtLeast(1)
        val c = cols.coerceAtLeast(1)
        var next = t
        while (next.rows < r) next = insertRow(next, endRow(next))
        while (next.cols < c) next = insertColumn(next, endColumn(next))
        if (next.rows > r) endRow(next).let { end -> next = deleteRows(next, end - minOf(next.rows - r, end), end - 1) ?: next }
        if (next.cols > c) endColumn(next).let { end -> next = deleteColumns(next, end - minOf(next.cols - c, end), end - 1) ?: next }
        return next
    }

    /** How many rows or columns fit when the far edge is dragged to [at]; [edges] as they are now. New ones are like the last one. */
    fun countAt(edges: FloatArray, at: Float): Int {
        val count = edges.size - 1
        val size = maxOf(edges[count] - edges[count - 1], 1f)
        if (at > edges[count]) return (count + ((at - edges[count]) / size).roundToInt()).coerceAtMost(maxOf(count, MOST))
        return (1..count).minBy { abs(edges[it] - at) }
    }

    /** Dragging makes no table with more rows or columns than this. */
    private const val MOST = 60

    /** [keys] with a name nothing had before at [at]. */
    private fun withNew(keys: List<String>, at: Int) = keys.toMutableList().apply { add(at, newId().take(8)) }

    /** Column [c] made [width] points wide (at least [MIN_SIZE]); the table grows or shrinks to the right. */
    fun resizeColumn(t: TableElement, c: Int, width: Float) =
        withColWidths(t, FloatArray(t.cols) { if (it == c) maxOf(width, MIN_SIZE) else t.colWidths[it] * t.width })

    /** Row [r] made [height] points tall, but not too low for its text; the table grows or shrinks downwards. */
    fun resizeRow(t: TableElement, r: Int, height: Float) =
        fitRows(withRowHeights(t, FloatArray(t.rows) { if (it == r) maxOf(height, MIN_SIZE) else t.rowHeights[it] * t.height }))

    /** Removes rows [from]..[to]; null if none would be left. The table shrinks. */
    fun deleteRows(t: TableElement, from: Int, to: Int): TableElement? {
        val keep = (0 until t.rows).filter { it !in from..to }
        if (keep.isEmpty()) return null
        val heights = keep.map { t.rowHeights[it] * t.height }.toFloatArray()
        val (cells, merges) = rearranged(t, keep, (0 until t.cols).toList())
        return withRowHeights(t.copy(cells = cells, merges = merges, rowHeights = List(keep.size) { 0f }, rowIds = keep.map { t.rowKeys[it] }), heights)
    }

    fun deleteColumns(t: TableElement, from: Int, to: Int): TableElement? {
        val keep = (0 until t.cols).filter { it !in from..to }
        if (keep.isEmpty()) return null
        val widths = keep.map { t.colWidths[it] * t.width }.toFloatArray()
        val (cells, merges) = rearranged(t, (0 until t.rows).toList(), keep)
        return withColWidths(t.copy(cells = cells, merges = merges, colWidths = List(keep.size) { 0f }, colIds = keep.map { t.colKeys[it] }), widths)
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

    /** One border for the whole table: cells give up their own. */
    fun bordered(t: TableElement, argb: Int = t.borderArgb, width: Float? = null): TableElement = t.copy(
        borderArgb = argb, borderWidth = width ?: t.borderWidth,
        cells = t.cells.map { c -> if (c.borderArgb == null && c.borderWidth == null) c else c.copy(borderArgb = if (width == null) null else c.borderArgb, borderWidth = if (width == null) c.borderWidth else null) },
    )

    /** A piece of a line between cells, or of the frame, in table coordinates. */
    data class Edge(val x0: Float, val y0: Float, val x1: Float, val y1: Float, val argb: Int, val width: Float, val own: Boolean)

    /**
     * The lines of a table with joined cells or cells with borders of their own. Where two such cells
     * meet, the thicker line wins. Lines of cells' own come last, so they're drawn on top.
     */
    fun edges(t: TableElement): List<Edge> {
        val cs = colEdges(t)
        val rs = rowEdges(t)
        val out = ArrayList<Edge>()
        fun cell(r: Int, c: Int) = if (r !in 0 until t.rows || c !in 0 until t.cols) null else head(t, r, c).let { (hr, hc) -> t.cell(hr, hc) }
        /** The line between cells a and b, or null for none. */
        fun look(ar: Int, ac: Int, br: Int, bc: Int): Triple<Int, Float, Boolean>? {
            val a = cell(ar, ac)
            val b = cell(br, bc)
            if (a != null && b != null && head(t, ar, ac) == head(t, br, bc)) return null
            val usual = if (a == null || b == null) t.outerBorderWidth else t.borderWidth
            val own = listOfNotNull(b, a).filter { it.borderArgb != null || it.borderWidth != null }.maxByOrNull { it.borderWidth ?: usual }
            val width = own?.borderWidth ?: usual
            return if (width <= 0f) null else Triple(own?.borderArgb ?: t.borderArgb, width, own != null)
        }
        // Pieces that look alike are drawn as one line.
        fun run(count: Int, at: (Int) -> Triple<Int, Float, Boolean>?, add: (Int, Int, Triple<Int, Float, Boolean>) -> Unit) {
            var from = 0
            while (from < count) {
                val look = at(from)
                var to = from + 1
                while (to < count && at(to) == look) to++
                if (look != null) add(from, to, look)
                from = to
            }
        }
        for (i in 0..t.cols) run(t.rows, { r -> look(r, i - 1, r, i) }) { a, b, l -> out += Edge(cs[i], rs[a], cs[i], rs[b], l.first, l.second, l.third) }
        for (i in 0..t.rows) run(t.cols, { c -> look(i - 1, c, i, c) }) { a, b, l -> out += Edge(cs[a], rs[i], cs[b], rs[i], l.first, l.second, l.third) }
        return out.sortedBy { it.own }
    }

    // ---- Drawing ---------------------------------------------------------------------------

    // Made when first drawn: the geometry above also runs where there are no graphics (unit tests).
    private val fill by lazy { Paint(Paint.ANTI_ALIAS_FLAG) }
    private val line by lazy { Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.SQUARE } }

    /** Draws [t] into [box] (table coordinates, already moved and turned). */
    fun draw(canvas: Canvas, box: RectF, t: TableElement) {
        val cs = colEdges(t)
        val rs = rowEdges(t)
        t.fillArgb?.let { fill.color = it; canvas.drawRect(box, fill) }
        // Header tint: the border colour, faint.
        val headerTint = (t.borderArgb and 0x00FFFFFF) or (0x2E shl 24)
        for (r in 0 until t.rows) for (c in 0 until t.cols) {
            if (isCovered(t, r, c)) continue
            val s = span(t, r, c)
            val x1 = cs[s.right + 1]
            val y1 = rs[s.bottom + 1]
            val cell = t.cell(r, c)
            val color = cell.fillArgb ?: if (isHeader(t, r, c)) headerTint else null
            if (color != null) {
                fill.color = color
                canvas.drawRect(cs[c], rs[r], x1, y1, fill)
            }
            if (cell.text.isNotEmpty()) {
                val layout = layout(t, r, c, x1 - cs[c])
                canvas.save()
                canvas.clipRect(cs[c], rs[r], x1, y1)
                canvas.translate(cs[c] + CELL_PAD, rs[r] + CELL_PAD)
                layout.draw(canvas)
                canvas.restore()
            }
        }
        if (t.merges.isNotEmpty() || t.cells.any { it.borderArgb != null || it.borderWidth != null }) {
            for ((look, lines) in edges(t).groupBy { it.own to it.argb }) fadedLines(canvas, box, look.second, lines.maxOf { it.width }) {
                for (e in lines) {
                    line.strokeWidth = e.width
                    canvas.drawLine(e.x0, e.y0, e.x1, e.y1, line)
                }
            }
            return
        }
        fadedLines(canvas, box, t.borderArgb, maxOf(t.borderWidth, t.outerBorderWidth)) {
            if (t.borderWidth > 0f) {
                line.strokeWidth = t.borderWidth
                for (i in 1 until t.cols) canvas.drawLine(cs[i], rs[0], cs[i], rs[t.rows], line)
                for (i in 1 until t.rows) canvas.drawLine(cs[0], rs[i], cs[t.cols], rs[i], line)
            }
            if (t.outerBorderWidth > 0f) {
                line.strokeWidth = t.outerBorderWidth
                canvas.drawRect(box, line)
            }
        }
    }

    /** See-through lines would be darker where they cross: those [draw] draws with [line] are drawn solid and faded together. */
    private inline fun fadedLines(canvas: Canvas, box: RectF, argb: Int, widest: Float, draw: () -> Unit) {
        line.color = argb
        val clear = line.alpha
        val faded = if (clear < 255) canvas.saveLayerAlpha(box.left - widest, box.top - widest, box.right + widest, box.bottom + widest, clear) else null
        line.alpha = 255
        draw()
        faded?.let(canvas::restoreToCount)
    }
}

/** A table's text, one line per row, cells separated by " | " (search, AI summaries). */
fun tableText(t: TableElement): String = (0 until t.rows).joinToString("\n") { r ->
    (0 until t.cols).filter { !Tables.isCovered(t, r, it) }.joinToString(" | ") { c -> t.cell(r, c).text.replace('\n', ' ') }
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
