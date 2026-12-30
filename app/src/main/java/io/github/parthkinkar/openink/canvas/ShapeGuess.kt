package io.github.parthkinkar.openink.canvas

import io.github.parthkinkar.openink.model.ShapeElement
import io.github.parthkinkar.openink.model.ShapeKind
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Which shape a pen stroke was meant to be, for holding the pen still at its end: circle, ellipse,
 * triangle, rectangle, square, diamond, hexagon, other shapes with up to eight corners, or an arrow. Straight
 * lines are [StraightLines]' business. Plain maths, unit-tested.
 */
object ShapeGuess {

    /**
     * The shape the [n] points show, in their own coordinates and with the look of [like]; null if it's
     * smaller than [minSize] or not clearly one of those.
     */
    fun of(xs: FloatArray, ys: FloatArray, n: Int, minSize: Float, like: ShapeElement): ShapeElement? {
        if (n < 8 || (0 until n).any { !xs[it].isFinite() || !ys[it].isFinite() }) return null
        val path = evenly(List(n) { ShapePoint(xs[it], ys[it]) }, SAMPLES)
        if (path.size < SAMPLES) return null
        val size = max(path.maxOf { it.x } - path.minOf { it.x }, path.maxOf { it.y } - path.minOf { it.y })
        if (size < minSize * LEAST_ROUND) return null
        val loop = loop(path) ?: return if (size < minSize) null else arrow(path, minSize, like)
        return closed(loop, like)
    }

    private const val SAMPLES = 128

    /** Closed shapes may be this much smaller than lines and arrows. */
    private const val LEAST_ROUND = 0.7f

    // ---- Closed shapes ----------------------------------------------------------------------------

    /**
     * What a closed line was meant to be. Two things tell: how far it is all in all from a circle and
     * from even shapes with three to six corners ([Look], which a stretched or wobbly shape doesn't
     * mislead), and the corners that can be seen in it. Circles and hexagons are the easiest to miss
     * by hand and to take for each other, so either is taken when it's closest, however uneven it is.
     */
    private fun closed(loop: List<ShapePoint>, like: ShapeElement): ShapeElement? {
        val size = diagonal(loop)
        val look = look(loop)
        val seen = corners(loop, size)?.takeIf { it.points.size in 3..8 && it.bend < MOST_BEND && it.error < 0.04f * size }
        val count = seen?.points?.size ?: 0
        val clean = seen != null && seen.error < 0.022f * size
        // Three or four clear corners: nothing else looks like that.
        if (seen != null && clean && count <= 4) return polygon(seen.points, like)
        if (look != null) {
            val six = look.even(6)
            val five = look.even(5)
            val fewer = min(look.even(3).error, look.even(4).error)
            // Five clear corners that aren't even: a house, say.
            val uneven = clean && count == 5 && min(look.round, min(five.error, six.error)) > 0.045f
            // Corners speak for a hexagon, also if one was missed or is too many.
            val hexagon = six.error * if (count in 5..7) 0.8f else 1.05f
            val pentagon = five.error * if (count == 5) 0.9f else 1.15f
            val most = if (count == 6) 0.1f else 0.07f
            if (!uneven && hexagon < min(look.round, min(fewer, pentagon)) && six.error < most) return hexagon(look, six, like)
            // Seven and eight corners are nearly a circle: only when they are really there.
            val many = clean && count >= 7 && look.even(count).error < 0.6f * look.round
            if (!uneven && !many && look.round < min(fewer, pentagon) && look.round < MOST_OFF) ellipse(loop, size, like)?.let { return it }
            if (seen == null) {
                val best = listOf(look.even(3), look.even(4), five).minBy { it.error }
                if (best.error < 0.06f && best.error < look.round) return polygon(look.corners(best), like)
            }
        }
        if (seen != null) return polygon(seen.points, like)
        return ellipse(loop, size, like)
    }

    /** How uneven a circle may be, as a share of its radius (on average). */
    private const val MOST_OFF = 0.1f

    /** An even shape laid over a line: with [count] corners, one of them at [first] degrees, [radius] from the middle; [error] as in [Look.round]. */
    private class Even(val count: Int, val first: Float, val radius: Float, val error: Float)

