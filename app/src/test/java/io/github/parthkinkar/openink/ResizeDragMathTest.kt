package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.ui.ResizeDragMath
import org.junit.Assert.assertEquals
import org.junit.Test

class ResizeDragMathTest {
    @Test fun leftTopAndRightBottomHaveOppositeSigns() {
        assertEquals(3, ResizeDragMath.count(0, -60f, 0.5f, 48f, 1700f, true))
        assertEquals(-2, ResizeDragMath.count(0, 48f, 0.5f, 48f, 1700f, true))
        assertEquals(2, ResizeDragMath.count(0, 48f, 0.5f, 48f, 1700f, false))
        assertEquals(-2, ResizeDragMath.count(0, -48f, 0.5f, 48f, 1700f, false))
        assertEquals(-3, ResizeDragMath.count(0, 60f, 0.5f, 48f, 1700f, true))
    }
    @Test fun cumulativeDisplacementDoesNotRoundIndividualMoves() {
        assertEquals(0, ResizeDragMath.count(0, 4f, 1f, 10f, 100f, false))
        assertEquals(1, ResizeDragMath.count(0, 8f, 1f, 10f, 100f, false))
        assertEquals(0, ResizeDragMath.count(0, 0f, 1f, 10f, 100f, false))
        assertEquals(4, ResizeDragMath.count(3, 5f, 0.5f, 10f, 100f, false))
    }
    @Test fun clampsExtremeDeltasAndInvalidGeometry() {
        assertEquals(10, ResizeDragMath.count(2, Float.MAX_VALUE, 0.1f, 10f, 100f, false))
        assertEquals(-10, ResizeDragMath.count(2, Float.MAX_VALUE, 0.1f, 10f, 100f, true))
        assertEquals(2, ResizeDragMath.count(2, 40f, 0f, 10f, 100f, true))
        assertEquals(2, ResizeDragMath.count(2, Float.NaN, 0.1f, 10f, 100f, true))
        assertEquals(6, ResizeDragMath.limit(18f, 100f))
    }
    @Test fun interruptedGestureRestoresAllDraftEdges() {
        val before = listOf(1, 2, -3, 4)
        val after = listOf(8, 2, -3, 4)
        assertEquals(before, ResizeDragMath.finish(before, after, false))
        assertEquals(after, ResizeDragMath.finish(before, after, true))
    }
}
