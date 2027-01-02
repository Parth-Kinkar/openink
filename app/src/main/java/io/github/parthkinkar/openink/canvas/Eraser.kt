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
                InkMarks.carry(stroke, Stroke(stroke.brush, batch))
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

    /** Shortest distance between two segments; 0 if they cross. */
    internal fun segmentToSegment(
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

/**
 * Whether an eraser swipe touches an object (region coordinates). Text boxes are hit anywhere
 * inside, and so are pictures, tables and sticky notes (only asked about when the eraser's filter
 * has them on); link badges on their circle; placed recordings anywhere on them; shapes only on their outline (like erasing a drawn
 * line). PDF pages and to-do ticks are never erased (delete them with the lasso).
 */
object ObjectEraser {

    fun touches(e: io.github.parthkinkar.openink.model.Element, ax: Float, ay: Float, bx: Float, by: Float, r: Float): Boolean {
        // The swipe in the object's own frame: centred on it, rotation undone.
        val a = Math.toRadians(-e.rotation.toDouble())
        val c = kotlin.math.cos(a).toFloat()
        val s = kotlin.math.sin(a).toFloat()
        fun lx(x: Float, y: Float) = (x - e.cx) * c - (y - e.cy) * s
        fun ly(x: Float, y: Float) = (x - e.cx) * s + (y - e.cy) * c
        val p = floatArrayOf(lx(ax, ay), ly(ax, ay), lx(bx, by), ly(bx, by))
        val hw = e.width / 2
        val hh = e.height / 2
        return when (e) {
            is io.github.parthkinkar.openink.model.TapeElement ->
                segmentNearBox(p, hw, hh) || segDist(p, -hw, -hh, hw, -hh) <= r ||
                    segDist(p, hw, -hh, hw, hh) <= r || segDist(p, hw, hh, -hw, hh) <= r ||
                    segDist(p, -hw, hh, -hw, -hh) <= r
            is io.github.parthkinkar.openink.model.TextElement,
            is io.github.parthkinkar.openink.model.ImageElement,
            is io.github.parthkinkar.openink.model.TableElement,
            is io.github.parthkinkar.openink.model.StickyElement -> segmentNearBox(p, hw + r, hh + r)
            is io.github.parthkinkar.openink.model.ShapeElement -> {
                val reach = r + e.strokeWidth / 2
                // Without a border, all there is to touch is the fill.
                if (ShapeOutlines.borderless(e) && (ShapeOutlines.inside(e, p[0], p[1]) || ShapeOutlines.inside(e, p[2], p[3]))) true else when (e.shape) {
                    io.github.parthkinkar.openink.model.ShapeKind.LINE,
                    io.github.parthkinkar.openink.model.ShapeKind.ARROW -> segDist(p, -hw, 0f, hw, 0f) <= reach
                    io.github.parthkinkar.openink.model.ShapeKind.RECTANGLE -> if (e.cornerRadius > 0f) onOutline(e, p, reach) else
                        segDist(p, -hw, -hh, hw, -hh) <= reach || segDist(p, hw, -hh, hw, hh) <= reach ||
                            segDist(p, hw, hh, -hw, hh) <= reach || segDist(p, -hw, hh, -hw, -hh) <= reach
                    io.github.parthkinkar.openink.model.ShapeKind.ELLIPSE -> {
                        val n = 48
                        (0 until n).any { i ->
                            val t0 = 2 * Math.PI * i / n
                            val t1 = 2 * Math.PI * (i + 1) / n
                            segDist(p, (hw * kotlin.math.cos(t0)).toFloat(), (hh * kotlin.math.sin(t0)).toFloat(),
                                (hw * kotlin.math.cos(t1)).toFloat(), (hh * kotlin.math.sin(t1)).toFloat()) <= reach
                        }
                    }
                    else -> onOutline(e, p, reach)
                }
            }
            is io.github.parthkinkar.openink.model.LinkMarkElement ->
                segDist(p, e.circleX, e.circleY, e.circleX, e.circleY) <= r + LinkMarks.radius(e)
            is io.github.parthkinkar.openink.model.RecordingMarkElement -> segmentNearBox(p, hw + r, hh + r)
            else -> false
        }
    }

    private fun onOutline(e: io.github.parthkinkar.openink.model.ShapeElement, p: FloatArray, reach: Float) = ShapeOutlines.of(e).any { o ->
        o.parts.any { part -> (0 until part.size - 1).any { i -> segDist(p, part[i].x, part[i].y, part[i + 1].x, part[i + 1].y) <= reach } }
    }

    /** The swipe passes within the rectangle |x| ≤ hw, |y| ≤ hh. */
    private fun segmentNearBox(p: FloatArray, hw: Float, hh: Float): Boolean {
        val inside = { x: Float, y: Float -> kotlin.math.abs(x) <= hw && kotlin.math.abs(y) <= hh }
        if (inside(p[0], p[1]) || inside(p[2], p[3])) return true
        return segDist(p, -hw, -hh, hw, -hh) == 0f || segDist(p, hw, -hh, hw, hh) == 0f ||
            segDist(p, hw, hh, -hw, hh) == 0f || segDist(p, -hw, hh, -hw, -hh) == 0f
    }

    /** Shortest distance between segment [p] (x0,y0,x1,y1) and segment (cx,cy)–(dx,dy); 0 if they cross. */
    private fun segDist(p: FloatArray, cx: Float, cy: Float, dx: Float, dy: Float): Float {
        if (crosses(p[0], p[1], p[2], p[3], cx, cy, dx, dy)) return 0f
        return minOf(
            pointSeg(p[0], p[1], cx, cy, dx, dy), pointSeg(p[2], p[3], cx, cy, dx, dy),
            pointSeg(cx, cy, p[0], p[1], p[2], p[3]), pointSeg(dx, dy, p[0], p[1], p[2], p[3]),
        )
    }

    private fun pointSeg(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val vx = bx - ax
        val vy = by - ay
        val len2 = vx * vx + vy * vy
        val t = if (len2 == 0f) 0f else (((px - ax) * vx + (py - ay) * vy) / len2).coerceIn(0f, 1f)
        return hypot(px - (ax + t * vx), py - (ay + t * vy))
    }

    private fun crosses(ax: Float, ay: Float, bx: Float, by: Float, cx: Float, cy: Float, dx: Float, dy: Float): Boolean {
        fun side(px: Float, py: Float, qx: Float, qy: Float, rx: Float, ry: Float) = (qx - px) * (ry - py) - (qy - py) * (rx - px)
        val d1 = side(cx, cy, dx, dy, ax, ay)
        val d2 = side(cx, cy, dx, dy, bx, by)
        val d3 = side(ax, ay, bx, by, cx, cy)
        val d4 = side(ax, ay, bx, by, dx, dy)
        return ((d1 > 0 && d2 < 0) || (d1 < 0 && d2 > 0)) && ((d3 > 0 && d4 < 0) || (d3 < 0 && d4 > 0))
    }
}
