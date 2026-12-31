package io.github.parthkinkar.openink.canvas

import io.github.parthkinkar.openink.model.ShapeElement
import io.github.parthkinkar.openink.model.ShapeKind
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin

/** A point in a shape's own box: (0, 0) is its centre, y points down. */
data class ShapePoint(val x: Float, val y: Float)

/**
 * One line of a shape, drawn without lifting the pen. Each of [parts] is smooth or straight and
 * starts where the one before ends; corners are only between parts. [hidden] = an edge at the back of
 * a solid, drawn dashed.
 */
class ShapeOutline(val parts: List<List<ShapePoint>>, val closed: Boolean = false, val hidden: Boolean = false)

/**
 * The lines every [ShapeKind] is made of. Painting, erasing, the toolbar's icons and the preview all
 * use these, so they can't differ. Plain geometry, in points, without anything of Android's.
 */
object ShapeOutlines {

    /** Kinds drawn point by point: the user adds a point with every tap. */
    val POINT_KINDS = setOf(ShapeKind.CURVE, ShapeKind.POLYLINE, ShapeKind.POLYGON)

    /**
     * The nodes of kinds made of them, in the unit box (-1…1), as they are until the user pulls one:
     * corners; for axes the origin and then the tips (up, right, [third,] left, down[, third backwards];
     * at the origin = no such ray); for x² and x³ the left end, the middle and the right end; for bubbles the body's
     * top left and bottom right, and the tail's tip. The box always reaches exactly round the nodes.
     */
    private val NODES: Map<ShapeKind, FloatArray> = mapOf(
        ShapeKind.TRIANGLE to floatArrayOf(0f, -1f, 1f, 1f, -1f, 1f),
        ShapeKind.DIAMOND to floatArrayOf(0f, -1f, 1f, 0f, 0f, 1f, -1f, 0f),
        ShapeKind.PARALLELOGRAM to floatArrayOf(-0.5f, -1f, 1f, -1f, 0.5f, 1f, -1f, 1f),
        ShapeKind.TRAPEZOID to floatArrayOf(-0.5f, -1f, 0.5f, -1f, 1f, 1f, -1f, 1f),
        ShapeKind.HEXAGON to floatArrayOf(-0.5f, -1f, 0.5f, -1f, 1f, 0f, 0.5f, 1f, -0.5f, 1f, -1f, 0f),
        ShapeKind.CURVE to floatArrayOf(-1f, 1f, -0.5f, -0.8f, 0.4f, 0.8f, 1f, -1f),
        ShapeKind.POLYLINE to floatArrayOf(-1f, 1f, -0.35f, -1f, 0.3f, 1f, 1f, -1f),
        ShapeKind.POLYGON to floatArrayOf(-1f, 0f, -0.2f, -1f, 1f, -0.7f, 0.4f, 1f),
        ShapeKind.PYRAMID to floatArrayOf(0f, -1f, 1f, 0.55f, 0f, 1f, -1f, 0.55f),
        ShapeKind.AXES to floatArrayOf(-0.3f, 0.4f, -0.3f, -1f, 1f, 0.4f, -1f, 1f, -0.3f, 0.4f, -0.3f, 0.4f, -0.3f, 0.4f),
        ShapeKind.AXES_2D to floatArrayOf(0f, 0f, 0f, -1f, 1f, 0f, -1f, 0f, 0f, 1f),
        ShapeKind.PARABOLA to floatArrayOf(-1f, -1f, 0f, 1f, 1f, -1f),
        ShapeKind.CUBIC to floatArrayOf(-1f, 1f, 0f, 0f, 1f, -1f),
        ShapeKind.SPEECH_BOX to floatArrayOf(-1f, -1f, 1f, 0.45f, 0.4f, 1f),
        ShapeKind.SPEECH_BUBBLE to floatArrayOf(-1f, -1f, 1f, 0.5f, 0.5f, 1f),
        ShapeKind.THOUGHT to floatArrayOf(-1f, -1f, 1f, 0.45f, 0.68f, 1f),
    )

