package io.github.parthkinkar.openink.canvas

import io.github.parthkinkar.openink.model.ShapeElement
import io.github.parthkinkar.openink.model.ShapeKind
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** A dot to pull a shape by, at ([x], [y]) in the coordinates the shape is placed in. [axis] = the only way it goes, or null. */
class ShapeHandle(val id: Int, val x: Float, val y: Float, val axis: ShapePoint? = null)

/**
 * The dots of a placed shape and what pulling one does. All of it plain geometry: a shape and a point
 * go in, the changed shape comes out. [of] has the kind's own dots (corners, tips of rays, a wave's
 * ends and height…), [box] the eight round the frame.
 */
object ShapeHandles {
    // The frame's dots, clockwise from the top left; some kinds use a few of them among their own.
    const val TOP_LEFT = 100
    const val TOP = 101
    const val TOP_RIGHT = 102
    const val RIGHT = 103
    const val BOTTOM_RIGHT = 104
    const val BOTTOM = 105
    const val BOTTOM_LEFT = 106
    const val LEFT = 107
    private val FRAME = TOP_LEFT..LEFT

    // A wave's own dots.
    const val WAVE_START = 0
    const val WAVE_END = 1
    const val WAVE_HEIGHT = 2
    const val WAVE_PERIOD = 3

    /** The dot inside a rectangle's corner. */
    const val CORNER_RADIUS = 0

    /** Smallest size of a shape while it's pulled, in points. */
    const val MIN_SIZE = 4f

    private val WAVES = setOf(ShapeKind.SINE, ShapeKind.COSINE)
    private val AXES = setOf(ShapeKind.AXES, ShapeKind.AXES_2D)
    private val GRAPHS = setOf(ShapeKind.PARABOLA, ShapeKind.CUBIC)
    private val BUBBLES = setOf(ShapeKind.SPEECH_BOX, ShapeKind.SPEECH_BUBBLE, ShapeKind.THOUGHT)
    /** Lines from one end to the other: their box is only as high as their arrow. */
    val STRAIGHT = setOf(ShapeKind.LINE, ShapeKind.ARROW, ShapeKind.DOUBLE_ARROW)
    /** Kinds that snap to be as wide as high. */
    val SQUARABLE = setOf(
        ShapeKind.RECTANGLE, ShapeKind.ELLIPSE, ShapeKind.TRIANGLE, ShapeKind.DIAMOND, ShapeKind.HEXAGON, ShapeKind.PIE, ShapeKind.ARC,
        ShapeKind.STAR, ShapeKind.HEART, ShapeKind.SPHERE, ShapeKind.HEMISPHERES, ShapeKind.CUBOID, ShapeKind.PYRAMID, ShapeKind.PRISM,
        ShapeKind.CONE, ShapeKind.CYLINDER, ShapeKind.PARALLELOGRAM, ShapeKind.TRAPEZOID,
    )

    fun isWave(e: ShapeElement) = e.shape in WAVES
    fun isAxes(e: ShapeElement) = e.shape in AXES

    // ---- Between the shape's own box and where it's placed ------------------------------------

    /** A point of the shape's own box, placed. */
    fun placed(e: ShapeElement, x: Float, y: Float): ShapePoint {
        val a = e.rotation * PI / 180
        val c = cos(a).toFloat()
        val s = sin(a).toFloat()
        val mx = if (e.mirrored) -x else x
        return ShapePoint(e.cx + mx * c - y * s, e.cy + mx * s + y * c)
    }

    /** A placed point in the shape's own box. */
    fun own(e: ShapeElement, x: Float, y: Float): ShapePoint {
        val a = -e.rotation * PI / 180
        val c = cos(a).toFloat()
        val s = sin(a).toFloat()
        val dx = x - e.cx
        val dy = y - e.cy
        val mx = dx * c - dy * s
        return ShapePoint(if (e.mirrored) -mx else mx, dx * s + dy * c)
    }

