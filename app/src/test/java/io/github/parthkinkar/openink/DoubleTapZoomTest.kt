package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.canvas.FitZoom
import io.github.parthkinkar.openink.canvas.PageDoubleTap
import io.github.parthkinkar.openink.canvas.PdfEdges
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

    @Test fun columnLeavesTheMarginsOut() {
        assertEquals(62f to 533f, FitZoom.column(72f, 523f, 595f))
        assertEquals(0f to 595f, FitZoom.column(3f, 700f, 595f))
        assertEquals(0f to 595f, FitZoom.column(5f, 5f, 595f))
    }

    @Test fun oneWordIsNotBlownUp() {
        val (a, b) = FitZoom.column(20f, 60f, 600f)
        assertEquals(0f, a, 0.01f)
        assertEquals(270f, b, 0.01f)
        val (c, d) = FitZoom.column(280f, 320f, 600f)
        assertEquals(300f, (c + d) / 2, 0.01f)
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

    private fun edges(paper: Int, ink: Int, x: IntRange, y: IntRange, extra: (Int, Int) -> Int? = { _, _ -> null }) =
        PdfEdges.measure(200, 100) { r -> IntArray(200) { c -> extra(c, r) ?: if (c in x && r in y) ink else paper } }

    @Test fun printedPartOfAPage() {
        val black = 0xFF000000.toInt()
        val white = 0xFFFFFFFF.toInt()
        assertEquals(0.1f to 0.9f, edges(white, black, 20..179, 10..90))
        // Nothing painted behind the text, and dark slides.
        assertEquals(0.1f to 0.9f, edges(0, black, 20..179, 10..90))
        assertEquals(0.1f to 0.9f, edges(0xFF101020.toInt(), white, 20..179, 10..90))
        // One speck near the edge isn't content.
        assertEquals(0.1f to 0.9f, edges(white, black, 20..179, 10..90) { c, r -> if (c == 2 && r == 5) black else null })
        // Nor is paper that isn't quite even.
        assertEquals(0.1f to 0.9f, edges(white, black, 20..179, 10..90) { c, _ -> if (c < 10) 0xFFF0F0F0.toInt() else null })
        assertEquals(0f to 0f, edges(white, white, 0..1, 0..1))
    }
}
