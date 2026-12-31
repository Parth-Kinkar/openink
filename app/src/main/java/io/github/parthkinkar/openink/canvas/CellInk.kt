package io.github.parthkinkar.openink.canvas

import io.github.parthkinkar.openink.model.TableElement
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Handwriting that belongs to a table cell. The stroke itself stays ordinary ink of its page (so the
 * eraser, lasso, search, exports and older app versions need to know nothing about it); this is kept
 * beside it ([InkMarks]) and saved in the `.ink` file ([InkCellBlock]). [row] and [column] are the
 * table's own row and column ids, so they stay right when others are added or removed.
 * [baseWidth] × [baseHeight] is the cell in which the ink has its written size.
 */
data class CellAnchor(val tableId: String, val row: String, val column: String, val baseWidth: Float, val baseHeight: Float) {
    fun scaled(by: Float) = copy(baseWidth = baseWidth * by, baseHeight = baseHeight * by)
}

/** Turned by [degrees] clockwise and resized by [scale] about 0,0, then moved. */
data class InkMove(val scale: Float, val degrees: Float, val dx: Float, val dy: Float) {
    private val a = Math.toRadians(degrees.toDouble())
    fun x(px: Float, py: Float) = (scale * (cos(a) * px - sin(a) * py) + dx).toFloat()
    fun y(px: Float, py: Float) = (scale * (sin(a) * px + cos(a) * py) + dy).toFloat()

    /** Changes nothing anyone could see. */
    val isNone get() = scale == 1f && degrees == 0f && abs(dx) < 1e-3f && abs(dy) < 1e-3f
}

/**
 * The rules of [CellAnchor] (pure, unit-tested). Points are in the table's region. A cell's ink keeps
 * its distance from the cell's top-left corner and its proportions: it is sized to the tighter of the
 * cell's two sides, like a note's handwriting ([StickyInkGeometry.scale]), so making a cell smaller
 * and larger again brings it back as it was.
 */
object CellInk {
    /** Ink may stick out of its cell this far (points) and still count as inside. */
    const val OVERSHOOT = 6f
    /** Below this it couldn't be read any more: it sticks out of the cell instead. */
    private const val SMALLEST = 0.4f
    private const val LARGEST = 4f

    fun scale(anchor: CellAnchor, width: Float, height: Float): Float =
        minOf(StickyInkGeometry.scale(width, anchor.baseWidth), StickyInkGeometry.scale(height, anchor.baseHeight)).coerceIn(SMALLEST, LARGEST)

    /** Row and column of the cell [anchor] names, or null if [t] doesn't have it. */
    fun cellOf(t: TableElement, anchor: CellAnchor): Pair<Int, Int>? {
        val r = t.rowKeys.indexOf(anchor.row)
        val c = t.colKeys.indexOf(anchor.column)
        return if (r < 0 || c < 0 || t.id != anchor.tableId) null else r to c
    }

    /** For new ink in a cell. [others] is an anchor of ink already there: all ink of a cell is resized together. */
    fun anchor(t: TableElement, row: Int, col: Int, others: CellAnchor? = null): CellAnchor {
        val r = t.rowKeys[row]
        val c = t.colKeys[col]
        return if (others != null && others.tableId == t.id && others.row == r && others.column == c) others
        else CellAnchor(t.id, r, c, t.colWidths[col] * t.width, t.rowHeights[row] * t.height)
    }

    /** A region's point in the table's own coordinates (its centre, unturned). */
    fun toTable(t: TableElement, x: Float, y: Float): Pair<Float, Float> {
        val a = Math.toRadians(t.rotation.toDouble())
        val dx = x - t.cx
        val dy = y - t.cy
        return (cos(a) * dx + sin(a) * dy).toFloat() to (-sin(a) * dx + cos(a) * dy).toFloat()
    }

    /**
     * The cell a stroke with these points was written in: the one most of it lies in, else the one it
     * starts in. Null when most of it lies outside the table, or it only passes through. Joined cells
     * count as one; the ink then belongs to the one of them that has most of it.
     */
    fun cellFor(t: TableElement, xs: FloatArray, ys: FloatArray): Pair<Int, Int>? {
        if (xs.isEmpty()) return null
        val counts = IntArray(t.rows * t.cols)
        var inside = 0
        var first: Pair<Int, Int>? = null
        for (i in xs.indices) {
            val (lx, ly) = toTable(t, xs[i], ys[i])
            if (abs(lx) > t.width / 2 + OVERSHOOT || abs(ly) > t.height / 2 + OVERSHOOT) continue
            val cell = Tables.cellAt(t, lx.coerceIn(-t.width / 2, t.width / 2), ly.coerceIn(-t.height / 2, t.height / 2)) ?: continue
            inside++
            counts[cell.first * t.cols + cell.second]++
            if (i == 0) first = cell
        }
        if (inside * 2 <= xs.size) return null
        val most = counts.indices.maxByOrNull { counts[it] } ?: return null
        if (counts[most] * 2 > xs.size) return most / t.cols to most % t.cols
        // Written across joined cells?
        for (m in t.merges) {
            val block = counts.indices.filter { m.covers(it / t.cols, it % t.cols) }
            if (block.sumOf { counts[it] } * 2 > xs.size) return block.maxBy { counts[it] }.let { it / t.cols to it % t.cols }
        }
        return first
    }

    /** Whether changing [old] into [new] took the anchor's row or column away. */
    fun gone(old: TableElement, new: TableElement, anchor: CellAnchor) = cellOf(old, anchor) != null && cellOf(new, anchor) == null