    private fun direction(e: ShapeElement, x: Float, y: Float): ShapePoint {
        val p = placed(e, x, y)
        val l = hypot(p.x - e.cx, p.y - e.cy).coerceAtLeast(0.0001f)
        return ShapePoint((p.x - e.cx) / l, (p.y - e.cy) / l)
    }

    /** [e] with its own box now reaching from ([l], [t]) to ([r], [b]) of the old one. */
    private fun ShapeElement.boxed(l: Float, t: Float, r: Float, b: Float, points: List<Float> = this.points): ShapeElement {
        val at = placed(this, (l + r) / 2, (t + b) / 2)
        return copy(cx = at.x, cy = at.y, width = r - l, height = b - t, points = points)
    }

    /** [e] through these [nodes] of its old box. */
    private fun ShapeElement.through(nodes: List<ShapePoint>): ShapeElement {
        if (nodes.any { !it.x.isFinite() || !it.y.isFinite() }) return this
        val f = ShapeOutlines.fit(shape, nodes)
        val at = placed(this, f.cx, f.cy)
        return copy(cx = at.x, cy = at.y, width = f.width, height = f.height, points = f.points)
    }

    // ---- The kind's own dots --------------------------------------------------------------------

    /**
     * The dots of [e]. [grab] is about a finger's width in points: dots that would lie on top of each
     * other are kept so far apart.
     */
    fun of(e: ShapeElement, grab: Float): List<ShapeHandle> {
        val hw = e.width / 2
        val hh = e.height / 2
        fun dot(id: Int, x: Float, y: Float, ax: Float = 0f, ay: Float = 0f): ShapeHandle {
            val p = placed(e, x, y)
            return ShapeHandle(id, p.x, p.y, if (ax == 0f && ay == 0f) null else direction(e, ax, ay))
        }
        fun side(id: Int) = when (id) {
            LEFT -> dot(id, -hw, 0f, 1f, 0f)
            RIGHT -> dot(id, hw, 0f, 1f, 0f)
            TOP -> dot(id, 0f, -hh, 0f, 1f)
            else -> dot(id, 0f, hh, 0f, 1f)
        }
        val sides = listOf(LEFT, TOP, RIGHT, BOTTOM)
        val own = ShapeOutlines.numbers(e.shape, hw, hh, e.points)
        val nodes = ShapeOutlines.nodes(e)
        return when (e.shape) {
            in STRAIGHT -> listOf(dot(0, -hw, 0f), dot(1, hw, 0f))
            ShapeKind.RECTANGLE -> {
                val at = (radiusInset(grab) + e.cornerRadius.coerceIn(0f, minOf(hw, hh))).coerceAtMost(minOf(hw, hh))
                box(e) + dot(CORNER_RADIUS, -hw + at, -hh + at)
            }
            ShapeKind.SINE, ShapeKind.COSINE -> listOf(
                dot(WAVE_START, -hw, 0f, 1f, 0f), dot(WAVE_END, hw, 0f, 1f, 0f), dot(WAVE_HEIGHT, -hw, -hh, 0f, 1f),
                dot(WAVE_PERIOD, -hw + e.width / own[1] / 4, 0f, 1f, 0f),
            )
            ShapeKind.AXES, ShapeKind.AXES_2D -> nodes.drop(1).mapIndexedNotNull { i, tip ->
                val id = i + 1
                val ray = ray(e, nodes, id)
                val length = hypot(tip.x - nodes[0].x, tip.y - nodes[0].y)
                // A ray of no length can still be pulled out: its dot waits beside the origin.
                val at = if (length < NO_RAY) grab else length
                dot(id, nodes[0].x + ray.x * at, nodes[0].y + ray.y * at, if (isFree(e, id)) 0f else ray.x, if (isFree(e, id)) 0f else ray.y)
            }
            ShapeKind.PARABOLA, ShapeKind.CUBIC -> {
                val x = nodes[1].x + (nodes[2].x - nodes[1].x) * BEND_AT
                listOf(dot(0, nodes[0].x, nodes[0].y), dot(1, x, ShapeOutlines.graphAt(e.shape, nodes, x), 0f, 1f), dot(2, nodes[2].x, nodes[2].y))
            }
            ShapeKind.PIE, ShapeKind.ARC -> own.mapIndexed { i, a -> dot(i, hw * cos(a * PI / 180).toFloat(), hh * sin(a * PI / 180).toFloat()) }
            ShapeKind.STAR -> ShapeOutlines.of(e.copy(mirrored = false)).first().parts[0].last().let { listOf(dot(0, it.x, it.y)) } + sides.map(::side)
            ShapeKind.BLOCK_ARROW -> listOf(dot(0, own[0] * hw, -own[1] * hh), side(LEFT), side(RIGHT), side(BOTTOM))
            ShapeKind.SPHERE -> listOf(dot(0, 0f, own[0] * hh, 0f, 1f)) + sides.map(::side)
            ShapeKind.HEMISPHERES -> listOf(dot(0, 0f, 0.08f * hh + own[0] * hh * 0.8f, 0f, 1f)) + sides.map(::side)
            ShapeKind.CYLINDER -> listOf(dot(0, 0f, -hh + 2 * own[0] * hh, 0f, 1f)) + sides.map(::side)
            ShapeKind.CONE -> listOf(dot(0, 0f, hh - 2 * own[0] * hh, 0f, 1f), dot(1, own[1] * hw, -hh), side(LEFT), side(RIGHT), side(BOTTOM))
            ShapeKind.CUBOID -> listOf(dot(0, hw - own[0] * hw, -hh + own[1] * hh), side(LEFT), side(RIGHT), side(BOTTOM), side(TOP))
            ShapeKind.PRISM -> listOf(dot(0, own[0] * hw, -hh), dot(1, -hw, own[1] * hh, 0f, 1f), side(RIGHT), side(BOTTOM))
            ShapeKind.BRACE -> listOf(dot(0, -hw, own[0] * hh), dot(TOP, hw, -hh, 0f, 1f), dot(BOTTOM, hw, hh, 0f, 1f))
            ShapeKind.SEMICIRCLE -> listOf(dot(LEFT, -hw, hh, 1f, 0f), side(TOP), dot(RIGHT, hw, hh, 1f, 0f), side(BOTTOM))
            ShapeKind.ELLIPSE, ShapeKind.HEART -> sides.map(::side)
            else -> nodes.mapIndexed { i, q -> dot(i, q.x, q.y) }
        }
    }