    /**
     * The numbers of kinds that have those instead of nodes, in the unit box, as they are at first:
     * waves: where in its period the wave starts and how many periods there are; pie and arc: from and
     * to in degrees; star: how far in its inner corners are; block arrow: where the head starts and how
     * thick the shaft is; solids: how much the round ends bulge (cone: and where its top is); box: how
     * deep it is, across and up; prism: where the ridge is and how high the front; brace: its point.
     */
    fun numbers(kind: ShapeKind, hw: Float, hh: Float, points: List<Float> = emptyList()): List<Float> {
        val tilt = minOf(hh * 0.4f, hw * 0.3f) / hh.coerceAtLeast(0.01f)
        val depth = minOf(hw, hh) * 0.6f
        val usual = when (kind) {
            ShapeKind.SINE, ShapeKind.COSINE -> listOf(0f, 1f)
            ShapeKind.PIE, ShapeKind.ARC -> listOf(0f, 270f)
            ShapeKind.STAR -> listOf(0.5f)
            // The head is as long as half the arrow is high, so a long arrow doesn't get a long head.
            ShapeKind.BLOCK_ARROW -> listOf((hw - hh).coerceAtLeast(-hw * 0.2f) / hw.coerceAtLeast(0.01f), 0.45f)
            ShapeKind.SPHERE, ShapeKind.HEMISPHERES, ShapeKind.CYLINDER -> listOf(tilt)
            ShapeKind.CONE -> listOf(tilt, 0f)
            ShapeKind.CUBOID -> listOf(depth / hw.coerceAtLeast(0.01f), depth / hh.coerceAtLeast(0.01f))
            ShapeKind.PRISM -> listOf(0.4f, -0.4f)
            ShapeKind.BRACE -> listOf(0f)
            else -> emptyList()
        }
        return if (points.size == usual.size && points.all(Float::isFinite)) points else usual
    }

    /** Whether a [kind] has an inside that can be filled. */
    fun fillable(kind: ShapeKind) = kind !in OPEN_KINDS

    /** The fill a new [kind] gets when [argb] is picked (null = no fill). */
    fun fillFor(kind: ShapeKind, argb: Int?): Int? = argb.takeIf { fillable(kind) }

    /** The line colour a new [kind] gets when [argb] is picked: without its [border], only what has an inside can be seen. */
    fun strokeFor(kind: ShapeKind, argb: Int, border: Boolean): Int = if (border || !fillable(kind)) argb else argb and 0xFFFFFF

    /** Whether [e] is only its fill. */
    fun borderless(e: ShapeElement): Boolean = fillable(e.shape) && e.fillArgb != null && !ShapeColours(e.strokeArgb, e.fillArgb).border

    /** Whether ([x], [y]), from the middle of the unturned [e], is inside its lines. */
    fun inside(e: ShapeElement, x: Float, y: Float): Boolean = of(e).any { o ->
        val q = o.parts.flatten()
        o.closed && q.indices.count { i ->
            val a = q[i]
            val b = q[(i + 1) % q.size]
            (a.y > y) != (b.y > y) && x < a.x + (y - a.y) / (b.y - a.y) * (b.x - a.x)
        } % 2 == 1
    }

    private val OPEN_KINDS = setOf(
        ShapeKind.LINE, ShapeKind.ARROW, ShapeKind.CURVE, ShapeKind.POLYLINE, ShapeKind.SINE, ShapeKind.COSINE,
        ShapeKind.AXES, ShapeKind.AXES_2D, ShapeKind.PARABOLA, ShapeKind.CUBIC, ShapeKind.BRACE, ShapeKind.ARC,
        ShapeKind.DOUBLE_ARROW,
    )

    fun of(e: ShapeElement): List<ShapeOutline> = of(e.shape, e.width / 2, e.height / 2, e.strokeWidth, e.points, e.mirrored, e.cornerRadius)

    /**
     * The lines of a [kind] in a box of 2 [hw] × 2 [hh]. [points] (x, y, x, y… as fractions of the
     * box, 0 = centre, ±0.5 = edge; or [numbers]) are the user's own; without them it has its usual look.
     */
    fun of(
        kind: ShapeKind, hw: Float, hh: Float, strokeWidth: Float,
        points: List<Float> = emptyList(), mirrored: Boolean = false, cornerRadius: Float = 0f,
    ): List<ShapeOutline> {
        val lines = lines(kind, hw, hh, strokeWidth, points, cornerRadius)
        if (!mirrored) return lines
        return lines.map { o -> ShapeOutline(o.parts.map { part -> part.map { ShapePoint(-it.x, it.y) } }, o.closed, o.hidden) }
    }

