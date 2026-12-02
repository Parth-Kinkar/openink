package io.github.parthkinkar.openink.canvas

import androidx.ink.geometry.AffineTransform
import androidx.ink.geometry.ImmutableBox
import androidx.ink.geometry.ImmutableParallelogram
import androidx.ink.geometry.ImmutableSegment
import androidx.ink.geometry.ImmutableVec
import androidx.ink.geometry.Intersection.intersects
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.ink.strokes.StrokeInput
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Eraser maths. The eraser moves in short segments (from the previous touch point to the current
 * one) with a radius; all coordinates are page coordinates.
 */
object Eraser {

    /** Strokes whose actual ink shape touches the eraser path from (ax, ay) to (bx, by). */
    fun strokesTouched(strokes: List<Stroke>, ax: Float, ay: Float, bx: Float, by: Float, r: Float): List<Stroke> {
        val pathBox = ImmutableBox.fromTwoPoints(min(ax, bx) - r, min(ay, by) - r, max(ax, bx) + r, max(ay, by) + r)
        val isDot = ax == bx && ay == by
        val area = if (isDot) null else ImmutableParallelogram.fromSegmentAndPadding(
            ImmutableSegment(ImmutableVec(ax, ay), ImmutableVec(bx, by)), r,
        )
        return strokes.filter { stroke ->
            val bounds = stroke.shape.computeBoundingBox() ?: return@filter false
            if (!pathBox.overlaps(bounds)) return@filter false
            if (area == null) pathBox.intersects(stroke.shape, AffineTransform.IDENTITY)
            else area.intersects(stroke.shape, AffineTransform.IDENTITY)
        }
    }

    /**
     * Partial erase: cuts [stroke] where the eraser path passes over it.
     *
     * Returns null when the stroke isn't touched. Otherwise returns the pieces left over (an empty
     * list if nothing is left). Pieces are rebuilt from the original pen samples, so they keep
     * their pressure-based width.
     */
    fun cut(stroke: Stroke, ax: Float, ay: Float, bx: Float, by: Float, r: Float): List<Stroke>? {
        val bounds = stroke.shape.computeBoundingBox() ?: return null
        val pathBox = ImmutableBox.fromTwoPoints(min(ax, bx) - r, min(ay, by) - r, max(ax, bx) + r, max(ay, by) + r)
        if (!pathBox.overlaps(bounds)) return null

        val reach = r + stroke.brush.size / 2f
        val inputs = stroke.inputs
        val pieces = mutableListOf<List<StrokeInput>>()
        var current = mutableListOf<StrokeInput>()
        var prev: StrokeInput? = null
        var touched = false

        for (i in 0 until inputs.size) {
            val p = inputs[i]
            if (pointToSegment(p.x, p.y, ax, ay, bx, by) <= reach) {
                // Sample is under the eraser: drop it and end the current piece.
                touched = true
                if (current.isNotEmpty()) pieces += current
                current = mutableListOf()
                prev = null
                continue
            }
            if (prev != null && segmentToSegment(prev.x, prev.y, p.x, p.y, ax, ay, bx, by) <= reach) {
                // Eraser crosses the line between two samples: split between them.
                touched = true
                pieces += current
                current = mutableListOf()
            }
            current += p
            prev = p
        }
        if (current.isNotEmpty()) pieces += current
        if (!touched) return null

        return pieces.filter { it.size >= 2 }.mapNotNull { samples ->
            runCatching {
                val batch = MutableStrokeInputBatch()
                for (s in samples) batch.add(s)
                Stroke(stroke.brush, batch)
            }.getOrNull()
        }
    }

    private fun ImmutableBox.overlaps(other: androidx.ink.geometry.Box) =
        xMin <= other.xMax && xMax >= other.xMin && yMin <= other.yMax && yMax >= other.yMin

    private fun pointToSegment(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val dx = bx - ax
        val dy = by - ay
        val lenSq = dx * dx + dy * dy
        val t = if (lenSq == 0f) 0f else (((px - ax) * dx + (py - ay) * dy) / lenSq).coerceIn(0f, 1f)
        return hypot(px - (ax + t * dx), py - (ay + t * dy))
    }

    private fun segmentToSegment(
        p1x: Float, p1y: Float, p2x: Float, p2y: Float,
        q1x: Float, q1y: Float, q2x: Float, q2y: Float,
    ): Float {
        if (segmentsCross(p1x, p1y, p2x, p2y, q1x, q1y, q2x, q2y)) return 0f
        return minOf(
            pointToSegment(p1x, p1y, q1x, q1y, q2x, q2y),
            pointToSegment(p2x, p2y, q1x, q1y, q2x, q2y),
            pointToSegment(q1x, q1y, p1x, p1y, p2x, p2y),
            pointToSegment(q2x, q2y, p1x, p1y, p2x, p2y),
        )
    }

    private fun segmentsCross(
        p1x: Float, p1y: Float, p2x: Float, p2y: Float,
        q1x: Float, q1y: Float, q2x: Float, q2y: Float,
    ): Boolean {
        fun cross(ax: Float, ay: Float, bx: Float, by: Float, cx: Float, cy: Float) =
            (bx - ax) * (cy - ay) - (by - ay) * (cx - ax)
        val d1 = cross(q1x, q1y, q2x, q2y, p1x, p1y)
        val d2 = cross(q1x, q1y, q2x, q2y, p2x, p2y)
        val d3 = cross(p1x, p1y, p2x, p2y, q1x, q1y)
        val d4 = cross(p1x, p1y, p2x, p2y, q2x, q2y)
        return ((d1 > 0 && d2 < 0) || (d1 < 0 && d2 > 0)) && ((d3 > 0 && d4 < 0) || (d3 < 0 && d4 > 0))
    }
}
