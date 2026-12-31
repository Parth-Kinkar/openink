package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.canvas.ShapeHandle
import io.github.parthkinkar.openink.canvas.ShapeHandles
import io.github.parthkinkar.openink.canvas.ShapeOutlines
import io.github.parthkinkar.openink.canvas.ShapePoint
import io.github.parthkinkar.openink.model.ShapeElement
import io.github.parthkinkar.openink.model.ShapeKind
import io.github.parthkinkar.openink.storage.ElementCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

/** Pulling a placed shape by its dots. */
class ShapeHandlesTest {
    private val grab = 8f
    private fun shape(kind: ShapeKind, rotation: Float = 0f, mirrored: Boolean = false) =
        ShapeElement("s", 300f, 200f, 120f, 90f, rotation, kind, 0, 1.5f, null, mirrored = mirrored)

    private fun dots(e: ShapeElement) = ShapeHandles.of(e, grab).associateBy { it.id }
    private fun drag(e: ShapeElement, id: Int, dx: Float, dy: Float): ShapeElement {
        val h = dots(e).getValue(id)
        return ShapeHandles.drag(e, id, h.x + dx, h.y + dy, grab)
    }
    private fun lines(e: ShapeElement) = ShapeOutlines.of(e.copy(mirrored = false)).flatMap { it.parts.flatten() }.map { ShapeHandles.placed(e, it.x, it.y) }
    private fun near(what: String, a: ShapePoint, b: ShapePoint, by: Float = 0.05f) {
        assertEquals("$what x", a.x, b.x, by); assertEquals("$what y", a.y, b.y, by)
    }
    private val ShapeHandle.at get() = ShapePoint(x, y)

    /** Every kind, also turned and flipped. */
    private fun everyShape(run: (ShapeElement, String) -> Unit) {
        for (kind in ShapeKind.entries) for (turn in listOf(0f, 90f, 33f)) for (flip in listOf(false, true)) {
            if (flip && kind in ShapeHandles.STRAIGHT) continue
            run(shape(kind, turn, flip), "$kind $turn $flip")
        }
    }

    @Test fun everyShapeHasDotsThatDoNothingUntilTheyMove() = everyShape { e, name ->
        val all = dots(e).values
        assertTrue(name, all.size >= 2)
        for (h in all) {
            if (ShapeHandles.isAxes(e) && hypot(h.x - ShapeHandles.origin(e).x, h.y - ShapeHandles.origin(e).y) <= grab + 0.1f) continue // a ray still to be pulled out
            val same = ShapeHandles.drag(e, h.id, h.x, h.y, grab)
            assertEquals("$name ${h.id}", e.width, same.width, 0.1f); assertEquals("$name ${h.id}", e.height, same.height, 0.1f)
            for ((a, b) in lines(e).zip(lines(same))) near("$name ${h.id}", a, b, 0.6f)
        }
    }

    @Test fun aDotFollowsThePointer() = everyShape { e, name ->
        for (h in dots(e).values) {
            val waits = ShapeHandles.isAxes(e) && hypot(h.x - ShapeHandles.origin(e).x, h.y - ShapeHandles.origin(e).y) <= grab + 0.1f
            val now = drag(e, h.id, 5f, -4f)
            assertTrue("$name ${h.id}", listOf(now.cx, now.cy, now.width, now.height, now.rotation).all(Float::isFinite) && lines(now).all { it.x.isFinite() && it.y.isFinite() })
            assertEquals("the lines keep their thickness", e.strokeWidth, now.strokeWidth, 0f)
            val to = dots(now)[h.id]?.takeIf { !waits } ?: continue
            // Round ends, a star's inside, a rectangle's rounding and graphs only follow roughly, along their own path.
            if (e.shape in setOf(ShapeKind.PIE, ShapeKind.ARC, ShapeKind.STAR, ShapeKind.RECTANGLE, ShapeKind.PARABOLA, ShapeKind.CUBIC)) continue
            if (ShapeHandles.isAxes(e) && !ShapeHandles.isFree(e, h.id) || h.axis != null) {
                val a = h.axis!!
                assertEquals("$name ${h.id} along its way", 5f * a.x - 4f * a.y, (to.x - h.x) * a.x + (to.y - h.y) * a.y, 0.1f)
            } else near("$name ${h.id}", ShapePoint(h.x + 5f, h.y - 4f), to.at, 0.1f)
        }
    }