    /**
     * A closed line seen without its stretch: moved and stretched so that it's equally wide all ways.
     * Then every ellipse is a circle, every triangle an even one and every parallelogram a square.
     * [c] is its middle on the page and [xx], [xy], [yy] the stretch that leads back there;
     * [major] and [minor] are the longest and shortest stretch, [tilt] the longest one's direction.
     */
    private class Look(
        private val angles: FloatArray, private val radii: FloatArray,
        val c: ShapePoint, private val xx: Float, private val xy: Float, private val yy: Float,
        val major: Float, val minor: Float, val tilt: Float,
    ) {
        private val mean = radii.average().toFloat()

        /** How far it is from a circle on average, as a share of the radius. */
        val round = radii.map { abs(it - mean) }.average().toFloat() / mean

        private val found = HashMap<Int, Even>()

        /** The even shape with [count] corners that fits best, whichever way it's turned. */
        fun even(count: Int): Even = found.getOrPut(count) {
            val step = 360f / count
            var best = Even(count, 0f, mean, Float.MAX_VALUE)
            val sides = FloatArray(radii.size)
            for (turn in 0 until TURNS) {
                val first = step * turn / TURNS
                for (i in radii.indices) {
                    val x = ((angles[i] - first) % step + step) % step - step / 2
                    sides[i] = 1f / cos(x * PI / 180).toFloat()
                }
                val scale = mean / sides.average().toFloat()
                var off = 0f
                for (i in radii.indices) off += abs(radii[i] - scale * sides[i])
                val error = off / radii.size / mean
                if (error < best.error) best = Even(count, first, scale / cos(step / 2 * PI / 180).toFloat(), error)
            }
            best
        }

        /** The corners of [e] on the page. */
        fun corners(e: Even): List<ShapePoint> = List(e.count) { i ->
            val a = (e.first + i * 360f / e.count) * PI / 180
            val x = e.radius * cos(a).toFloat()
            val y = e.radius * sin(a).toFloat()
            ShapePoint(c.x + xx * x + xy * y, c.y + xy * x + yy * y)
        }

        private companion object { const val TURNS = 60 }
    }

    private fun look(loop: List<ShapePoint>): Look? {
        // The middle and spread of the area inside, which wobbles and corners hardly change.
        val m = middle(loop.dropLast(1))
        var area = 0.0
        var sx = 0.0; var sy = 0.0
        var sxx = 0.0; var syy = 0.0; var sxy = 0.0
        for ((p, q) in loop.zipWithNext()) {
            val ax = (p.x - m.x).toDouble(); val ay = (p.y - m.y).toDouble()
            val bx = (q.x - m.x).toDouble(); val by = (q.y - m.y).toDouble()
            val cross = ax * by - bx * ay
            area += cross / 2
            sx += (ax + bx) * cross / 6; sy += (ay + by) * cross / 6
            sxx += (ax * ax + ax * bx + bx * bx) * cross / 12
            syy += (ay * ay + ay * by + by * by) * cross / 12
            sxy += (ax * by + 2 * ax * ay + 2 * bx * by + bx * ay) * cross / 24
        }
        if (area <= 0.0) return null
        val cx = sx / area; val cy = sy / area
        val vxx = sxx / area - cx * cx; val vyy = syy / area - cy * cy; val vxy = sxy / area - cx * cy
        val half = (vxx + vyy) / 2
        val apart = hypot((vxx - vyy) / 2, vxy)
        if (half - apart <= 0.0025 * (half + apart)) return null // next to flat
        // A circle's radius is twice its spread.
        val major = 2 * sqrt(half + apart)
        val minor = 2 * sqrt(half - apart)
        val tilt = 0.5 * atan2(2 * vxy, vxx - vyy)
        val u = cos(tilt); val v = sin(tilt)
        val flat = loop.map {
            val x = it.x - m.x - cx; val y = it.y - m.y - cy
            val along = (x * u + y * v) / major; val across = (y * u - x * v) / minor
            ShapePoint((along * u - across * v).toFloat(), (along * v + across * u).toFloat())
        }
        val even = evenly(flat, SAMPLES)
        if (even.size < SAMPLES) return null
        val points = even.dropLast(1)
        return Look(
            FloatArray(points.size) { Math.toDegrees(atan2(points[it].y, points[it].x).toDouble()).toFloat() },
            FloatArray(points.size) { hypot(points[it].x, points[it].y) },
            ShapePoint((m.x + cx).toFloat(), (m.y + cy).toFloat()),
            (major * u * u + minor * v * v).toFloat(), ((major - minor) * u * v).toFloat(), (major * v * v + minor * u * u).toFloat(),
            major.toFloat(), minor.toFloat(), Math.toDegrees(tilt).toFloat(),
        )
    }

