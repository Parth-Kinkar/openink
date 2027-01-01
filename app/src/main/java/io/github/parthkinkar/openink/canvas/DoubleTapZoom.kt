package io.github.parthkinkar.openink.canvas

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.pow

/**
 * Two quick taps on plain paper. A tap counts when whoever handled the touch says it met nothing
 * ([up] with no link, note, shape… there), so a double tap never gets in the way of those.
 * [slop]: how far a tap may move, [near]: how far apart the two may be (pixels).
 */
internal class PageDoubleTap(private val slop: Float, private val near: Float) {
    private var x = 0f
    private var y = 0f
    private var downAt = 0L
    private var possible = false
    private var counted = false
    /** The first tap: where, and when it ended. */
    private var first: Triple<Float, Float, Long>? = null

    /** [allowed]: false for a palm or a touch that only stops the page from scrolling (that's asked of the first tap only). */
    fun down(x: Float, y: Float, time: Long, allowed: Boolean, stopsScroll: Boolean) {
        if (!counted) first = null // the touch before this one was something else
        counted = false
        val second = first?.let { time - it.third <= BETWEEN_MS && hypot(x - it.first, y - it.second) <= near } == true
        if (!second) first = null
        this.x = x; this.y = y; downAt = time
        possible = allowed && (second || !stopsScroll)
    }

    fun move(x: Float, y: Float) { if (hypot(x - this.x, y - this.y) > slop) possible = false }

    fun cancel() { possible = false; first = null }

    /** The touch ended as a tap on plain paper; true when it's the second one. */
    fun up(x: Float, y: Float, time: Long): Boolean {
        move(x, y)
        if (!possible || time - downAt > TAP_MS) { first = null; return false }
        possible = false
        if (first != null) { first = null; return true }
        first = Triple(x, y, time)
        counted = true
        return false
    }

    companion object {
        const val TAP_MS = 250L
        const val BETWEEN_MS = 300L
    }
}

/** The smooth way from one view to another; pure. */
internal object FitZoom {
    /** The view between two others, [t] from 0 to 1 (scale, x, y): one spot of the screen stays still, as when pinching. */
    fun between(from: FloatArray, to: FloatArray, t: Float): FloatArray {
        val ratio = to[0] / from[0]
        if (abs(ratio - 1f) < 0.01f) return FloatArray(3) { from[it] + (to[it] - from[it]) * t }
        val scale = from[0] * ratio.pow(t)
        val done = (scale / from[0] - 1f) / (ratio - 1f)
        return floatArrayOf(scale, from[1] + (to[1] - from[1]) * done, from[2] + (to[2] - from[2]) * done)
    }
}
