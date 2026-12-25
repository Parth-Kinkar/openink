package io.github.parthkinkar.openink.canvas

import kotlin.math.hypot

/**
 * Tells a tap with two or three fingers from a pinch, a two-finger scroll or a resting palm. The
 * fingers must land almost together, stay still and lift soon. Fed with every touch of one gesture;
 * [lift] gives the number of fingers once the last one is up, or 0 if it wasn't such a tap.
 *
 * [slop]: how far a finger may move, [palm]: how broad a fingertip may be (both in pixels).
 */
internal class FingerTaps(private val slop: Float, private val palm: Float) {
    private class Finger(val x: Float, val y: Float)

    private val fingers = HashMap<Int, Finger>()
    private var count = 0
    private var startTime = 0L
    private var lifted = false

    /** It can still become a tap. */
    var possible = false
        private set

    /** The first finger lands. [allowed]: false when this can't be a tap (the pen, the pen near the page, switched off). */
    fun start(id: Int, x: Float, y: Float, size: Float, time: Long, allowed: Boolean) {
        fingers.clear()
        count = 0
        lifted = false
        startTime = time
        possible = allowed
        add(id, x, y, size, time)
    }

    /** Another finger lands. */
    fun add(id: Int, x: Float, y: Float, size: Float, time: Long) {
        if (!possible) return
        fingers[id] = Finger(x, y)
        count++
        if (count > MAX_FINGERS || lifted || size > palm || time - startTime > LAND_MS) possible = false
    }

    fun move(id: Int, x: Float, y: Float, size: Float) {
        if (!possible) return
        val f = fingers[id] ?: return
        if (size > palm || hypot(x - f.x, y - f.y) > slop) possible = false
    }

    /** A finger lifts; [last]: no finger is left. [canceled]: Android decided it was a palm. */
    fun lift(time: Long, last: Boolean, canceled: Boolean = false): Int {
        lifted = true
        if (canceled || time - startTime > TAP_MS) possible = false
        if (!last) return 0
        val tap = if (possible && count >= 2) count else 0
        possible = false
        return tap
    }

    fun cancel() { possible = false }

    companion object {
        const val MAX_FINGERS = 3
        /** The fingers land within this time… */
        const val LAND_MS = 150L
        /** …and all are up again within this time. */
        const val TAP_MS = 350L
    }
}