    /** A hexagon standing on a side or on a corner, whichever is nearer. An even one, unless it was clearly drawn wide or tall. */
    private fun hexagon(look: Look, six: Even, like: ShapeElement): ShapeElement {
        val onCorner = abs(within(six.first * 6) / 6) > 15f
        val high = sqrt(3f) * six.radius
        if (look.minor > 0.76f * look.major) {
            val by = sqrt(look.major * look.minor)
            return like.copy(
                cx = look.c.x, cy = look.c.y, width = 2 * six.radius * by, height = high * by,
                rotation = if (onCorner) 90f else 0f, shape = ShapeKind.HEXAGON, points = emptyList(),
            )
        }
        val upright = abs(look.tilt) > 45f
        val lean = if (upright) 90f - abs(look.tilt) else abs(look.tilt)
        // Wide and slanting: its corners as they are.
        if (lean > 15f) return nodes(ShapeKind.POLYGON, level(look.corners(six)), like)
        val across = if (upright) look.minor else look.major
        val down = if (upright) look.major else look.minor
        return like.copy(
            cx = look.c.x, cy = look.c.y,
            width = 2 * six.radius * if (onCorner) down else across, height = high * if (onCorner) across else down,
            rotation = if (onCorner) 90f else 0f, shape = ShapeKind.HEXAGON, points = emptyList(),
        )
    }

    /** The part of [path] that goes once round, without the ends sticking out past where they meet; null if it doesn't close. */
    private fun loop(path: List<ShapePoint>): List<ShapePoint>? {
        val n = path.size
        var from = 0
        var to = n - 1
        var gap = Float.MAX_VALUE
        // Not cut off more than needed: cutting costs a little.
        for (i in 0 until n / 5) for (j in n - 1 downTo n - n / 5) {
            val d = dist(path[i], path[j]) + 0.02f * (i + n - 1 - j) * dist(path[0], path[1])
            if (d < gap) { gap = d; from = i; to = j }
        }
        val out = path.subList(from, to + 1)
        // The more is cut off, the closer the rest has to meet: an e's bar isn't a circle's loose end.
        val cut = (from + n - 1 - to) / (n - 1f)
        if (gap > (0.34f - 1.6f * cut).coerceAtLeast(0.1f) * diagonal(out)) return null
        val c = ShapePoint(out.map { it.x }.average().toFloat(), out.map { it.y }.average().toFloat())
        val turned = out.zipWithNext { a, b -> turn(a.x - c.x, a.y - c.y, b.x - c.x, b.y - c.y) }.sum()
        if (abs(turned) !in 280f..450f) return null
        // Clockwise as seen on the page.
        return evenly(if (turned > 0) out + out[0] else (out + out[0]).asReversed(), SAMPLES)
    }

    /** [bend]: how much the sides bend outwards in all, in degrees; [error]: how far the drawn points are from them. */
    private class Corners(val points: List<ShapePoint>, val bend: Float, val error: Float)