    /** [e] after its dot [id] was pulled to ([x], [y]) (where the shape is placed). [square] = see [resize]. */
    fun drag(e: ShapeElement, id: Int, x: Float, y: Float, grab: Float): ShapeElement {
        if (!x.isFinite() || !y.isFinite()) return e
        if (id in FRAME) return resize(e, id, x, y)
        if (e.shape in STRAIGHT) return if (id == 0) between(e, x, y, end(e, 1).x, end(e, 1).y) else between(e, end(e, 0).x, end(e, 0).y, x, y)
        val p = own(e, x, y)
        val hw = e.width / 2
        val hh = e.height / 2
        val own = ShapeOutlines.numbers(e.shape, hw, hh, e.points)
        val nodes = ShapeOutlines.nodes(e)
        return when (e.shape) {
            ShapeKind.RECTANGLE -> e.copy(cornerRadius = (((p.x + hw) + (p.y + hh)) / 2 - radiusInset(grab)).let { if (it < 0.5f) 0f else it.coerceAtMost(minOf(hw, hh)) })
            ShapeKind.SINE, ShapeKind.COSINE -> wave(e, id, p, own[0], own[1])
            ShapeKind.AXES, ShapeKind.AXES_2D -> axis(e, id, p, nodes)
            ShapeKind.PARABOLA, ShapeKind.CUBIC -> graph(e, id, p, nodes)
            ShapeKind.PIE, ShapeKind.ARC -> {
                val a = Math.toDegrees(atan2(p.y / hh, p.x / hw).toDouble()).toFloat()
                val (from, to) = own
                fun sweep(d: Float) = ((d % 360f + 360f) % 360f).let { if (it < MIN_SWEEP) (if (to - from > 180f) 360f else MIN_SWEEP) else it }
                if (id == 0) { val s = sweep(to - a); e.copy(points = listOf(to - s, to)) } else e.copy(points = listOf(from, from + sweep(a - from)))
            }
            ShapeKind.STAR -> {
                // How far out compared with now, seen from the star's middle (a little below its box's).
                val mid = -hh + 2 * hh / 1.809f
                val at = own(e, of(e, grab).first { it.id == 0 }.x, of(e, grab).first { it.id == 0 }.y)
                val was = hypot(at.x / hw, (at.y - mid) / hh).coerceAtLeast(0.01f)
                e.copy(points = listOf((own[0] * hypot(p.x / hw, (p.y - mid) / hh) / was).coerceIn(0.12f, 0.8f)))
            }
            ShapeKind.BLOCK_ARROW -> e.copy(points = listOf((p.x / hw).coerceIn(-0.95f, 0.95f), (-p.y / hh).coerceIn(0.05f, 1f)))
            ShapeKind.SPHERE -> e.copy(points = listOf((p.y / hh).coerceIn(0.02f, 1f)))
            ShapeKind.HEMISPHERES -> e.copy(points = listOf(((p.y / hh - 0.08f) / 0.8f).coerceIn(0.02f, 1f)))
            ShapeKind.CYLINDER -> e.copy(points = listOf(((p.y + hh) / (2 * hh)).coerceIn(0.02f, 0.5f)))
            ShapeKind.CONE -> if (id == 0) e.copy(points = listOf(((hh - p.y) / (2 * hh)).coerceIn(0.02f, 0.5f), own[1]))
                else resize(e, TOP, x, y).copy(points = listOf(own[0], (p.x / hw).coerceIn(-1f, 1f)))
            ShapeKind.CUBOID -> e.copy(points = listOf(((hw - p.x) / hw).coerceIn(0.05f, 1.9f), ((p.y + hh) / hh).coerceIn(0.05f, 1.9f)))
            ShapeKind.PRISM -> if (id == 0) resize(e, TOP, x, y).copy(points = listOf((p.x / hw).coerceIn(-1f, 1f), own[1]))
                else e.copy(points = listOf(own[0], (p.y / hh).coerceIn(-0.95f, 0.9f)))
            ShapeKind.BRACE -> resize(e, LEFT, x, y).copy(points = listOf((p.y / hh).coerceIn(-0.95f, 0.95f)))
            in BUBBLES -> {
                val (a, b, tip) = nodes
                when (id) {
                    0 -> e.through(listOf(ShapePoint(p.x.coerceAtMost(b.x - MIN_SIZE), p.y.coerceAtMost(b.y - MIN_SIZE)), b, tip))
                    1 -> e.through(listOf(a, ShapePoint(p.x.coerceAtLeast(a.x + MIN_SIZE), p.y.coerceAtLeast(a.y + MIN_SIZE)), tip))
                    else -> e.through(listOf(a, b, p))
                }
            }
            else -> if (id !in nodes.indices) e else e.through(nodes.mapIndexed { i, q -> if (i == id) p else q })
        }
    }

