package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.canvas.FastScroll
import org.junit.Assert.assertEquals
import org.junit.Test

class FastScrollTest {
    @Test fun theHandleReachesBothEnds() {
        assertEquals(0f, FastScroll.handleTop(0f, 1000f, 100f), 0f)
        assertEquals(900f, FastScroll.handleTop(1f, 1000f, 100f), 0f)
        assertEquals(900f, FastScroll.handleTop(1.4f, 1000f, 100f), 0f)
        assertEquals(0f, FastScroll.handleTop(0.5f, 80f, 100f), 0f)
    }

    @Test fun takingHoldDoesNotMoveThePages() {
        for (share in listOf(0f, 0.3f, 1f)) for (grip in listOf(0f, 40f, 100f)) {
            val y = FastScroll.handleTop(share, 1000f, 100f) + grip
            assertEquals(share, FastScroll.shareAt(y, grip, 1000f, 100f), 0.0001f)
        }
    }

    @Test fun draggingPastTheEndsStops() {
        assertEquals(0f, FastScroll.shareAt(-300f, 20f, 1000f, 100f), 0f)
        assertEquals(1f, FastScroll.shareAt(5000f, 20f, 1000f, 100f), 0f)
        assertEquals(0f, FastScroll.shareAt(50f, 20f, 100f, 100f), 0f)
    }
}