    private fun corners(loop: List<ShapePoint>, size: Float): Corners? {
        val n = loop.size - 1 // the last point is the first again
        val c = ShapePoint((0 until n).map { loop[it].x }.average().toFloat(), (0 until n).map { loop[it].y }.average().toFloat())
        val a = (0 until n).maxBy { dist(loop[it], c) }
        val b = (0 until n).maxBy { dist(loop[it], loop[a]) }
        val at = sortedSetOf(a, b)
        fun split(from: Int, to: Int) {
            if (to - from < 2) return
            val p = loop[from % n]
            val q = loop[to % n]
            val far = (from + 1 until to).maxBy { offLine(loop[it % n], p, q) }
            if (offLine(loop[far % n], p, q) > 0.045f * size) { at += far % n; split(from, far); split(far, to) }
        }
        split(min(a, b), max(a, b))
        split(max(a, b), min(a, b) + n)
        // A round corner can leave two marks; a side can have one in its middle.
        var marks = at.toList()
        while (marks.size > 3) {
            val k = marks.size
            val short = marks.indices.minBy { dist(loop[marks[it]], loop[marks[(it + 1) % k]]) }
            if (dist(loop[marks[short]], loop[marks[(short + 1) % k]]) >= 0.13f * size) break
            val next = marks[(short + 1) % k]
            val middle = (marks[short] + (next - marks[short] + n) % n / 2) % n
            marks = (marks.filterIndexed { i, _ -> i != short && i != (short + 1) % k } + middle).sorted()
        }
        while (marks.size > 3) {
            val k = marks.size
            val flat = marks.indices.minBy { abs(turnAt(loop[marks[(it + k - 1) % k]], loop[marks[it]], loop[marks[(it + 1) % k]])) }
            if (abs(turnAt(loop[marks[(flat + k - 1) % k]], loop[marks[flat]], loop[marks[(flat + 1) % k]])) >= 24f) break
            marks = marks.filterIndexed { i, _ -> i != flat }
        }
        if (marks.size < 3) return null
        // Each side is the line that fits the middle of what was drawn best; the corners are where those meet.
        var bend = 0f
        val sides = marks.indices.map { i ->
            val from = marks[i]
            val length = (marks[(i + 1) % marks.size] - from + n) % n
            val cut = max(1, length * 15 / 100)
            val side = (from + cut..from + length - cut).map { loop[it % n] }
            if (side.size < 2) return null
            if (side.size >= 5) {
                val m = side[side.size / 2]
                bend += turnAt(side.first(), m, side.last())
            }
            lineThrough(side)
        }
        val points = marks.indices.map { i ->
            val was = loop[marks[i]]
            meet(sides[(i + sides.size - 1) % sides.size], sides[i])?.takeIf { dist(it, was) < 0.12f * size } ?: was
        }
        val k = points.size
        if (points.indices.any { turnAt(points[(it + k - 1) % k], points[it], points[(it + 1) % k]) < 15f }) return null // not bulging everywhere
        val error = (0 until n).map { i -> points.indices.minOf { s -> toSegment(loop[i], points[s], points[(s + 1) % k]) } }.average().toFloat()
        return Corners(points, bend, error)
    }

    /** All sides of a circle together bend about this much more. */
    private const val MOST_BEND = 75f

    private fun polygon(p: List<ShapePoint>, like: ShapeElement): ShapeElement? = when (p.size) {
        3 -> triangle(p, like)
        4 -> diamond(p, like) ?: rectangle(p, like) ?: nodes(ShapeKind.POLYGON, level(p), like)
        else -> nodes(ShapeKind.POLYGON, regular(p) ?: level(p), like)
    }

    private fun nodes(kind: ShapeKind, p: List<ShapePoint>, like: ShapeElement): ShapeElement {
        val f = ShapeOutlines.fit(kind, p)
        return like.copy(cx = f.cx, cy = f.cy, width = f.width, height = f.height, rotation = 0f, shape = kind, points = f.points)
    }

    private fun triangle(p: List<ShapePoint>, like: ShapeElement): ShapeElement {
        val q = level(p).toMutableList()
        // On a level side the third corner is exactly over the middle if it's nearly so.
        for (i in 0..2) {
            val a = q[i]; val b = q[(i + 1) % 3]; val tip = (i + 2) % 3
            if (a.y == b.y && abs(q[tip].x - (a.x + b.x) / 2) < 0.08f * abs(b.x - a.x)) q[tip] = ShapePoint((a.x + b.x) / 2, q[tip].y)
            if (a.x == b.x && abs(q[tip].y - (a.y + b.y) / 2) < 0.08f * abs(b.y - a.y)) q[tip] = ShapePoint(q[tip].x, (a.y + b.y) / 2)
        }
        // The kind's order: the topmost corner first, then clockwise.
        val top = q.indices.minBy { q[it].y }
        return nodes(ShapeKind.TRIANGLE, List(3) { q[(top + it) % 3] }, like)
    }