    /** No cell of [new] lies elsewhere than in [old]. */
    fun sameLayout(old: TableElement, new: TableElement) =
        old.cx == new.cx && old.cy == new.cy && old.width == new.width && old.height == new.height && old.rotation == new.rotation &&
            old.colWidths == new.colWidths && old.rowHeights == new.rowHeights && old.rowKeys == new.rowKeys && old.colKeys == new.colKeys

    /** Where a cell's ink goes when its table changes from [old] to [new] (moved, turned, resized, rows and columns added…). */
    fun move(old: TableElement, new: TableElement, anchor: CellAnchor): InkMove {
        val from = cellOf(old, anchor)
        val to = cellOf(new, anchor)
        if (from == null || to == null) return follow(old, new.copy(width = old.width, height = old.height))
        val s = scale(anchor, new.colWidths[to.second] * new.width, new.rowHeights[to.first] * new.height) /
            scale(anchor, old.colWidths[from.second] * old.width, old.rowHeights[from.first] * old.height)
        val (ax, ay) = corner(old, from)
        val (bx, by) = corner(new, to)
        return between(ax, ay, bx, by, if (abs(s - 1f) < 1e-4f) 1f else s, new.rotation - old.rotation)
    }

    /** Where ink on a table goes when the whole table is moved, turned or resized evenly: it stays exactly in place on it. */
    fun follow(old: TableElement, new: TableElement): InkMove {
        val s = if (old.width > 0f) new.width / old.width else 1f
        return between(old.cx, old.cy, new.cx, new.cy, s, new.rotation - old.rotation)
    }

    /**
     * For a table flipped from [old] to [new]: the middle of the anchor's cell before and after. Its
     * ink is mirrored about the first and moved to the second. Null if there's no such cell.
     */
    fun flipped(old: TableElement, new: TableElement, anchor: CellAnchor): Pair<Pair<Float, Float>, Pair<Float, Float>>? {
        val from = cellOf(old, anchor) ?: return null
        val to = cellOf(new, anchor) ?: return null
        return middle(old, from) to middle(new, to)
    }

    private fun middle(t: TableElement, cell: Pair<Int, Int>): Pair<Float, Float> {
        val (ax, ay) = corner(t, cell)
        val (bx, by) = corner(t, cell.first + 1 to cell.second + 1)
        return (ax + bx) / 2 to (ay + by) / 2
    }

    private fun corner(t: TableElement, cell: Pair<Int, Int>): Pair<Float, Float> {
        val x = Tables.colEdges(t)[cell.second]
        val y = Tables.rowEdges(t)[cell.first]
        val a = Math.toRadians(t.rotation.toDouble())
        return (t.cx + cos(a) * x - sin(a) * y).toFloat() to (t.cy + sin(a) * x + cos(a) * y).toFloat()
    }

    /** The move that brings a to b. */
    private fun between(ax: Float, ay: Float, bx: Float, by: Float, scale: Float, degrees: Float): InkMove {
        val still = InkMove(scale, degrees, 0f, 0f)
        return still.copy(dx = bx - still.x(ax, ay), dy = by - still.y(ax, ay))
    }
}

/**
 * The part of an `.ink` file after the links: which strokes belong to a table cell. Older app versions
 * don't read this far: they show the ink where it is, and drop this when they save the page.
 *
 * ```
 * int  magic "CELL"
 * int  number of anchors, then each: UTF table, UTF row, UTF column, float base width, float base height
 * int  number of strokes, then each: int stroke index, int anchor index
 * ```
 */
object InkCellBlock {
    private const val MAGIC = 0x43454C4C // "CELL"

    fun write(out: DataOutputStream, anchors: List<CellAnchor?>) {
        val distinct = anchors.filterNotNull().distinct()
        if (distinct.isEmpty()) return
        val index = distinct.withIndex().associate { (i, a) -> a to i }
        out.writeInt(MAGIC)
        out.writeInt(distinct.size)
        for (a in distinct) {
            out.writeUTF(a.tableId); out.writeUTF(a.row); out.writeUTF(a.column)
            out.writeFloat(a.baseWidth); out.writeFloat(a.baseHeight)
        }
        out.writeInt(anchors.count { it != null })
        anchors.forEachIndexed { i, a -> if (a != null) { out.writeInt(i); out.writeInt(index.getValue(a)) } }
    }

    /** The links ([InkLinkBlock]) and the anchors. Test versions wrote the anchors first, so they're read in either order. */
    fun readWithLinks(data: DataInputStream): Pair<Map<Int, String>, Map<Int, CellAnchor>> {
        val first = read(data)
        val links = InkLinkBlock.read(data)
        return links to first.ifEmpty { read(data) }
    }

    /** The anchors by stroke index; empty for files without them ([data] must support mark/reset). Damage here never costs the ink. */
    fun read(data: DataInputStream): Map<Int, CellAnchor> = try {
        data.mark(4)
        if (data.readInt() != MAGIC) { data.reset(); emptyMap() } else {
            val anchors = ArrayList<CellAnchor?>()
            repeat(data.readInt()) {
                val a = CellAnchor(data.readUTF(), data.readUTF(), data.readUTF(), data.readFloat(), data.readFloat())
                anchors += a.takeIf { it.baseWidth.isFinite() && it.baseHeight.isFinite() && it.baseWidth > 0f && it.baseHeight > 0f }
            }
            val out = HashMap<Int, CellAnchor>()
            repeat(data.readInt()) {
                val stroke = data.readInt()
                anchors.getOrNull(data.readInt())?.let { out[stroke] = it }
            }
            out
        }
    } catch (_: IOException) {
        emptyMap()
    }
}