    private const val NO_RAY = 0.5f
    private const val BEND_AT = 0.6f
    private const val MIN_SWEEP = 4f

    private fun radiusInset(grab: Float) = grab * 0.6f

    /** Pulls a wave's end (more or fewer periods, the rest stays where it is), its height or its period. */
    private fun wave(e: ShapeElement, id: Int, p: ShapePoint, start: Float, periods: Float): ShapeElement {
        val hw = e.width / 2
        val hh = e.height / 2
        val period = e.width / periods
        return when (id) {
            WAVE_END -> {
                val r = p.x.coerceIn(-hw + MIN_SIZE, -hw + period * MAX_PERIODS)
                e.boxed(-hw, -hh, r, hh, listOf(start, (r + hw) / period))
            }
            WAVE_START -> {
                val l = p.x.coerceIn(hw - period * MAX_PERIODS, hw - MIN_SIZE)
                val now = (hw - l) / period
                val from = start + periods - now
                e.boxed(l, -hh, hw, hh, listOf(from - kotlin.math.floor(from), now))
            }
            WAVE_HEIGHT -> { val h = (-p.y).coerceAtLeast(MIN_SIZE / 2); e.boxed(-hw, -h, hw, h) }
            WAVE_PERIOD -> e.copy(points = listOf(start, (e.width / ((p.x + hw) * 4).coerceAtLeast(MIN_SIZE)).coerceIn(0.05f, MAX_PERIODS)))
            else -> e
        }
    }

