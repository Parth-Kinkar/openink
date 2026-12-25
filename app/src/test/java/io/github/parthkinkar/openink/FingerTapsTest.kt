package io.github.parthkinkar.openink

import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import io.github.parthkinkar.openink.canvas.FingerTaps
import io.github.parthkinkar.openink.ui.HoverNamePlacement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FingerTapsTest {
    private val taps = FingerTaps(slop = 20f, palm = 100f)

    /** Lands [n] fingers [gap] ms apart, then lifts them, the last one at [up]. */
    private fun tap(n: Int, gap: Long = 20, up: Long = 150, size: Float = 30f, allowed: Boolean = true, moved: Float = 0f): Int {
        taps.start(0, 100f, 100f, size, 0, allowed)
        for (i in 1 until n) taps.add(i, 100f + 200 * i, 100f, size, gap * i)
        for (i in 0 until n) taps.move(i, 100f + 200 * i + moved, 100f, size)
        for (i in 1 until n) assertEquals(0, taps.lift(up, last = false))
        return taps.lift(up, last = true)
    }

    @Test fun twoAndThreeFingers() {
        assertEquals(2, tap(2))
        assertEquals(3, tap(3))
    }

    @Test fun oneAndFourFingersDoNothing() {
        assertEquals(0, tap(1))
        assertEquals(0, tap(4))
    }

    @Test fun aSmallWobbleIsStillATap() = assertEquals(2, tap(2, moved = 12f))

    @Test fun scrollOrPinchIsNoTap() = assertEquals(0, tap(2, moved = 30f))

    @Test fun movingBackStaysNoTap() {
        taps.start(0, 0f, 0f, 30f, 0, true)
        taps.add(1, 200f, 0f, 30f, 10)
        taps.move(1, 260f, 0f, 30f)
        taps.move(1, 200f, 0f, 30f)
        taps.lift(100, last = false)
        assertEquals(0, taps.lift(110, last = true))
    }

    @Test fun restingHandIsNoTap() {
        assertEquals(0, tap(2, up = 900))
        assertEquals(0, tap(2, gap = 300, up = 340))
        assertEquals(0, tap(2, size = 140f))
    }

    @Test fun palmCanceledByAndroidIsNoTap() {
        taps.start(0, 0f, 0f, 30f, 0, true)
        taps.add(1, 200f, 0f, 30f, 10)
        taps.lift(80, last = false, canceled = true)
        assertEquals(0, taps.lift(90, last = true))
    }

    @Test fun twoTapsOneAfterAnotherAreNotOneTap() {
        taps.start(0, 0f, 0f, 30f, 0, true)
        taps.add(1, 200f, 0f, 30f, 10)
        taps.lift(60, last = false)
        taps.add(2, 200f, 0f, 30f, 90)
        taps.lift(120, last = false)
        assertEquals(0, taps.lift(130, last = true))
    }

    @Test fun nothingWhenNotAllowed() = assertEquals(0, tap(2, allowed = false))

    @Test fun hoverNameStaysOnScreenAndOffTheButton() {
        val window = IntSize(1386, 866)
        val label = IntSize(140, 30)
        fun at(x: Int, y: Int): IntRect {
            val b = IntRect(x, y, x + 40, y + 40)
            val p = HoverNamePlacement.position(b, window, label, 8, 110)
            val r = IntRect(p, label)
            assertTrue("$b $r", r.left >= 0 && r.top >= 0 && r.right <= window.width && r.bottom <= window.height)
            assertTrue("$b $r", !r.overlaps(b))
            return r
        }
        assertEquals(60, at(600, 12).top)        // top bar: below
        assertEquals(60, at(8, 12).top)          // top-left corner: below
        assertTrue(at(600, 814).bottom <= 806)   // bottom bar: above
        assertEquals(60, at(12, 400).left)       // left bar: beside, to the right
        assertTrue(at(1334, 400).right <= 1326)  // right bar: beside, to the left
        at(1334, 12); at(1334, 814); at(8, 814)
    }
}