    private fun rectangle(p: List<ShapePoint>, like: ShapeElement): ShapeElement? {
        if (p.indices.any { abs(turnAt(p[(it + 3) % 4], p[it], p[(it + 1) % 4]) - 90f) > 17f }) return null
        val sides = List(4) { dist(p[it], p[(it + 1) % 4]) }
        var w = (sides[0] + sides[2]) / 2
        var h = (sides[1] + sides[3]) / 2
        // The first side's direction, asking all four.
        var x = 0f
        var y = 0f
        for (i in 0..3) {
            val dx = p[(i + 1) % 4].x - p[i].x
            val dy = p[(i + 1) % 4].y - p[i].y
            val (ax, ay) = when (i) { 0 -> dx to dy; 1 -> dy to -dx; 2 -> -dx to -dy; else -> -dy to dx }
            x += ax; y += ay
        }
        var degrees = Math.toDegrees(atan2(y, x).toDouble()).toFloat()
        while (degrees > 45f) { degrees -= 90f; w = h.also { h = w } }
        while (degrees <= -45f) { degrees += 90f; w = h.also { h = w } }
        if (abs(w - h) < 0.1f * max(w, h)) { w = (w + h) / 2; h = w }
        val c = middle(p)
        return like.copy(cx = c.x, cy = c.y, width = w, height = h, rotation = if (abs(degrees) < 8f) 0f else degrees, shape = ShapeKind.RECTANGLE, points = emptyList())
    }

    /** Four corners straight above and beside each other. */
    private fun diamond(p: List<ShapePoint>, like: ShapeElement): ShapeElement? {
        val top = p.indices.minBy { p[it].y }
        val (t, r, b, l) = List(4) { p[(top + it) % 4] }
        var w = r.x - l.x
        var h = b.y - t.y
        if (w <= 0f || h <= 0f || abs(r.y - l.y) > 0.17f * w || abs(t.x - b.x) > 0.17f * h) return null
        val c = ShapePoint((l.x + r.x) / 2, (t.y + b.y) / 2)
        if (abs((l.y + r.y) / 2 - c.y) > 0.1f * h || abs((t.x + b.x) / 2 - c.x) > 0.1f * w) return null
        if (abs(w - h) < 0.1f * max(w, h)) { w = (w + h) / 2; h = w }
        return like.copy(cx = c.x, cy = c.y, width = w, height = h, rotation = 0f, shape = ShapeKind.DIAMOND, points = emptyList())
    }

    /** Sides that are nearly level or upright become exactly that. */
    private fun level(p: List<ShapePoint>): List<ShapePoint> {
        val q = p.toMutableList()
        for (i in q.indices) {
            val j = (i + 1) % q.size
            val dx = abs(q[j].x - q[i].x)
            val dy = abs(q[j].y - q[i].y)
            if (dy < dx * NEARLY) { val y = (q[i].y + q[j].y) / 2; q[i] = ShapePoint(q[i].x, y); q[j] = ShapePoint(q[j].x, y) }
            else if (dx < dy * NEARLY) { val x = (q[i].x + q[j].x) / 2; q[i] = ShapePoint(x, q[i].y); q[j] = ShapePoint(x, q[j].y) }
        }
        return q
    }

    /** Tangent of about 7 degrees. */
    private const val NEARLY = 0.12f

    /** Corners at even distances round a circle, if they're nearly so; null if they aren't. */
    private fun regular(p: List<ShapePoint>): List<ShapePoint>? {
        val k = p.size
        val c = middle(p)
        val r = p.map { dist(it, c) }.average().toFloat()
        if (p.any { abs(dist(it, c) - r) > 0.14f * r }) return null
        val step = 360f / k
        val first = Math.toDegrees(atan2(p[0].y - c.y, p[0].x - c.x).toDouble()).toFloat()
        val off = p.indices.map { i -> within(Math.toDegrees(atan2(p[i].y - c.y, p[i].x - c.x).toDouble()).toFloat() - first - i * step) }
        if (off.max() - off.min() > 0.4f * step) return null
        var start = first + off.average().toFloat()
        // Standing on a side, or with a corner straight up, if it nearly is.
        for (level in listOf(90f - step / 2, -90f)) {
            val by = ((start - level) % step + step) % step
            val away = if (by > step / 2) by - step else by
            if (abs(away) < 7f) { start -= away; break }
        }
        return List(k) { i -> ((start + i * step) * PI / 180).let { ShapePoint(c.x + r * cos(it).toFloat(), c.y + r * sin(it).toFloat()) } }
    }

