package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.canvas.ShapeGuess
import io.github.parthkinkar.openink.canvas.ShapeHandles
import io.github.parthkinkar.openink.canvas.ShapeOutlines
import io.github.parthkinkar.openink.canvas.ShapePoint
import io.github.parthkinkar.openink.model.ShapeElement
import io.github.parthkinkar.openink.model.ShapeKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Shapes made by holding the pen still at the end of a stroke, from strokes as unsteady as a hand's. */
class ShapeGuessTest {
    private val like = ShapeElement("a", 0f, 0f, 1f, 1f, 0f, ShapeKind.ELLIPSE, 0xFF112233.toInt(), 2f, null, lineStyle = "DASHED")

    private fun guess(points: List<ShapePoint>) =
        ShapeGuess.of(FloatArray(points.size) { points[it].x }, FloatArray(points.size) { points[it].y }, points.size, 40f, like)

    /** Drawn by hand: slow waves of [wobble] points, and a corner that's cut a little. */
    private fun hand(seed: Long, points: List<ShapePoint>, wobble: Float = 2f): List<ShapePoint> {
        val r = Random(seed)
        val phase = List(4) { r.nextFloat() * 6.28f }
        val soft = points.indices.map { i -> (maxOf(0, i - 1)..minOf(points.size - 1, i + 1)).map { points[it] }.let { n -> ShapePoint(n.map { it.x }.average().toFloat(), n.map { it.y }.average().toFloat()) } }
        return soft.mapIndexed { i, p ->
            val t = i / points.size.toFloat() * 6.28f
            ShapePoint(
                p.x + wobble * (sin(2 * t + phase[0]) + sin(5 * t + phase[1])) / 2 + (r.nextFloat() - 0.5f) * 0.4f,
                p.y + wobble * (sin(3 * t + phase[2]) + sin(4 * t + phase[3])) / 2 + (r.nextFloat() - 0.5f) * 0.4f,
            )
        }
    }

    /** The way through [corners], a point every 4 points or so. */
    private fun way(vararg corners: Pair<Float, Float>): List<ShapePoint> = corners.toList().zipWithNext().flatMap { (a, b) ->
        val n = (hypot(b.first - a.first, b.second - a.second) / 4).toInt().coerceAtLeast(1)
        (0 until n).map { ShapePoint(a.first + (b.first - a.first) * it / n, a.second + (b.second - a.second) * it / n) }
    } + ShapePoint(corners.last().first, corners.last().second)

    private fun turned(p: List<ShapePoint>, degrees: Float) = (degrees * PI / 180).let { a -> p.map { ShapePoint((it.x * cos(a) - it.y * sin(a)).toFloat(), (it.x * sin(a) + it.y * cos(a)).toFloat()) } }

    private fun round(rx: Float, ry: Float, from: Float, sweep: Float) = (0..100).map { ((from + sweep * it / 100) * PI / 180).let { a -> ShapePoint(300f + rx * cos(a).toFloat(), 200f + ry * sin(a).toFloat()) } }

    @Test fun circlesAndEllipses() {
        for (seed in 1L..20L) for (sweep in listOf(350f, 372f, -340f)) {
            val c = guess(hand(seed, round(60f, 62f, seed * 31f, sweep)))
            assertNotNull("$seed $sweep", c)
            assertEquals("$seed $sweep", ShapeKind.ELLIPSE, c!!.shape)
            assertEquals("a circle", c.width, c.height, 0f); assertEquals(122f, c.width, 8f); assertEquals(300f, c.cx, 5f); assertEquals(200f, c.cy, 5f)
            val e = guess(hand(seed, round(100f, 50f, seed * 31f, sweep)))!!
            assertEquals("$seed $sweep", ShapeKind.ELLIPSE, e.shape); assertEquals(0f, e.rotation, 0f); assertEquals(200f, e.width, 10f); assertEquals(100f, e.height, 10f)
            val s = guess(turned(hand(seed, round(100f, 45f, seed * 31f, sweep)), 30f))!!
            assertEquals("$seed $sweep", ShapeKind.ELLIPSE, s.shape); assertEquals(30f, s.rotation, 6f)
        }
    }