    @Test fun wildPullsNeverBreakAShape() = everyShape { e, name ->
        for (h in ShapeHandles.of(e, grab) + ShapeHandles.box(e)) for ((x, y) in listOf(-5000f to 9000f, 300f to 200f, 5000f to -9000f, Float.NaN to 1f)) {
            val now = ShapeHandles.drag(e, h.id, x, y, grab)
            assertTrue("$name ${h.id}", now.width > 0f && now.height > 0f && lines(now).all { it.x.isFinite() && it.y.isFinite() })
        }
    }

    @Test fun oneRayOfTheAxesAtATime() {
        for (kind in listOf(ShapeKind.AXES, ShapeKind.AXES_2D)) for (turn in listOf(0f, 30f)) {
            val e = shape(kind, turn)
            assertEquals(if (kind == ShapeKind.AXES) 6 else 4, dots(e).size)
            for (h in dots(e).values) {
                // Along itself: the third axis may also be turned (below).
                val o = ShapeHandles.origin(e)
                val a = h.axis ?: hypot(h.x - o.x, h.y - o.y).let { ShapePoint((h.x - o.x) / it, (h.y - o.y) / it) }
                val now = drag(e, h.id, a.x * 40, a.y * 40)
                near("$kind origin", ShapeHandles.origin(e), ShapeHandles.origin(now))
                for ((id, other) in dots(e)) if (id != h.id) near("$kind $id stays", other.at, dots(now).getValue(id).at)
                near("$kind ${h.id} moves", ShapePoint(h.x + a.x * 40, h.y + a.y * 40), dots(now).getValue(h.id).at)
            }
        }
        // The third axis goes both ways too, in one line; older axes only had its front half.
        val z = shape(ShapeKind.AXES)
        val long = drag(z, 6, 60f, -50f)
        assertEquals("four rays", 8, ShapeOutlines.of(long).size)
        val turned = drag(long, 3, 30f, 0f)
        val o = ShapeHandles.origin(turned)
        val front = dots(turned).getValue(3); val back = dots(turned).getValue(6)
        near("the origin", ShapeHandles.origin(z), o)
        assertEquals("in one line", 0f, ((front.x - o.x) * (back.y - o.y) - (front.y - o.y) * (back.x - o.x)) / hypot(front.x - o.x, front.y - o.y), 0.1f)
        assertTrue((front.x - o.x) * (back.x - o.x) < 0f)
        val old = z.copy(points = ShapeOutlines.fit(ShapeKind.AXES, ShapeOutlines.nodes(z)).points.dropLast(2))
        assertEquals(dots(z).keys, dots(old).keys); for ((id, h) in dots(z)) near("$id", h.at, dots(old).getValue(id).at)
        // All the way back in, and out again.
        val e = shape(ShapeKind.AXES_2D)
        val gone = drag(e, 3, 500f, 0f)
        assertEquals("three rays left", 6, ShapeOutlines.of(gone).size)
        assertEquals("four again", 8, ShapeOutlines.of(drag(gone, 3, -40f, 0f)).size)
    }

    @Test fun aWaveGetsLongerWithoutChangingTheRest() {
        for (kind in listOf(ShapeKind.SINE, ShapeKind.COSINE)) for (by in listOf(30f, 217f, -45f, 480f)) {
            val e = shape(kind)
            fun y(w: ShapeElement, x: Float) = lines(w).minBy { abs(it.x - x) }.y
            val right = drag(e, ShapeHandles.WAVE_END, by, 60f)
            assertEquals(120f + by, right.width, 0.01f); assertEquals(e.height, right.height, 0f); assertEquals("the midline", e.cy, right.cy, 0.001f)
            assertEquals("periods", 1f + by / 120f, right.points[1], 0.001f)
            val left = drag(e, ShapeHandles.WAVE_START, -by, -60f)
            assertEquals(120f + by, left.width, 0.01f); assertEquals("the midline", e.cy, left.cy, 0.001f); assertEquals(360f, left.cx + left.width / 2, 0.01f)
            for (x in 310..355 step 5) if (x > left.cx - left.width / 2) assertEquals("$kind $by at $x", y(e, x.toFloat()), y(left, x.toFloat()), 1.2f)
            for (x in 245..290 step 5) if (x < right.cx + right.width / 2) assertEquals("$kind $by at $x", y(e, x.toFloat()), y(right, x.toFloat()), 1.2f)
        }
        val long = drag(shape(ShapeKind.SINE), ShapeHandles.WAVE_END, 1200f, 0f)
        assertTrue("smooth with eleven periods too", ShapeOutlines.of(long).single().parts.single().size >= 11 * 64)
    }