    private fun lines(kind: ShapeKind, hw: Float, hh: Float, strokeWidth: Float, points: List<Float>, cornerRadius: Float): List<ShapeOutline> {
        /** A point given in the unit box (-1…1). */
        fun p(x: Float, y: Float) = ShapePoint(x * hw, y * hh)
        fun polygon(vararg v: ShapePoint) = ShapeOutline(straight(v.toList() + v.first()), closed = true)
        fun line(vararg v: ShapePoint, hidden: Boolean = false) = ShapeOutline(straight(v.toList()), hidden = hidden)
        fun curve(points: List<ShapePoint>, closed: Boolean = false, hidden: Boolean = false) = ShapeOutline(listOf(points), closed, hidden)
        /** Part of an ellipse around ([cx], [cy]), in degrees: 0 = right, 90 = down. */
        fun arc(cx: Float, cy: Float, rx: Float, ry: Float, from: Float, to: Float): List<ShapePoint> {
            val n = (abs(to - from) / 2.5f).toInt().coerceAtLeast(2)
            return (0..n).map { i ->
                val t = (from + (to - from) * i / n) * PI / 180
                ShapePoint(cx + (rx * cos(t)).toFloat(), cy + (ry * sin(t)).toFloat())
            }
        }
        /** A wave: as many samples as it has periods, so it's as smooth with ten as with one. */
        fun wave(y: (Double) -> Double): List<ShapeOutline> {
            val (start, periods) = numbers(kind, hw, hh, points)
            val n = Math.round(periods * 128).coerceIn(32, 6000)
            return listOf(curve((0..n).map { i -> val u = i / n.toDouble(); p((-1 + 2 * u).toFloat(), y(2 * PI * (start + periods * u)).toFloat()) }))
        }
        /** A straight arrow; its head has the size of [ShapeKind.ARROW]'s, or less on a short one. */
        fun arrow(from: ShapePoint, to: ShapePoint): List<ShapeOutline> {
            val length = hypot(to.x - from.x, to.y - from.y).coerceAtLeast(0.01f)
            val ux = (to.x - from.x) / length
            val uy = (to.y - from.y) / length
            val head = (strokeWidth * 4).coerceAtLeast(6f).coerceAtMost(length / 2)
            val side = head * 0.6f
            return listOf(line(from, to), line(
                ShapePoint(to.x - ux * head - uy * side, to.y - uy * head + ux * side), to,
                ShapePoint(to.x - ux * head + uy * side, to.y - uy * head - ux * side),
            ))
        }
        val own = numbers(kind, hw, hh, points)
        val nodes = nodes(kind, hw, hh, points)
        // How far the round ends of solids seem to bulge.
        val tilt = if (kind in TILTED) own[0] * hh else 0f

        return when (kind) {
            ShapeKind.RECTANGLE -> {
                val r = cornerRadius.coerceIn(0f, minOf(hw, hh))
                if (r <= 0f) listOf(polygon(p(-1f, -1f), p(1f, -1f), p(1f, 1f), p(-1f, 1f))) else {
                    val x = hw - r
                    val y = hh - r
                    listOf(ShapeOutline(listOf(
                        listOf(ShapePoint(-x, -hh), ShapePoint(x, -hh)), arc(x, -y, r, r, -90f, 0f),
                        listOf(ShapePoint(hw, -y), ShapePoint(hw, y)), arc(x, y, r, r, 0f, 90f),
                        listOf(ShapePoint(x, hh), ShapePoint(-x, hh)), arc(-x, y, r, r, 90f, 180f),
                        listOf(ShapePoint(-hw, y), ShapePoint(-hw, -y)), arc(-x, -y, r, r, 180f, 270f),
                    ), closed = true))
                }
            }
            ShapeKind.ELLIPSE -> listOf(curve(arc(0f, 0f, hw, hh, 0f, 360f), closed = true))
            ShapeKind.LINE -> listOf(line(p(-1f, 0f), p(1f, 0f)))
            ShapeKind.ARROW -> arrow(p(-1f, 0f), p(1f, 0f))
            ShapeKind.DOUBLE_ARROW -> arrow(p(-1f, 0f), p(1f, 0f)) + arrow(p(1f, 0f), p(-1f, 0f)).last()

            ShapeKind.TRIANGLE, ShapeKind.DIAMOND, ShapeKind.PARALLELOGRAM, ShapeKind.TRAPEZOID, ShapeKind.HEXAGON ->
                listOf(polygon(*nodes.toTypedArray()))
            ShapeKind.BLOCK_ARROW -> {
                val (neck, shaft) = own
                listOf(polygon(p(-1f, -shaft), p(neck, -shaft), p(neck, -1f), p(1f, 0f), p(neck, 1f), p(neck, shaft), p(-1f, shaft)))
            }
            ShapeKind.STAR -> {
                val raw = (0 until 10).map { i ->
                    val r = if (i % 2 == 0) 1.0 else own[0].toDouble()
                    val t = -PI / 2 + i * PI / 5
                    ShapePoint((r * cos(t)).toFloat(), (r * sin(t)).toFloat())
                }
                listOf(polygon(*filling(raw, -hw, -hh, hw, hh).toTypedArray()))
            }
            ShapeKind.PIE -> arc(0f, 0f, hw, hh, own[0], own[1]).let { round ->
                listOf(ShapeOutline(listOf(round) + straight(listOf(round.last(), p(0f, 0f), round.first())), closed = true))
            }
            ShapeKind.ARC -> listOf(curve(arc(0f, 0f, hw, hh, own[0], own[1])))
            ShapeKind.SEMICIRCLE -> arc(0f, hh, hw, 2 * hh, 180f, 360f).let { round ->
                listOf(ShapeOutline(listOf(round, listOf(round.last(), round.first())), closed = true))
            }
            ShapeKind.HEART -> {
                val half = (0..36).map { i ->
                    val t = i * PI / 36
                    ShapePoint((16 * sin(t).pow(3)).toFloat(), -(13 * cos(t) - 5 * cos(2 * t) - 2 * cos(3 * t) - cos(4 * t)).toFloat())
                }
                val whole = filling(half + half.asReversed().drop(1).map { ShapePoint(-it.x, it.y) }, -hw, -hh, hw, hh)
                listOf(ShapeOutline(listOf(whole.subList(0, 37), whole.subList(36, whole.size)), closed = true))
            }

            ShapeKind.CURVE -> listOf(curve(spline(nodes)))
            ShapeKind.POLYLINE -> listOf(line(*nodes.toTypedArray()))
            ShapeKind.POLYGON -> listOf(if (nodes.size < 3) line(*nodes.toTypedArray()) else polygon(*nodes.toTypedArray()))

            ShapeKind.SPHERE -> listOf(
                curve(arc(0f, 0f, hw, hh, 0f, 360f), closed = true),
                curve(arc(0f, 0f, hw, tilt, 0f, 180f)),
                curve(arc(0f, 0f, hw, tilt, 180f, 360f), hidden = true),
            )
            ShapeKind.HEMISPHERES -> {
                // Two halves with a gap between them; the lower one shows its flat side.
                val flat = tilt * 0.4f
                val gap = hh * 0.08f
                val top = -gap - flat
                val bottom = gap + flat
                listOf(
                    ShapeOutline(listOf(arc(0f, top, hw, hh + top, 180f, 360f), arc(0f, top, hw, flat, 0f, 180f)), closed = true),
                    curve(arc(0f, top, hw, flat, 180f, 360f), hidden = true),
                    curve(arc(0f, bottom, hw, hh - bottom, 0f, 180f)),
                    curve(arc(0f, bottom, hw, flat, 0f, 360f), closed = true),
                )
            }
            ShapeKind.CONE -> {
                val base = hh - tilt
                val top = p(own[1], -1f)
                listOf(
                    ShapeOutline(listOf(listOf(ShapePoint(-hw, base), top), listOf(top, ShapePoint(hw, base)), arc(0f, base, hw, tilt, 0f, 180f)), closed = true),
                    curve(arc(0f, base, hw, tilt, 180f, 360f), hidden = true),
                )
            }
            ShapeKind.CYLINDER -> {
                val end = hh - tilt
                listOf(
                    curve(arc(0f, -end, hw, tilt, 0f, 360f), closed = true),
                    ShapeOutline(listOf(listOf(ShapePoint(hw, -end), ShapePoint(hw, end)), arc(0f, end, hw, tilt, 0f, 180f), listOf(ShapePoint(-hw, end), ShapePoint(-hw, -end)))),
                    curve(arc(0f, end, hw, tilt, 180f, 360f), hidden = true),
                )
            }
            ShapeKind.CUBOID -> {
                // The front is at the lower left, the back at the upper right.
                val right = hw - own[0] * hw
                val top = -hh + own[1] * hh
                val left = -hw + own[0] * hw
                val bottom = hh - own[1] * hh
                listOf(
                    polygon(ShapePoint(-hw, top), ShapePoint(right, top), ShapePoint(right, hh), ShapePoint(-hw, hh)),
                    line(ShapePoint(-hw, top), ShapePoint(left, -hh), ShapePoint(hw, -hh), ShapePoint(hw, bottom), ShapePoint(right, hh)),
                    line(ShapePoint(right, top), ShapePoint(hw, -hh)),
                    line(ShapePoint(left, -hh), ShapePoint(left, bottom), ShapePoint(hw, bottom), hidden = true),
                    line(ShapePoint(left, bottom), ShapePoint(-hw, hh), hidden = true),
                )
            }
            ShapeKind.PYRAMID -> {
                val (top, right, front, left) = nodes
                listOf(polygon(top, right, front, left), line(top, front), line(left, right, hidden = true))
            }
            ShapeKind.PRISM -> {
                val (ridge, front) = own
                listOf(
                    polygon(p(-1f, front), p(1f, front), p(1f, 1f), p(-1f, 1f)),
                    line(p(-1f, front), p(ridge, -1f), p(1f, front)),
                    line(p(ridge, -1f), p(ridge, -front), hidden = true),
                    line(p(-1f, 1f), p(ridge, -front), p(1f, 1f), hidden = true),
                )
            }

            ShapeKind.SINE -> wave { -sin(it) }
            ShapeKind.COSINE -> wave { -cos(it) }
            ShapeKind.PARABOLA, ShapeKind.CUBIC -> listOf(curve((0..128).map { i ->
                val x = nodes[0].x + (nodes[2].x - nodes[0].x) * i / 128f
                ShapePoint(x, graphAt(kind, nodes, x))
            }))
            ShapeKind.AXES, ShapeKind.AXES_2D ->
                nodes.drop(1).filter { hypot(it.x - nodes[0].x, it.y - nodes[0].y) > 0.01f }.flatMap { arrow(nodes[0], it) }

            ShapeKind.BRACE -> {
                val at = own[0].coerceIn(-1f, 1f) * hh
                // From the right end round into the upright, and round again into the point on the left.
                fun half(end: Float): List<ShapePoint> {
                    val r = minOf(hw, abs(at - end) / 2)
                    val down = if (end < at) r else -r
                    return quad(ShapePoint(hw, end), ShapePoint(0f, end), ShapePoint(0f, end + down)) +
                        quad(ShapePoint(0f, at - down), ShapePoint(0f, at), ShapePoint(-hw, at))
                }
                listOf(ShapeOutline(listOf(half(-hh), half(hh).asReversed())))
            }
            ShapeKind.SPEECH_BOX -> listOf(polygon(*speechBox(nodes[0], nodes[1], nodes[2]).toTypedArray()))
            ShapeKind.SPEECH_BUBBLE -> {
                // An ellipse with a gap where the tail is.
                val (a, b, tip) = nodes
                val rx = ((b.x - a.x) / 2).coerceAtLeast(0.01f)
                val ry = ((b.y - a.y) / 2).coerceAtLeast(0.01f)
                val cx = (a.x + b.x) / 2
                val cy = (a.y + b.y) / 2
                val tx = (tip.x - cx) / rx
                val ty = (tip.y - cy) / ry
                if (hypot(tx, ty) <= 1f) listOf(curve(arc(cx, cy, rx, ry, 0f, 360f), closed = true)) else {
                    val to = Math.toDegrees(atan2(ty, tx).toDouble()).toFloat()
                    val round = arc(cx, cy, rx, ry, to + 1.7f, to + 321.7f)
                    listOf(ShapeOutline(listOf(round, listOf(round.last(), tip), listOf(tip, round.first())), closed = true))
                }
            }
            ShapeKind.THOUGHT -> {
                val bumps = 8
                val raw = (0 until bumps).map { b ->
                    (0..12).map { i ->
                        val t = 2 * PI * (b + i / 12.0) / bumps
                        val r = 0.82 + 0.18 * sin(PI * i / 12).pow(0.7)
                        ShapePoint((r * cos(t)).toFloat(), (r * sin(t)).toFloat())
                    }
                }
                val (a, b, tip) = nodes
                val cloud = filling(raw.flatten(), a.x, a.y, b.x, b.y).chunked(13)
                val r = minOf(b.x - a.x, b.y - a.y, 2 * minOf(hw, hh)) / 1.45f
                // Two bubbles between the cloud and the tip, the small one touching the tip.
                val cx = (a.x + b.x) / 2
                val cy = (a.y + b.y) / 2
                val far = hypot(tip.x - cx, tip.y - cy).coerceAtLeast(0.01f)
                val ux = (cx - tip.x) / far
                val uy = (cy - tip.y) / far
                val upright = tip.y < a.y || tip.y > b.y
                /** A bubble so far from the tip towards the cloud, never out past the tip. */
                fun bubble(from: Float, size: Float): ShapeOutline {
                    val s = size * r
                    fun inward(u: Float) = maxOf(abs(u) * from * r, s).let { if (u < 0) -it else it }
                    val x = tip.x + if (upright) ux * from * r else inward(ux)
                    val y = tip.y + if (upright) inward(uy) else uy * from * r
                    return curve(arc(x, y, s, s, 0f, 360f), closed = true)
                }
                listOf(ShapeOutline(cloud, closed = true), bubble(0.32f, 0.13f), bubble(0f, 0.08f))
            }
        }
    }

