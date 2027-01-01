package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.canvas.FitZoom
import io.github.parthkinkar.openink.canvas.PageDoubleTap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DoubleTapZoomTest {
    private val taps = PageDoubleTap(slop = 20f, near = 150f)

    private fun tap(at: Long, x: Float = 100f, plain: Boolean = true, allowed: Boolean = true, stops: Boolean = false, held: Long = 60, moved: Float = 0f): Boolean {
        taps.down(x, 100f, at, allowed, stops)
        taps.move(x + moved, 100f)
        return plain && taps.up(x, 100f, at + held)
    }

    @Test fun twoQuickTaps() {
        assertFalse(tap(0))
        assertTrue(tap(200))
    }

    @Test fun aThirdTapStartsAgain() {
        tap(0); tap(200)
        assertFalse(tap(400))
        assertTrue(tap(600))
    }

    @Test fun tooLateTooFarOrTooLongIsNone() {
        tap(0); assertFalse(tap(500))
        taps.cancel(); tap(1000); assertFalse(tap(1200, x = 400f))
        taps.cancel(); tap(2000); assertFalse(tap(2200, held = 400))
        taps.cancel(); tap(3000); assertFalse(tap(3200, moved = 40f))
    }

    @Test fun aTapOnALinkInBetweenDoesNotCount() {
        tap(0); tap(150, plain = false)
        assertFalse(tap(290))
    }

    @Test fun aTapThatOnlyStopsScrollingIsNotTheFirst() {
        tap(0, stops = true); assertFalse(tap(200))
        taps.cancel()
        // The first tap's own small slide must not spoil the second.
        tap(1000); assertTrue(tap(1200, stops = true))
    }

    @Test fun aSecondFingerOrPalmEndsIt() {
        tap(0); taps.down(100f, 100f, 200, true, false); taps.cancel()
        assertFalse(taps.up(100f, 100f, 260))
        tap(1000); assertFalse(tap(1200, allowed = false))
    }

    @Test fun zoomingKeepsOneSpotStill() {
        val from = floatArrayOf(1f, 0f, 0f)
        val to = floatArrayOf(4f, -300f, -600f) // the spot 100, 200 stays
        for (t in listOf(0f, 0.3f, 0.5f, 1f)) {
            val v = FitZoom.between(from, to, t)
            assertEquals(100f, 100f * v[0] + v[1], 0.05f)
            assertEquals(200f, 200f * v[0] + v[2], 0.05f)
        }
        assertEquals(2f, FitZoom.between(from, to, 0.5f)[0], 0.001f)
        assertEquals(50f, FitZoom.between(from, floatArrayOf(1f, 100f, 0f), 0.5f)[1], 0.01f)
    }
}