    @Test fun aWavesHeightAndPeriod() {
        val e = shape(ShapeKind.SINE)
        val high = drag(e, ShapeHandles.WAVE_HEIGHT, 15f, -20f)
        assertEquals(130f, high.height, 0.01f); assertEquals(e.width, high.width, 0f); assertEquals(e.cy, high.cy, 0.001f); assertTrue(high.points.isEmpty() || high.points[1] == 1f)
        val quarter = dots(e).getValue(ShapeHandles.WAVE_PERIOD)
        assertEquals("a quarter of a period from the start", 240f + 30f, quarter.x, 0.01f)
        val quick = drag(e, ShapeHandles.WAVE_PERIOD, -15f, 9f)
        assertEquals("twice as many", 2f, quick.points[1], 0.01f); assertEquals(e.width, quick.width, 0f); assertEquals(e.height, quick.height, 0f)
    }

    @Test fun theFrameResizesFromTheOtherSide() {
        everyShape { e, name ->
            val before = ShapeHandles.box(e).associateBy { it.id }
            for (h in before.values) {
                val now = ShapeHandles.resize(e, h.id, h.x + 6f, h.y + 7f)
                val still = ShapeHandles.opposite(h.id)
                if (e.shape !in ShapeHandles.STRAIGHT && (h.id - ShapeHandles.TOP_LEFT) % 2 == 0)
                    near("$name ${h.id}", before.getValue(still).at, ShapeHandles.box(now).first { it.id == still }.at)
                assertEquals(name, e.points, now.points)
            }
        }
        val line = ShapeHandles.between(shape(ShapeKind.LINE), 10f, 10f, 110f, 60f)
        val wide = ShapeHandles.resize(line, ShapeHandles.RIGHT, 210f, 0f)
        near("start", ShapePoint(10f, 10f), ShapeHandles.end(wide, 0)); near("end", ShapePoint(210f, 60f), ShapeHandles.end(wide, 1))
    }

    @Test fun aDoubleArrowIsPulledByItsEnds() {
        val e = shape(ShapeKind.DOUBLE_ARROW)
        assertEquals(listOf(0, 1), dots(e).keys.toList())
        val now = drag(e, 1, 10f, 40f)
        near("the other end stays", ShapeHandles.end(e, 0), ShapeHandles.end(now, 0))
        near("the end", ShapePoint(ShapeHandles.end(e, 1).x + 10f, ShapeHandles.end(e, 1).y + 40f), ShapeHandles.end(now, 1))
    }

    @Test fun aSemicirclesDotsAreOnItsLines() {
        val e = shape(ShapeKind.SEMICIRCLE)
        for (h in dots(e).values) assertTrue("${h.id}", lines(e).any { hypot(it.x - h.x, it.y - h.y) < 0.1f } || h.id == ShapeHandles.BOTTOM && h.y == e.cy + e.height / 2)
        val wide = drag(e, ShapeHandles.RIGHT, 30f, 50f)
        assertEquals(e.width + 30f, wide.width, 0.01f); assertEquals(e.height, wide.height, 0f)
    }

    @Test fun roundedCorners() {
        val e = shape(ShapeKind.RECTANGLE)
        val round = drag(e, ShapeHandles.CORNER_RADIUS, 12f, 12f)
        assertEquals(12f, round.cornerRadius, 0.01f)
        assertEquals("never more than half", 45f, drag(e, ShapeHandles.CORNER_RADIUS, 300f, 300f).cornerRadius, 0.01f)
        assertTrue("no line in the corner", lines(round).none { hypot(it.x - 240f, it.y - 155f) < 4f })
        assertEquals(listOf(round), ElementCodec.decode(ElementCodec.encode(listOf(round))))
        assertEquals("scaled along", 24f, (round.placed(0f, 0f, 240f, 180f, 0f) as ShapeElement).cornerRadius, 0.01f)
    }

    @Test fun pulledShapesAreSavedAndReadBack() = everyShape { e, name ->
        for (h in dots(e).values) {
            val now = drag(e, h.id, 7f, 9f)
            assertEquals(name, listOf(now), ElementCodec.decode(ElementCodec.encode(listOf(now))))
        }
    }
}