    private val TILTED = setOf(ShapeKind.SPHERE, ShapeKind.HEMISPHERES, ShapeKind.CONE, ShapeKind.CYLINDER)

    /** The nodes of a [kind] around the centre of its box; none if it isn't made of nodes. */
    fun nodes(kind: ShapeKind, hw: Float, hh: Float, points: List<Float> = emptyList()): List<ShapePoint> {
        val usual = NODES[kind] ?: return emptyList()
        val own = if (points.all(Float::isFinite)) placed(points, hw, hh) else emptyList()
        // 3D axes from before their third axis went both ways.
        if (kind == ShapeKind.AXES && own.size == 6) return own + own[0]
        // Other kinds than these have a set number of nodes.
        if (if (kind in POINT_KINDS) own.size >= 2 else own.size * 2 == usual.size) return own
        return usual.asList().chunked(2).map { (x, y) -> ShapePoint(x * hw, y * hh) }
    }

    fun nodes(e: ShapeElement): List<ShapePoint> = nodes(e.shape, e.width / 2, e.height / 2, e.points)

    /** Height of the graph of x² or x³ through [nodes] (left end, middle, right end) at [x]. */
    fun graphAt(kind: ShapeKind, nodes: List<ShapePoint>, x: Float): Float {
        val (left, mid, right) = nodes
        // The longer arm says how steep it is: it's the more exact one.
        val arm = if (right.x - mid.x >= mid.x - left.x) right else left
        fun power(d: Float) = if (kind == ShapeKind.CUBIC) d * d * d else d * d
        val by = power(arm.x - mid.x)
        return if (by == 0f) mid.y else mid.y + (arm.y - mid.y) * (power(x - mid.x) / by)
    }

