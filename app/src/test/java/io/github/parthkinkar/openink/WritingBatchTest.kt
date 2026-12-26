package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.canvas.SpaceRules
import io.github.parthkinkar.openink.canvas.Stabilizer
import io.github.parthkinkar.openink.canvas.StraightLines
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class WritingBatchTest {

    @Test fun nearlyLevelAndUprightLinesSnap() {
        assertEquals(100f to 0f, StraightLines.snapEnd(0f, 0f, 100f, 8f))
        assertEquals(-100f to 0f, StraightLines.snapEnd(0f, 0f, -100f, -8f))
        assertEquals(0f to 100f, StraightLines.snapEnd(0f, 0f, 5f, 100f))
        assertEquals(100f to 30f, StraightLines.snapEnd(0f, 0f, 100f, 30f))
    }

    private fun straight(vararg p: Pair<Float, Float>) =
        StraightLines.isNearlyStraight(FloatArray(p.size) { p[it].first }, FloatArray(p.size) { p[it].second }, p.size, 40f)

    @Test fun wobblyLineCountsAsStraight() = assertTrue(straight(0f to 0f, 30f to 3f, 60f to -2f, 90f to 4f, 120f to 1f, 119f to 1.5f))

    @Test fun shortCurvedAndZigzagStrokesDont() {
        assertFalse("short", straight(0f to 0f, 20f to 0f))
        assertFalse("curve", straight(0f to 0f, 50f to 30f, 100f to 0f))
        assertFalse("back and forth", straight(0f to 0f, 100f to 1f, 20f to 2f, 120f to 3f))
        val n = 24
        assertFalse("circle", StraightLines.isNearlyStraight(
            FloatArray(n) { 100 * cos(it * 0.25f) }, FloatArray(n) { 100 * sin(it * 0.25f) }, n, 40f))
    }

    @Test fun stabilizerEvensOutShakesAndCatchesUp() {
        fun wobble(level: Int): Float {
            val s = Stabilizer(level, 0f, 0f, 0)
            var worst = 0f
            for (i in 1..200) { s.step(i * 2f, if (i % 2 == 0) 3f else -3f, i * 5L); if (i > 50) worst = maxOf(worst, abs(s.y)) }
            return worst
        }
        assertTrue(wobble(1) < 3f)
        assertTrue(wobble(10) < wobble(3) && wobble(3) < wobble(1))
        val s = Stabilizer(10, 0f, 0f, 0)
        for (i in 1..100) s.step(50f, 20f, i * 10L)
        assertEquals(50f, s.x, 0.1f)
        assertEquals(20f, s.y, 0.1f)
    }

    @Test fun nothingLeavesWhenItAllFits() =
        assertArrayEquals(booleanArrayOf(false, false), SpaceRules.leaving(floatArrayOf(10f, 50f), floatArrayOf(30f, 70f), 100f))

    @Test fun aWholeLineLeavesTogether() {
        // Line 1 fits. In line 2 only the "g" (80..104) reaches past the end; "a" and the tall "l" go along.
        val tops = floatArrayOf(40f, 40f, 80f, 80f, 70f)
        val bottoms = floatArrayOf(60f, 50f, 104f, 94f, 94f)
        assertArrayEquals(booleanArrayOf(false, false, true, true, true), SpaceRules.leaving(tops, bottoms, 100f))
    }

    @Test fun newPageKeepsThePlaceOnTheLines() {
        val shift = SpaceRules.shiftToNewPage(top = 700f, bottom = 800f, pageHeight = 842f, firstLine = 72f, spacing = 24f)
        assertEquals(0f, shift % 24f, 0.001f)
        assertTrue(700f - shift in 48f..72f)
        assertEquals(664f, SpaceRules.shiftToNewPage(700f, 800f, 842f, null, null), 0.001f)
        // Taller than what's left under the margin: it still ends on the page.
        assertTrue(880f - SpaceRules.shiftToNewPage(50f, 880f, 842f, null, null) <= 842f)
    }

    @Test fun dragFollowsTheLinesAndItsLimits() {
        assertEquals(48f, SpaceRules.drag(50f, 24f, 0f, 500f), 0f)
        assertEquals(0f, SpaceRules.drag(-50f, 24f, 20f, 500f), 0f)
        assertEquals(-24f, SpaceRules.drag(-50f, 24f, 30f, 500f), 0f)
        assertEquals(33f, SpaceRules.drag(33f, null, 0f, 500f), 0f)
        assertEquals(-10f, SpaceRules.drag(-33f, null, 10f, 500f), 0f)
    }
}