    @Test fun boxes() {
        for (seed in 1L..20L) {
            val r = guess(hand(seed, way(0f to 0f, 160f to 3f, 158f to 90f, 2f to 88f, 1f to 5f)))!!
            assertEquals("$seed", ShapeKind.RECTANGLE, r.shape); assertEquals(0f, r.rotation, 0f); assertEquals(158f, r.width, 7f); assertEquals(87f, r.height, 7f)
            assertEquals("the pen's colour, thickness and line", like.copy(cx = r.cx, cy = r.cy, width = r.width, height = r.height, shape = r.shape), r)
            // The other way round, started in the middle of a side.
            val q = guess(hand(seed, way(50f to 0f, 0f to 0f, 0f to 100f, 104f to 100f, 104f to 0f, 45f to 0f)))!!
            assertEquals("$seed", ShapeKind.RECTANGLE, q.shape); assertEquals("a square", q.width, q.height, 0f); assertEquals(102f, q.width, 6f)
            val t = guess(turned(hand(seed, way(0f to 0f, 160f to 0f, 160f to 80f, 0f to 80f, 0f to 4f)), 25f))!!
            assertEquals("$seed", ShapeKind.RECTANGLE, t.shape); assertEquals(25f, t.rotation, 4f)
            val d = guess(hand(seed, way(0f to -60f, 50f to 0f, 0f to 60f, -50f to 0f, -3f to -57f)))!!
            assertEquals("$seed", ShapeKind.DIAMOND, d.shape); assertEquals(100f, d.width, 9f); assertEquals(120f, d.height, 9f)
        }
    }

    @Test fun trianglesAndOthers() {
        for (seed in 1L..20L) {
            val t = guess(hand(seed, way(60f to 0f, 120f to 100f, 0f to 102f, 58f to 3f)))!!
            assertEquals("$seed", ShapeKind.TRIANGLE, t.shape)
            val (tip, right, left) = ShapeOutlines.nodes(t)
            assertEquals("a level base", right.y, left.y, 0.01f); assertEquals("the tip over its middle", (left.x + right.x) / 2, tip.x, 0.01f)
            assertTrue(tip.y < right.y && right.x > left.x)
            val h = guess(hand(seed, way(*(0..6).map { (it * PI / 3).let { a -> 80f * cos(a).toFloat() to 80f * sin(a).toFloat() } }.toTypedArray()), 1.2f))!!
            assertEquals("$seed", ShapeKind.HEXAGON, h.shape); assertEquals("on a side", 0f, h.rotation, 0f); assertEquals(160f, h.width, 10f)
            val p = guess(hand(seed, way(40f to 0f, 200f to 0f, 160f to 90f, 0f to 90f, 38f to 4f)))!!
            assertEquals("$seed", ShapeKind.POLYGON, p.shape); assertEquals(4, ShapeOutlines.nodes(p).size)
        }
    }

    /** Not closed, or drawn too far round, egg-shaped and shaky: still circles, every time. */
    @Test fun carelessCircles() {
        for (seed in 1L..40L) for (sweep in listOf(315f, 345f, 385f, 410f, -325f, -395f)) {
            val c = guess(hand(seed, round(60f, 68f, seed * 37f, sweep), 4f))
            assertNotNull("$seed $sweep", c)
            assertEquals("$seed $sweep", ShapeKind.ELLIPSE, c!!.shape)
            assertEquals("$seed $sweep: a circle", c.width, c.height, 0f); assertEquals(128f, c.width, 16f)
        }
    }

    /** Six corners at uneven distances, the last side not quite closed: still hexagons, on a side or on a corner. */
    @Test fun carelessHexagons() {
        for (seed in 1L..40L) for (onCorner in listOf(false, true)) {
            val r = Random(seed)
            val corners = (0..5).map { i ->
                val a = (i * 60f + (if (onCorner) 30f else 0f) + (r.nextFloat() - 0.5f) * 12f) * PI / 180
                val d = 80f * (1f + (r.nextFloat() - 0.5f) * 0.14f)
                d * cos(a).toFloat() to d * sin(a).toFloat()
            }
            val end = corners[5].let { (x, y) -> x + (corners[0].first - x) * 0.85f to y + (corners[0].second - y) * 0.85f }
            val h = guess(hand(seed, way(*(corners + end).toTypedArray()), 2.5f))
            assertNotNull("$seed $onCorner", h)
            assertEquals("$seed $onCorner", ShapeKind.HEXAGON, h!!.shape)
            assertEquals("$seed", if (onCorner) 90f else 0f, h.rotation, 0f)
            assertEquals("$seed: even", h.width * 0.866f, h.height, h.width * 0.02f); assertEquals(160f, h.width, 22f)
        }
    }