    /** The box from [a] to [b] with its tail to [tip], on the side the tip is out furthest. */
    private fun speechBox(a: ShapePoint, b: ShapePoint, tip: ShapePoint): List<ShapePoint> {
        val out = listOf(a.y - tip.y, tip.x - b.x, tip.y - b.y, a.x - tip.x) // top, right, bottom, left
        val side = if (out.max() <= 0f) -1 else out.indexOf(out.max())
        val across = (b.x - a.x) * 0.125f
        val down = (b.y - a.y) * 0.125f
        val x = tip.x.coerceIn(a.x + across, b.x - across)
        val y = tip.y.coerceIn(a.y + down, b.y - down)
        return buildList {
            add(a)
            if (side == 0) { add(ShapePoint(x - across, a.y)); add(tip); add(ShapePoint(x + across, a.y)) }
            add(ShapePoint(b.x, a.y))
            if (side == 1) { add(ShapePoint(b.x, y - down)); add(tip); add(ShapePoint(b.x, y + down)) }
            add(b)
            if (side == 2) { add(ShapePoint(x + across, b.y)); add(tip); add(ShapePoint(x - across, b.y)) }
            add(ShapePoint(a.x, b.y))
            if (side == 3) { add(ShapePoint(a.x, y + down)); add(tip); add(ShapePoint(a.x, y - down)) }
        }
    }

