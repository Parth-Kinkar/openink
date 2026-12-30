package io.github.parthkinkar.openink.canvas

import io.github.parthkinkar.openink.model.Element
import io.github.parthkinkar.openink.model.ImageElement
import io.github.parthkinkar.openink.model.LinkMarkElement
import io.github.parthkinkar.openink.model.ShapeElement
import io.github.parthkinkar.openink.model.ShapeKind
import io.github.parthkinkar.openink.model.TableElement
import io.github.parthkinkar.openink.model.TaskMarkElement
import kotlin.math.cos
import kotlin.math.sin

/**
 * Flipping a selection (lasso → Flip). Ink, shapes and pictures become their mirror image; typed
 * things (text boxes, sticky notes, ticks, link badges) only move to the mirrored place, so they stay
 * readable. A table's columns (or rows) change places, the header's too, and the ink in each cell is
 * mirrored there.
 */
internal object Flip {

    /** What the selection is flipped around: marks belong to the ink beside them and don't count. */
    fun isMark(e: Element?) = e is TaskMarkElement || e is LinkMarkElement

    /**
     * [e] flipped left to right ([horizontal]) or top to bottom, its centre now at [cx], [cy]
     * (already mirrored by the caller). A box turned by some angle is turned the other way after.
     */
    fun element(e: Element, horizontal: Boolean, cx: Float, cy: Float): Element {
        fun at(rotation: Float, x: Float = cx, y: Float = cy) = e.placed(x, y, e.width, e.height, tidyAngle(rotation))
        // Upside down = mirrored and turned half round, so one saved flag is enough for both directions.
        val turned = if (horizontal) -e.rotation else 180f - e.rotation
        return when (e) {
            is ImageElement -> (at(turned) as ImageElement).copy(mirrored = !e.mirrored)
            is ShapeElement -> when (e.shape) {
                // A line runs left to right in its box: pointing the other way is half a turn.
                ShapeKind.LINE, ShapeKind.ARROW -> at(if (horizontal) 180f - e.rotation else -e.rotation)
                ShapeKind.RECTANGLE, ShapeKind.ELLIPSE -> at(-e.rotation)
                else -> (at(turned) as ShapeElement).copy(mirrored = !e.mirrored)
            }
            // The circle stays on its side of the writing, so the box gives up the room on the other one.
            is TaskMarkElement -> aside(-e.rotation, if (horizontal) -e.markSize * TASK_ROOM else 0f, cx, cy, ::at)
            is LinkMarkElement -> aside(-e.rotation, if (horizontal && e.isAround) e.roomBeside else 0f, cx, cy, ::at)
            is TableElement -> table(at(-e.rotation) as TableElement, horizontal)
            else -> at(-e.rotation)
        }
    }

    /** [t] with its columns ([horizontal]) or rows the other way round. A header comes to the other side. */
    private fun table(t: TableElement, horizontal: Boolean): TableElement = if (horizontal) {
        val order = (t.cols - 1 downTo 0).toList()
        t.copy(
            colWidths = order.map { t.colWidths[it] }, colIds = order.map { t.colKeys[it] }, rowIds = t.rowKeys,
            headerRight = t.headerColumn && !t.headerRight,
        ).withCellsOf(t, (0 until t.rows).toList(), order)
    } else {
        val order = (t.rows - 1 downTo 0).toList()
        t.copy(
            rowHeights = order.map { t.rowHeights[it] }, rowIds = order.map { t.rowKeys[it] }, colIds = t.colKeys,
            headerBottom = t.headerRow && !t.headerBottom,
        ).withCellsOf(t, order, (0 until t.cols).toList())
    }

    private fun TableElement.withCellsOf(t: TableElement, rows: List<Int>, cols: List<Int>): TableElement {
        val (cells, merges) = Tables.rearranged(t, rows, cols)
        return copy(cells = cells, merges = merges)
    }

    /** Moved [by] points along the box's own horizontal axis. */
    private fun aside(rotation: Float, by: Float, cx: Float, cy: Float, at: (Float, Float, Float) -> Element): Element {
        val a = Math.toRadians(rotation.toDouble())
        return at(rotation, cx + (by * cos(a)).toFloat(), cy + (by * sin(a)).toFloat())
    }

    /** The same angle between -180 (not included) and 180; never "-0". */
    private fun tidyAngle(degrees: Float): Float {
        val a = degrees % 360f
        return when {
            a > 180f -> a - 360f
            a <= -180f -> a + 360f
            else -> a
        } + 0f
    }

    /** Room a to-do tick / a link badge takes beside the ink, in badge sizes (see where they're made). */
    const val TASK_ROOM = 1.6f
    const val LINK_ROOM = LinkMarkElement.USUAL_ROOM
}