    // ---- Circles and ellipses ---------------------------------------------------------------------

    private fun ellipse(loop: List<ShapePoint>, size: Float, like: ShapeElement): ShapeElement? {
        val p = loop.dropLast(1)
        val m = middle(p)
        val xx = p.sumOf { ((it.x - m.x) * (it.x - m.x)).toDouble() }
        val yy = p.sumOf { ((it.y - m.y) * (it.y - m.y)).toDouble() }
        val xy = p.sumOf { ((it.x - m.x) * (it.y - m.y)).toDouble() }
        var degrees = Math.toDegrees(0.5 * atan2(2 * xy, xx - yy)).toFloat() // of the longer axis
        fun fit(degrees: Float): ShapeElement {
            val u = ShapePoint(cos(degrees * PI / 180).toFloat(), sin(degrees * PI / 180).toFloat())
            val along = p.map { (it.x - m.x) * u.x + (it.y - m.y) * u.y }
            val across = p.map { (it.y - m.y) * u.x - (it.x - m.x) * u.y }
            val a = (along.max() + along.min()) / 2
            val b = (across.max() + across.min()) / 2
            return like.copy(
                cx = m.x + a * u.x - b * u.y, cy = m.y + a * u.y + b * u.x,
                width = along.max() - along.min(), height = across.max() - across.min(), rotation = degrees, shape = ShapeKind.ELLIPSE, points = emptyList(),
            )
        }
        var e = fit(degrees)
        if (e.height <= 0f || e.height < 0.12f * e.width) return null
        if (min(e.width, e.height) > 0.78f * max(e.width, e.height)) {
            e = fit(0f)
            val d = (e.width + e.height) / 2
            e = e.copy(width = d, height = d)
        } else {
            if (degrees > 45f) degrees -= 90f else if (degrees <= -45f) degrees += 90f
            e = fit(if (abs(degrees) < 9f) 0f else degrees)
        }
        val a = -e.rotation * PI / 180
        val error = p.map {
            val x = ((it.x - e.cx) * cos(a) - (it.y - e.cy) * sin(a)).toFloat()
            val y = ((it.x - e.cx) * sin(a) + (it.y - e.cy) * cos(a)).toFloat()
            val out = hypot(x / (e.width / 2), y / (e.height / 2))
            if (out < 0.01f) size else abs(out - 1) / out * hypot(x, y)
        }.average().toFloat()
        return e.takeIf { error < 0.05f * size }
    }

    // ---- Arrows -----------------------------------------------------------------------------------

    /** A line and, without lifting the pen, its head: down one side, back to the tip, down the other. */
    private fun arrow(path: List<ShapePoint>, minSize: Float, like: ShapeElement): ShapeElement? {
        val size = diagonal(path)
        val at = sortedSetOf(0, path.size - 1)
        fun split(from: Int, to: Int) {
            if (to - from < 2) return
            val far = (from + 1 until to).maxBy { toSegment(path[it], path[from], path[to]) }
            if (toSegment(path[far], path[from], path[to]) > 0.045f * size) { at += far; split(from, far); split(far, to) }
        }
        split(0, path.size - 1)
        val v = at.map { path[it] }
        if (v.size !in 4..5) return null
        val tail = v[0]
        val tip = v[1]
        val length = dist(tail, tip)
        if (length < minSize) return null
        if (v.size == 5 && dist(v[3], tip) > 0.17f * length) return null
        fun side(end: ShapePoint): Float? {
            if (dist(end, tip) !in 0.07f * length..0.6f * length) return null
            return turn(tail.x - tip.x, tail.y - tip.y, end.x - tip.x, end.y - tip.y).takeIf { abs(it) in 10f..80f }
        }
        val a = side(v[2]) ?: return null
        val b = side(v.last()) ?: return null
        if (a * b > 0f) return null
        val end = StraightLines.snapEnd(tail.x, tail.y, tip.x, tip.y, StraightLines.HOLD_SNAP_DEGREES)
        return ShapeHandles.between(like.copy(shape = ShapeKind.ARROW, points = emptyList(), height = max(like.strokeWidth * 8, 12f)), tail.x, tail.y, end.first, end.second)
    }