    /** The box around [points] (document coordinates, x, y, x, y…), and the points as fractions of it. */
    class Fitted(val cx: Float, val cy: Float, val width: Float, val height: Float, val points: List<Float>)

    /** Fits a box round a [POINT_KINDS] shape through [points]; a curve's bends count too. */
    fun fit(kind: ShapeKind, points: List<ShapePoint>): Fitted {
        val drawn = if (kind == ShapeKind.CURVE) spline(points) else points
        val left = drawn.minOf { it.x }
        val top = drawn.minOf { it.y }
        val width = (drawn.maxOf { it.x } - left).coerceAtLeast(1f)
        val height = (drawn.maxOf { it.y } - top).coerceAtLeast(1f)
        val cx = (left + drawn.maxOf { it.x }) / 2
        val cy = (top + drawn.maxOf { it.y }) / 2
        return Fitted(cx, cy, width, height, points.flatMap { listOf((it.x - cx) / width, (it.y - cy) / height) })
    }

    /** [e]'s own points around its centre; none for a shape that has none. An unturned shape only. */
    fun pointsOf(e: ShapeElement): List<ShapePoint> = placed(e.points, e.width / 2, e.height / 2)

    private fun placed(points: List<Float>, hw: Float, hh: Float): List<ShapePoint> =
        points.chunked(2).filter { it.size == 2 }.map { (x, y) -> ShapePoint(x * 2 * hw, y * 2 * hh) }.takeIf { it.size >= 2 }.orEmpty()