    @Test fun arrows() {
        for (seed in 1L..20L) {
            val back = guess(hand(seed, way(0f to 0f, 150f to 2f, 125f to -18f, 150f to 2f, 126f to 24f), 1f))!!
            assertEquals("$seed", ShapeKind.ARROW, back.shape)
            val a = ShapeHandles.end(back, 0); val b = ShapeHandles.end(back, 1)
            assertEquals(0f, a.x, 4f); assertEquals(150f, b.x, 5f); assertEquals("level", a.y, b.y, 0.01f)
        }
        assertNull("only half a head", guess(way(0f to 0f, 150f to 0f, 125f to -20f)))
    }

    /** Letters with a loop in them, in one stroke. */
    @Test fun lettersStayLetters() {
        fun arc(cx: Float, cy: Float, rx: Float, ry: Float, from: Float, sweep: Float) = (0..60).map { ((from + sweep * it / 60) * PI / 180).let { a -> ShapePoint(cx + rx * cos(a).toFloat(), cy + ry * sin(a).toFloat()) } }
        val letters = mapOf(
            "e" to way(-45f to 0f, 45f to 0f) + arc(0f, 0f, 45f, 50f, 0f, -310f),
            "a flat e" to way(-40f to 12f, 42f to -12f) + arc(0f, 0f, 45f, 45f, -15f, -290f),
            "a" to arc(0f, 0f, 45f, 45f, -40f, -320f) + way(45f to -40f, 45f to 45f, 60f to 50f),
            "d" to arc(0f, 0f, 45f, 45f, -40f, -320f) + way(45f to -130f, 45f to 45f),
            "b" to way(-45f to -130f, -45f to 45f) + arc(0f, 0f, 45f, 45f, 180f, 350f),
            "p" to way(-45f to -45f, -45f to 130f, -45f to 0f) + arc(0f, 0f, 45f, 45f, 180f, 340f),
            "9" to arc(0f, 0f, 45f, 45f, -30f, -330f) + way(45f to 0f, 40f to 120f),
            "6" to way(30f to -110f, -20f to -70f, -45f to 0f) + arc(0f, 0f, 45f, 45f, 180f, -350f),
            "a spiral" to (0..150).map { (it / 150f).let { t -> ((t * 720f) * PI / 180).let { a -> ShapePoint((10f + 50f * t) * cos(a).toFloat(), (10f + 50f * t) * sin(a).toFloat()) } } },
        )
        val wrong = letters.flatMap { (name, points) -> (1L..20L).mapNotNull { seed -> guess(hand(seed, points, 2f))?.let { "$name: ${it.shape}" } } }
        assertEquals(emptyMap<String, Int>(), wrong.groupingBy { it }.eachCount())
    }

    @Test fun writingStaysWriting() {
        assertNull("small", guess(round(10f, 10f, 0f, 360f)))
        assertNull("an s", guess((0..60).map { ShapePoint(40f * sin(it / 60f * 6.28f), it * 2f) }))
        assertNull("an open c", guess(round(60f, 60f, 40f, 250f)))
        assertNull("two rounds", guess(round(60f, 60f, 0f, 720f)))
        assertNull("an 8", guess((0..100).map { (it / 100f * 6.283f).let { t -> ShapePoint(50f * sin(2 * t), 80f * cos(t)) } }))
        assertNull("a zigzag", guess(way(0f to 0f, 60f to 80f, 100f to 0f, 150f to 80f, 200f to 0f)))
        assertNull("too few points", guess(listOf(ShapePoint(0f, 0f), ShapePoint(100f, 0f), ShapePoint(0f, 100f))))
        assertNull(guess(List(50) { ShapePoint(5f, 5f) }))
        val random = Random(4)
        repeat(300) { guess(List(8 + random.nextInt(80)) { ShapePoint(random.nextFloat() * 200, random.nextFloat() * 200) })?.let { e -> assertTrue(e.width.isFinite() && e.height.isFinite() && abs(e.rotation) <= 180f) } }
    }
}
