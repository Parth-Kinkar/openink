package io.github.parthkinkar.openink.canvas

import kotlin.math.exp
import kotlin.math.hypot

/**
 * Steadies the place of a hovering pen where the tablet hardly senses it any more and its
 * reported places jump about (#100). Most tablets don't say how far away the pen is, so this goes by the
 * movement itself: how much longer the way of the last moments was than the distance covered.
 * A hand's movement has next to none of that and is followed at once, without any delay; the more
 * there is, the slower the dot follows. Pure, `HoverSteadyTest`. Places in px.
 */
class HoverSteady(private val density: Float) {
    private val times = LongArray(SIZE)
    private val xs = FloatArray(SIZE)
    private val ys = FloatArray(SIZE)
    private var count = 0 // all samples so far; the newest is at (count - 1) % SIZE

    var x = 0f
        private set
    var y = 0f
        private set

    /** A new place of the pen at [time] (ms). The steadied one is then in [x], [y]. */
    fun add(time: Long, px: Float, py: Float) {
        val last = if (count == 0) -1 else (count - 1) % SIZE
        val since = if (last < 0) Long.MAX_VALUE else time - times[last]
        if (since > NEW_AFTER_MS || since < 0) count = 0
        val at = count % SIZE
        times[at] = time; xs[at] = px; ys[at] = py
        count++
        if (count == 1) { x = px; y = py; return }
        val slow = (detour(time) / density - FREE_DP) * MS_PER_DP
        if (slow <= 0f) { x = px; y = py; return }
        val step = 1 - exp(-since / slow.coerceAtMost(MAX_MS))
        x += (px - x) * step
        y += (py - y) * step
    }

    /** How much longer the way since [WINDOW_MS] ago was than the straight line, in px. */
    private fun detour(now: Long): Float {
        var way = 0f
        var i = count - 1
        val end = i % SIZE
        while (i > 0 && i > count - SIZE && now - times[(i - 1) % SIZE] <= WINDOW_MS) {
            way += hypot(xs[i % SIZE] - xs[(i - 1) % SIZE], ys[i % SIZE] - ys[(i - 1) % SIZE])
            i--
        }
        return way - hypot(xs[end] - xs[i % SIZE], ys[end] - ys[i % SIZE])
    }

    private companion object {
        const val SIZE = 64
        const val WINDOW_MS = 120L
        /** After this long without the pen it's a new movement. */
        const val NEW_AFTER_MS = 200L
        /** A detour this small is a hand's own curve. */
        const val FREE_DP = 3f
        const val MS_PER_DP = 8f
        const val MAX_MS = 120f
    }
}