    private fun straight(points: List<ShapePoint>) = points.zipWithNext { a, b -> listOf(a, b) }

    private fun quad(a: ShapePoint, control: ShapePoint, b: ShapePoint) = (0..12).map { i ->
        val t = i / 12f
        val u = 1 - t
        ShapePoint(u * u * a.x + 2 * u * t * control.x + t * t * b.x, u * u * a.y + 2 * u * t * control.y + t * t * b.y)
    }

    /** A smooth curve through every one of [v] (Catmull-Rom). */
    private fun spline(v: List<ShapePoint>): List<ShapePoint> {
        if (v.size < 3) return v
        val out = mutableListOf(v.first())
        for (i in 0 until v.size - 1) {
            val a = v[(i - 1).coerceAtLeast(0)]
            val b = v[i]
            val c = v[i + 1]
            val d = v[(i + 2).coerceAtMost(v.size - 1)]
            for (k in 1..24) {
                val t = k / 24f
                fun at(a: Float, b: Float, c: Float, d: Float) =
                    0.5f * (2 * b + (c - a) * t + (2 * a - 5 * b + 4 * c - d) * t * t + (3 * b - a - 3 * c + d) * t * t * t)
                out += if (k == 24) c else ShapePoint(at(a.x, b.x, c.x, d.x), at(a.y, b.y, c.y, d.y))
            }
        }
        return out
    }

    /** [points] stretched to touch all four sides of a box. */
    private fun filling(points: List<ShapePoint>, left: Float, top: Float, right: Float, bottom: Float): List<ShapePoint> {
        val x0 = points.minOf { it.x }
        val y0 = points.minOf { it.y }
        val kx = (right - left) / (points.maxOf { it.x } - x0)
        val ky = (bottom - top) / (points.maxOf { it.y } - y0)
        return points.map { ShapePoint(left + (it.x - x0) * kx, top + (it.y - y0) * ky) }
    }
}

/**
 * The colours of a shape: its border, fully see-through for none (it keeps the colour to come back
 * in), and its fill, null for none. One of the two always stays, or nothing would be left to see.
 */
data class ShapeColours(val stroke: Int, val fill: Int?) {
    val border get() = stroke ushr 24 != 0

    /** With this border, or null for none: then a shape without a fill gets one in the border's colour. */
    fun withStroke(argb: Int?): ShapeColours = when {
        argb != null -> copy(stroke = argb)
        fill == null || fill ushr 24 == 0 -> ShapeColours(stroke and 0xFFFFFF, solid(stroke))
        else -> copy(stroke = stroke and 0xFFFFFF)
    }

    /** With this fill, or null for none: then the border comes back. */
    fun withFill(argb: Int?): ShapeColours =
        ShapeColours(if (border || argb != null && argb ushr 24 != 0) stroke else solid(stroke), argb)

    private fun solid(argb: Int) = argb or (0xFF shl 24)
}