    private const val MAX_PERIODS = 100f

    /** The third axis of a 3D cross can be turned, by either end; the others only get longer or shorter. */
    fun isFree(e: ShapeElement, id: Int) = e.shape == ShapeKind.AXES && (id == THIRD || id == THIRD_BACK)

    private const val THIRD = 3
    private const val THIRD_BACK = 6

    /** Which way ray [id] goes, in the shape's own box. */
    private fun ray(e: ShapeElement, nodes: List<ShapePoint>, id: Int): ShapePoint {
        fun way(i: Int): ShapePoint? {
            val d = ShapePoint(nodes[i].x - nodes[0].x, nodes[i].y - nodes[0].y)
            val length = hypot(d.x, d.y)
            return if (length >= NO_RAY) ShapePoint(d.x / length, d.y / length) else null
        }
        way(id)?.let { return it }
        if (isFree(e, id)) {
            // In line with its other half, if that's there.
            way(if (id == THIRD) THIRD_BACK else THIRD)?.let { return ShapePoint(-it.x, -it.y) }
            return if (id == THIRD) ShapePoint(-0.76f, 0.65f) else ShapePoint(0.76f, -0.65f)
        }
        return when (id) {
            1 -> ShapePoint(0f, -1f)
            2 -> ShapePoint(1f, 0f)
            else -> if (id == (if (e.shape == ShapeKind.AXES) 4 else 3)) ShapePoint(-1f, 0f) else ShapePoint(0f, 1f)
        }
    }

    private fun axis(e: ShapeElement, id: Int, p: ShapePoint, nodes: List<ShapePoint>): ShapeElement {
        if (id !in 1 until nodes.size) return e
        val o = nodes[0]
        val ray = ray(e, nodes, id)
        val along = ((p.x - o.x) * ray.x + (p.y - o.y) * ray.y).let { if (it < MIN_SIZE) 0f else it }
        val tip = when {
            isFree(e, id) && hypot(p.x - o.x, p.y - o.y) >= MIN_SIZE -> p
            else -> ShapePoint(o.x + ray.x * along, o.y + ray.y * along)
        }
        // Turning one end of the third axis turns the other with it.
        val back = if (!isFree(e, id)) -1 else if (id == THIRD) THIRD_BACK else THIRD
        val length = hypot(tip.x - o.x, tip.y - o.y)
        val now = nodes.mapIndexed { i, q ->
            when {
                i == id -> tip
                i == back && length >= NO_RAY -> hypot(q.x - o.x, q.y - o.y).let { ShapePoint(o.x - (tip.x - o.x) / length * it, o.y - (tip.y - o.y) / length * it) }
                else -> q
            }
        }
        // At least one ray stays, or there'd be nothing left to see.
        if (now.drop(1).all { hypot(it.x - o.x, it.y - o.y) < NO_RAY }) return e
        return e.through(now)
    }