    // ---- Points and lines -------------------------------------------------------------------------

    private fun dist(a: ShapePoint, b: ShapePoint) = hypot(b.x - a.x, b.y - a.y)

    private fun middle(p: List<ShapePoint>) = ShapePoint(p.map { it.x }.average().toFloat(), p.map { it.y }.average().toFloat())

    private fun diagonal(p: List<ShapePoint>) = hypot(p.maxOf { it.x } - p.minOf { it.x }, p.maxOf { it.y } - p.minOf { it.y })

    /** Between -180 and 180. */
    private fun within(degrees: Float) = ((degrees + 180f) % 360f + 360f) % 360f - 180f

    /** From one direction to another, in degrees clockwise. */
    private fun turn(ax: Float, ay: Float, bx: Float, by: Float) =
        Math.toDegrees(atan2((ax * by - ay * bx).toDouble(), (ax * bx + ay * by).toDouble())).toFloat()

    /** How much the way from [a] to [b] to [c] turns at [b]. */
    private fun turnAt(a: ShapePoint, b: ShapePoint, c: ShapePoint) = turn(b.x - a.x, b.y - a.y, c.x - b.x, c.y - b.y)

    private fun offLine(p: ShapePoint, a: ShapePoint, b: ShapePoint): Float {
        val d = dist(a, b)
        return if (d < 0.001f) dist(p, a) else abs((p.x - a.x) * (b.y - a.y) - (p.y - a.y) * (b.x - a.x)) / d
    }

    private fun toSegment(p: ShapePoint, a: ShapePoint, b: ShapePoint): Float {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val t = if (dx == 0f && dy == 0f) 0f else (((p.x - a.x) * dx + (p.y - a.y) * dy) / (dx * dx + dy * dy)).coerceIn(0f, 1f)
        return hypot(p.x - a.x - dx * t, p.y - a.y - dy * t)
    }

    /** A line: a point on it and its direction. */
    private class Way(val x: Float, val y: Float, val dx: Float, val dy: Float)

    private fun lineThrough(p: List<ShapePoint>): Way {
        val m = middle(p)
        val xx = p.sumOf { ((it.x - m.x) * (it.x - m.x)).toDouble() }
        val yy = p.sumOf { ((it.y - m.y) * (it.y - m.y)).toDouble() }
        val xy = p.sumOf { ((it.x - m.x) * (it.y - m.y)).toDouble() }
        val a = 0.5 * atan2(2 * xy, xx - yy)
        return Way(m.x, m.y, cos(a).toFloat(), sin(a).toFloat())
    }

    private fun meet(a: Way, b: Way): ShapePoint? {
        val cross = a.dx * b.dy - a.dy * b.dx
        if (abs(cross) < 0.17f) return null
        val t = ((b.x - a.x) * b.dy - (b.y - a.y) * b.dx) / cross
        return ShapePoint(a.x + a.dx * t, a.y + a.dy * t)
    }

    /** [path] as [count] points at even distances; fewer if it has no length. */
    private fun evenly(path: List<ShapePoint>, count: Int): List<ShapePoint> {
        val step = path.zipWithNext(::dist).sum() / (count - 1)
        if (step <= 0f) return path.take(1)
        val out = ArrayList<ShapePoint>(count)
        out += path[0]
        var need = step
        for ((a, b) in path.zipWithNext()) {
            val d = dist(a, b)
            var at = need
            while (at <= d && out.size < count) {
                out += ShapePoint(a.x + (b.x - a.x) * at / d, a.y + (b.y - a.y) * at / d)
                at += step
            }
            need = at - d
        }
        while (out.size < count) out += path.last()
        return out
    }
}
