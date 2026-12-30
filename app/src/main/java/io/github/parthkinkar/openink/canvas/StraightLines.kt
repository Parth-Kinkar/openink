package io.github.parthkinkar.openink.canvas

import androidx.ink.brush.Brush
import androidx.ink.brush.InputToolType
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.ink.strokes.StrokeInput
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Rules for straight lines (the highlighter's switch, holding the pen still). Plain maths, unit-tested. */
object StraightLines {

    /** A line this close to level or upright (degrees) becomes exactly that. */
    const val SNAP_DEGREES = 6f

    /** Holding still: this long, within so far, at the end of a line at least so long; then level or upright within so much. */
    const val HOLD_MS = 500L
    const val HOLD_SLOP_DP = 4f
    const val HOLD_MIN_LENGTH_DP = 40f
    const val HOLD_SNAP_DEGREES = 3f

    private const val STEP_PT = 4f

    /** A straight line's ink, with points every few points of length, so parts of it can be erased or selected like any stroke. */
    fun stroke(brush: Brush, x0: Float, y0: Float, x1: Float, y1: Float, pressure: Float, toolType: InputToolType): Stroke? {
        val n = Math.round(hypot(x1 - x0, y1 - y0) / STEP_PT).coerceIn(1, 600)
        // The fountain pen's width follows speed: a line drawn calmly has the width it was drawn with.
        val step = if (Brushes.penTypeOf(brush.family) == PenType.FOUNTAIN) (STEP_PT / brush.size * 10).toLong().coerceIn(4L, 200L) else 4L
        return runCatching {
            val batch = MutableStrokeInputBatch()
            for (i in 0..n) {
                val t = i / n.toFloat()
                val x = x0 + (x1 - x0) * t
                val y = y0 + (y1 - y0) * t
                batch.add(
                    if (toolType == InputToolType.MOUSE) StrokeInput.create(x = x, y = y, elapsedTimeMillis = i * step, toolType = toolType)
                    else StrokeInput.create(x = x, y = y, elapsedTimeMillis = i * step, toolType = toolType, pressure = pressure),
                )
            }
            Stroke(brush, batch)
        }.getOrNull()
    }

    /** How thick [brush] draws with this [pressure]: some pens draw thinner than their size, the flat nib differently each way. */
    fun width(brush: Brush, pressure: Float, toolType: InputToolType): Float {
        val level = stroke(brush, 0f, 0f, WIDTH_SAMPLE_PT, 0f, pressure, toolType)?.shape?.computeBoundingBox()
        val upright = stroke(brush, 0f, 0f, 0f, WIDTH_SAMPLE_PT, pressure, toolType)?.shape?.computeBoundingBox()
        if (level == null || upright == null) return brush.size
        return ((level.yMax - level.yMin + upright.xMax - upright.xMin) / 2).coerceIn(brush.size * 0.25f, brush.size * 1.5f)
    }

    private const val WIDTH_SAMPLE_PT = 40f

    /** The end of a line from ([x0], [y0]) towards ([x], [y]), exactly level or upright when it's nearly so. */
    fun snapEnd(x0: Float, y0: Float, x: Float, y: Float, degrees: Float = SNAP_DEGREES): Pair<Float, Float> {
        val dx = abs(x - x0)
        val dy = abs(y - y0)
        val t = kotlin.math.tan(Math.toRadians(degrees.toDouble())).toFloat()
        return when {
            dy <= dx * t -> x to y0
            dx <= dy * t -> x0 to y
            else -> x to y
        }
    }

    /** Whether the [n] points of a stroke from ([x0], [y0]) to ([x1], [y1]) all lie on one line, as those made here do. Looks at a few of them. */
    inline fun isExactlyStraight(x0: Float, y0: Float, x1: Float, y1: Float, n: Int, at: (Int) -> ShapePoint): Boolean {
        val length = hypot(x1 - x0, y1 - y0)
        if (length < 10f) return false
        val step = max(1, n / 12)
        for (i in step until n - 1 step step) {
            val p = at(i)
            if (abs((p.x - x0) * (y1 - y0) - (p.y - y0) * (x1 - x0)) / length > 0.25f) return false
        }
        return true
    }

    /**
     * Whether a drawn stroke was meant as a straight line: at least [minLength] from start to end,
     * never far from the line between them, and without going back and forth.
     */
    fun isNearlyStraight(xs: FloatArray, ys: FloatArray, n: Int, minLength: Float): Boolean {
        if (n < 2) return false
        val x0 = xs[0]
        val y0 = ys[0]
        val dx = xs[n - 1] - x0
        val dy = ys[n - 1] - y0
        val length = hypot(dx, dy)
        if (length < minLength) return false
        val allowed = max(length * 0.08f, minLength * 0.08f)
        var furthest = 0f
        for (i in 0 until n) {
            val px = xs[i] - x0
            val py = ys[i] - y0
            if (abs(px * dy - py * dx) / length > allowed) return false
            val along = (px * dx + py * dy) / length
            if (along < furthest - allowed || along > length + allowed) return false
            furthest = max(furthest, along)
        }
        return true
    }
}

/**
 * Steadies the pen: the ink point is pulled towards the pen, so it trails a little and small shakes
 * even out. [level] 1 (light) to [MAX] (strong).
 */
class Stabilizer(level: Int, var x: Float, var y: Float, private var time: Long) {
    private val tau = level.coerceIn(1, MAX) * MS_PER_LEVEL

    /** The pen is at ([px], [py]) at [at] (ms); [x], [y] become the ink point. */
    fun step(px: Float, py: Float, at: Long) {
        val dt = (at - time).coerceIn(0, 100)
        time = max(time, at)
        pull(px, py, 1f - exp(-dt / tau))
    }

    /** Moves the ink point by the share [k] of its distance to ([px], [py]). */
    fun pull(px: Float, py: Float, k: Float) {
        x += (px - x) * k
        y += (py - y) * k
    }

    companion object {
        const val MAX = 10
        private const val MS_PER_LEVEL = 8f
    }
}

/** What "Insert space" does with writing that no longer fits on its page. Plain maths, unit-tested. */
object SpaceRules {

    /**
     * Which of the moved items leave the page: everything from the first line that no longer fits.
     * [tops] and [bottoms] are their places after the move, [pageHeight] where the page ends.
     */
    fun leaving(tops: FloatArray, bottoms: FloatArray, pageHeight: Float): BooleanArray {
        val out = BooleanArray(tops.size) { bottoms[it] > pageHeight }
        if (out.none { it }) return out
        // The rest of the same line goes along: twice, since the first letters over the edge may be short ones.
        repeat(2) {
            val cut = tops.indices.filter { out[it] }.minOf { tops[it] }
            for (i in tops.indices) if (!out[i] && (tops[i] + bottoms[i]) / 2 >= cut - 0.2f * (bottoms[i] - tops[i])) out[i] = true
        }
        return out
    }

    /**
     * How far up things between [top] and [bottom] (old page's coordinates) go to start near the top
     * of a new page. With printed lines ([firstLine], [spacing]) they keep their place on the lines.
     */
    fun shiftToNewPage(top: Float, bottom: Float, pageHeight: Float, firstLine: Float?, spacing: Float?): Float {
        val margin = if (firstLine != null && spacing != null) max(firstLine - spacing, TOP_MARGIN) else TOP_MARGIN
        var shift = top - margin
        if (spacing != null && spacing > 0f) shift = kotlin.math.floor(shift / spacing) * spacing
        // Rather a smaller margin than something cut off at the bottom.
        if (bottom - shift > pageHeight) shift = min(top, bottom - pageHeight)
        return shift
    }

    /** [dy] in whole steps of [spacing] (if any), between -[maxUp] and [maxDown]. */
    fun drag(dy: Float, spacing: Float?, maxUp: Float, maxDown: Float): Float {
        if (spacing == null || spacing <= 0f) return dy.coerceIn(-maxUp, maxDown)
        val steps = Math.round(dy / spacing)
        val most = kotlin.math.floor(maxDown / spacing).toInt()
        val least = -kotlin.math.floor(maxUp / spacing).toInt()
        return steps.coerceIn(least, max(least, most)) * spacing
    }

    private const val TOP_MARGIN = 36f
}
