package io.github.parthkinkar.openink.canvas

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Rules for straight lines (the highlighter's switch, holding the pen still). Plain maths, unit-tested. */
object StraightLines {

    /** A line this close to level or upright (degrees) becomes exactly that. */
    const val SNAP_DEGREES = 6f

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
