package io.github.parthkinkar.openink.canvas

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * "Scribble to erase": recognising a pen stroke that goes back and forth over writing.
 *
 * A scribble is found along its main direction (worked out from the points, so it can be
 * horizontal, vertical or slanted): the pen must turn back at least [MIN_TURNS] times, each time
 * after covering a good part of the scribble's length. Letters like m, w, z or a wavy underline
 * don't turn back far enough along their main direction to count.
 */
object Scribble {

    /** Turns needed: 3 turns = 4 passes over the writing (right, left, right, left). */
    private const val MIN_TURNS = 3

    /** A pass counts only once it has covered this share of the scribble's length. */
    private const val PASS_SHARE = 0.35f

    /**
     * Whether the points ([xs], [ys], document coordinates) look like a scribble at least
     * [minLength] long along its main direction.
     */
    fun isScribble(xs: FloatArray, ys: FloatArray, minLength: Float): Boolean {
        val n = xs.size
        if (n < 12) return false
        // Main direction: principal axis of the points.
        var mx = 0f
        var my = 0f
        for (i in 0 until n) { mx += xs[i]; my += ys[i] }
        mx /= n; my /= n
        var sxx = 0f
        var sxy = 0f
        var syy = 0f
        for (i in 0 until n) {
            val dx = xs[i] - mx
            val dy = ys[i] - my
            sxx += dx * dx; sxy += dx * dy; syy += dy * dy
        }
        val angle = 0.5f * atan2(2 * sxy, sxx - syy)
        val ux = cos(angle)
        val uy = sin(angle)
        val proj = FloatArray(n) { (xs[it] - mx) * ux + (ys[it] - my) * uy }
        val length = (proj.maxOrNull() ?: 0f) - (proj.minOrNull() ?: 0f)
        if (length < minLength) return false

        // Count turns, ignoring wobbles shorter than PASS_SHARE of the length.
        val pass = length * PASS_SHARE
        var turns = 0
        var dir = 0
        var extreme = proj[0]
        val start = proj[0]
        for (p in proj) {
            when (dir) {
                0 -> if (p - start > pass) { dir = 1; extreme = p } else if (start - p > pass) { dir = -1; extreme = p }
                1 -> if (p > extreme) extreme = p else if (extreme - p > pass) { turns++; dir = -1; extreme = p }
                else -> if (p < extreme) extreme = p else if (p - extreme > pass) { turns++; dir = 1; extreme = p }
            }
        }
        return turns >= MIN_TURNS
    }
}