    /** Where the rays of a cross start; where it's placed. */
    fun origin(e: ShapeElement): ShapePoint = ShapeOutlines.nodes(e)[0].let { placed(e, it.x, it.y) }

    private fun graph(e: ShapeElement, id: Int, p: ShapePoint, nodes: List<ShapePoint>): ShapeElement {
        val (left, mid, right) = nodes
        fun at(x: Float) = ShapePoint(x, ShapeOutlines.graphAt(e.shape, nodes, x))
        return when (id) {
            0 -> e.through(listOf(at(p.x.coerceAtMost(mid.x - MIN_SIZE / 2)), mid, right))
            2 -> e.through(listOf(left, mid, at(p.x.coerceAtLeast(mid.x + MIN_SIZE / 2))))
            else -> {
                // Steeper or flatter, or bent the other way; the middle and the width stay.
                val was = at(mid.x + (right.x - mid.x) * BEND_AT).y - mid.y
                val now = p.y - mid.y
                val k = if (abs(was) < 0.01f) return e else (if (abs(now) < 0.5f) (if (now < 0) -0.5f else 0.5f) else now) / was
                e.through(listOf(left, mid, right).map { ShapePoint(it.x, mid.y + (it.y - mid.y) * k) })
            }
        }
    }

    // ---- Lines ------------------------------------------------------------------------------------

    /** End 0 or 1 of a line, where it's placed. */
    fun end(e: ShapeElement, which: Int) = placed(e, if (which == 0) -e.width / 2 else e.width / 2, 0f)

    /** The line [e], now between these two points. */
    fun between(e: ShapeElement, x0: Float, y0: Float, x1: Float, y1: Float) = e.copy(
        cx = (x0 + x1) / 2, cy = (y0 + y1) / 2, width = hypot(x1 - x0, y1 - y0).coerceAtLeast(0.5f),
        rotation = Math.toDegrees(atan2((y1 - y0).toDouble(), (x1 - x0).toDouble())).toFloat(), mirrored = false,
    )

    // ---- The frame --------------------------------------------------------------------------------

    /** The frame round [e]: its (turned) box, or for a line the upright box from end to end. */
    fun frame(e: ShapeElement): List<ShapePoint> {
        if (e.shape in STRAIGHT) {
            val a = end(e, 0)
            val b = end(e, 1)
            val l = minOf(a.x, b.x); val t = minOf(a.y, b.y); val r = maxOf(a.x, b.x); val o = maxOf(a.y, b.y)
            return listOf(ShapePoint(l, t), ShapePoint(r, t), ShapePoint(r, o), ShapePoint(l, o))
        }
        val hw = e.width / 2
        val hh = e.height / 2
        return listOf(placed(e, -hw, -hh), placed(e, hw, -hh), placed(e, hw, hh), placed(e, -hw, hh))
    }

    /** The eight dots of the frame. */
    fun box(e: ShapeElement): List<ShapeHandle> {
        val c = frame(e)
        fun way(a: ShapePoint, b: ShapePoint) = hypot(b.x - a.x, b.y - a.y).let { if (it < 0.01f) null else ShapePoint((b.x - a.x) / it, (b.y - a.y) / it) }
        val across = way(c[0], c[1]) ?: ShapePoint(1f, 0f)
        val down = way(c[0], c[3]) ?: ShapePoint(0f, 1f)
        return (0..7).map { i ->
            if (i % 2 == 0) ShapeHandle(TOP_LEFT + i, c[i / 2].x, c[i / 2].y)
            else {
                val a = c[i / 2]
                val b = c[(i / 2 + 1) % 4]
                ShapeHandle(TOP_LEFT + i, (a.x + b.x) / 2, (a.y + b.y) / 2, if (i % 4 == 1) down else across)
            }
        }
    }

    /** The dot of the frame opposite to [id]: it stays where it is. */
    fun opposite(id: Int) = TOP_LEFT + (id - TOP_LEFT + 4) % 8

