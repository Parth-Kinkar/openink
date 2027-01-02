package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.canvas.HoverSteady
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/** Places come every 8 ms; the screen has 2 px per dp. */
class HoverSteadyTest {
    private val steady = HoverSteady(2f)

    @Test fun aHandsMovementIsFollowedAtOnce() {
        for (i in 0..100) { // a line that gets faster
            val x = 100f + i * i * 0.1f
            steady.add(i * 8L, x, 300f)
            assertEquals(x, steady.x, 0.001f)
        }
        for (i in 101..300) { // and a round curve, 120 px across, in 0.8 s
            val a = 2 * PI * i / 100
            val x = (500 + 60 * cos(a)).toFloat()
            val y = (500 + 60 * sin(a)).toFloat()
            steady.add(5000 + i * 8L, x, y)
            assertEquals(x, steady.x, 0.001f)
            assertEquals(y, steady.y, 0.001f)
        }
    }

    @Test fun aStillPenThatJumpsIsSteadied() {
        val random = Random(1)
        var raw = 0f
        var seen = 0f
        for (i in 0..250) {
            val x = 400f + random.nextFloat() * 60 - 30
            val y = 400f + random.nextFloat() * 60 - 30
            steady.add(i * 8L, x, y)
            if (i > 50) { raw = maxOf(raw, hypot(x - 400, y - 400)); seen = maxOf(seen, hypot(steady.x - 400, steady.y - 400)) }
        }
        assertTrue("$seen of $raw", seen < raw * 0.4f)
    }

    @Test fun aMovingPenThatJumpsStaysOnItsWay() {
        val random = Random(2)
        for (i in 0..250) {
            val way = 100f + i * 4
            steady.add(i * 8L, way + random.nextFloat() * 60 - 30, 400f + random.nextFloat() * 60 - 30)
            if (i > 50) {
                assertTrue(hypot(0f, steady.y - 400) < 18f)
                assertTrue("not far behind: ${way - steady.x}", way - steady.x < 90f)
            }
        }
    }

    @Test fun steadyAgainMeansNoDelayAgain() {
        val random = Random(3)
        for (i in 0..50) steady.add(i * 8L, 400f + random.nextFloat() * 60, 400f)
        for (i in 51..70) steady.add(i * 8L, 400f + i, 400f)
        assertEquals(470f, steady.x, 0.001f)
    }

    @Test fun aNewMovementStartsWhereThePenIs() {
        steady.add(0, 10f, 10f); steady.add(8, 60f, 10f); steady.add(16, 10f, 10f); steady.add(24, 60f, 10f)
        steady.add(1000, 900f, 800f)
        assertEquals(900f, steady.x, 0f)
        assertEquals(800f, steady.y, 0f)
    }
}