    /** [e] with the frame's dot [id] pulled to ([x], [y]); lines keep their thickness and corners their rounding. */
    fun resize(e: ShapeElement, id: Int, x: Float, y: Float): ShapeElement {
        if (id !in FRAME || !x.isFinite() || !y.isFinite()) return e
        if (e.shape in STRAIGHT) return resizeLine(e, id, x, y)
        val p = own(e, x, y)
        val hw = e.width / 2
        val hh = e.height / 2
        // Dots of a mirrored shape: what's seen on the left is on the right of its own box.
        return e.boxed(
            if (id in LEFTS) p.x.coerceAtMost(hw - MIN_SIZE) else -hw, if (id in TOPS) p.y.coerceAtMost(hh - MIN_SIZE) else -hh,
            if (id in RIGHTS) p.x.coerceAtLeast(-hw + MIN_SIZE) else hw, if (id in BOTTOMS) p.y.coerceAtLeast(-hh + MIN_SIZE) else hh,
        )
    }

    private val LEFTS = setOf(TOP_LEFT, LEFT, BOTTOM_LEFT)
    private val RIGHTS = setOf(TOP_RIGHT, RIGHT, BOTTOM_RIGHT)
    private val TOPS = setOf(TOP_LEFT, TOP, TOP_RIGHT)
    private val BOTTOMS = setOf(BOTTOM_LEFT, BOTTOM, BOTTOM_RIGHT)

    private fun resizeLine(e: ShapeElement, id: Int, x: Float, y: Float): ShapeElement {
        val f = frame(e)
        var l = f[0].x; var t = f[0].y; var r = f[2].x; var b = f[2].y
        val w = r - l
        val h = b - t
        // A level line has no height to stretch, an upright one no width.
        if (w >= 1f) { if (id in LEFTS) l = x.coerceAtMost(r - MIN_SIZE) else if (id in RIGHTS) r = x.coerceAtLeast(l + MIN_SIZE) }
        if (h >= 1f) { if (id in TOPS) t = y.coerceAtMost(b - MIN_SIZE) else if (id in BOTTOMS) b = y.coerceAtLeast(t + MIN_SIZE) }
        fun at(q: ShapePoint) = ShapePoint(if (w < 1f) q.x else l + (q.x - f[0].x) / w * (r - l), if (h < 1f) q.y else t + (q.y - f[0].y) / h * (b - t))
        val a = at(end(e, 0))
        val c = at(end(e, 1))
        return between(e, a.x, a.y, c.x, c.y)
    }

    // ---- For lining up ---------------------------------------------------------------------------

    /** What other things line up with on [e], and what of it lines up when it's moved. */
    fun anchors(e: ShapeElement): List<ShapePoint> {
        if (e.shape in STRAIGHT) return listOf(end(e, 0), end(e, 1), ShapePoint(e.cx, e.cy))
        val c = frame(e)
        val upright = e.rotation % 90f == 0f
        val box = SnapEngine.ofBox(c.minOf { it.x }, c.minOf { it.y }, c.maxOf { it.x }, c.maxOf { it.y }, corners = upright && e.shape == ShapeKind.RECTANGLE)
        val ends = when (e.shape) {
            in WAVES -> listOf(placed(e, -e.width / 2, 0f), placed(e, e.width / 2, 0f))
            in AXES, in GRAPHS, ShapeKind.TRIANGLE, ShapeKind.DIAMOND, ShapeKind.PARALLELOGRAM, ShapeKind.TRAPEZOID, ShapeKind.HEXAGON,
            ShapeKind.POLYLINE, ShapeKind.POLYGON, ShapeKind.PYRAMID, ShapeKind.SPEECH_BOX, ShapeKind.CURVE,
            -> ShapeOutlines.nodes(e).map { placed(e, it.x, it.y) }
            else -> emptyList()
        }
        return box + ends
    }
}
