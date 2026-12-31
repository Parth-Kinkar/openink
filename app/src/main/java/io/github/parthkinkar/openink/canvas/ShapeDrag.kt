package io.github.parthkinkar.openink.canvas

import io.github.parthkinkar.openink.model.ShapeElement
import io.github.parthkinkar.openink.model.ShapeKind
import kotlin.math.abs
import kotlin.math.hypot

/** The angle shown beside ([x], [y]), where a line starts; see [AngleSnap]. */
class AngleShown(val x: Float, val y: Float, val degrees: Float, val near: Float?, val locked: Boolean) {
    val label get() = AngleSnap.label(degrees)
}

/** Where a dragged end or corner goes, and what shows meanwhile. */
class Aimed(val x: Float, val y: Float, val guides: List<Guide> = emptyList(), val angle: AngleShown? = null, val square: Boolean = false)

/**
 * Decides where the end of a line or the corner of a box being dragged goes: lined up with the
 * [targets] around it, at a multiple of 45°, or as wide as high. One per drag, for drawing new shapes,
 * for lines made by holding the pen still, and for changing placed ones ([ShapeDrag]).
 */
class Aim(targets: List<ShapePoint>) {
    private val engine = SnapEngine(targets)
    private val angle = AngleSnap()

    /** The end of a line from ([x0], [y0]). An angle it locks to stays exact; it only lines up as far as that lets it. */
    fun line(x0: Float, y0: Float, x: Float, y: Float, tolerance: Float): Aimed {
        val turned = angle.turn(x0, y0, x, y)
        val at = turned.degrees.toInt()
        val s = engine.snap(
            listOf(ShapePoint(turned.x, turned.y)), tolerance,
            alongX = !turned.locked || at % 180 == 0, alongY = !turned.locked || at % 180 == 90,
        )
        val ex = turned.x + s.dx
        val ey = turned.y + s.dy
        val degrees = if (turned.locked) turned.degrees else AngleSnap.degrees(x0, y0, ex, ey)
        return Aimed(ex, ey, s.guides, AngleShown(x0, y0, degrees, turned.near, turned.locked))
    }

    /** A corner of a box whose opposite corner is ([x0], [y0]). [squares] = the box may snap to be as wide as high. */
    fun corner(x0: Float, y0: Float, x: Float, y: Float, tolerance: Float, squares: Boolean): Aimed {
        val s = engine.snap(listOf(ShapePoint(x, y)), tolerance)
        if (!squares) return Aimed(x + s.dx, y + s.dy, s.guides)
        val q = SnapEngine.square(x0, y0, x, y, x + s.dx, y + s.dy, s.onX, s.onY, tolerance)
        return Aimed(q.at.x, q.at.y, s.guides.mapNotNull { g ->
            // A guide across stays if the corner still is on it; it now ends where the corner is.
            val across = g.x0 == g.x1 && s.onX && g.x0 == x + s.dx
            when {
                across && q.onX -> Guide(g.x0, g.y0, q.at.x, q.at.y)
                !across && q.onY -> Guide(g.x0, g.y0, q.at.x, q.at.y)
                else -> null
            }
        }, square = q.square)
    }

    fun point(x: Float, y: Float, tolerance: Float, alongX: Boolean = true, alongY: Boolean = true): Aimed {
        val s = engine.snap(listOf(ShapePoint(x, y)), tolerance, alongX, alongY)
        return Aimed(x + s.dx, y + s.dy, s.guides)
    }

    /** Everything moves by ([dx], [dy]); [anchors] are where its corners and middles were. The result is how far it really goes. */
    fun move(anchors: List<ShapePoint>, dx: Float, dy: Float, tolerance: Float): Aimed {
        val s = engine.snap(anchors.map { ShapePoint(it.x + dx, it.y + dy) }, tolerance)
        return Aimed(dx + s.dx, dy + s.dy, s.guides)
    }
}

/**
 * One drag at a placed shape: the whole of it ([handle] null) or one of its dots. Every step starts
 * from how the shape was at first ([start]), so nothing adds up. [grab] as in [ShapeHandles.of].
 */
class ShapeDrag(
    val start: ShapeElement, private val handle: ShapeHandle?, targets: List<ShapePoint>, private val grab: Float,
    /** The dots round the box keep it as wide for its height as it is. */
    private val evenly: Boolean = false,
) {
    private val aim = Aim(targets)
    private val anchors = ShapeHandles.anchors(start)
    private val upright = start.rotation % 90f == 0f

    /** What the shape looks like now, and what shows with it. */
    class Now(val shape: ShapeElement, val aimed: Aimed)

    /** The pointer went ([dx], [dy]) from where it took hold. */
    fun by(dx: Float, dy: Float, tolerance: Float): Now {
        val h = handle ?: return aim.move(anchors, dx, dy, tolerance).let { Now(start.copy(cx = start.cx + it.x, cy = start.cy + it.y), it) }
        if (evenly && h.id >= ShapeHandles.TOP_LEFT) return even(h, h.x + dx, h.y + dy)
        val axis = h.axis
        if (axis != null) return along(h, axis, dx * axis.x + dy * axis.y, tolerance)
        val x = h.x + dx
        val y = h.y + dy
        val aimed = when {
            h.id >= ShapeHandles.TOP_LEFT -> corner(h, x, y, tolerance)
            start.shape in ShapeHandles.STRAIGHT -> ShapeHandles.end(start, 1 - h.id).let { aim.line(it.x, it.y, x, y, tolerance) }
            ShapeHandles.isAxes(start) -> ShapeHandles.origin(start).let { aim.line(it.x, it.y, x, y, tolerance) }
            start.shape in FOLLOWS_LOOSELY -> Aimed(x, y)
            else -> aim.point(x, y, tolerance)
        }
        return Now(ShapeHandles.drag(start, h.id, aimed.x, aimed.y, grab), aimed)
    }

    /** The box as large as it has to be for its dot to be next to the pointer, the dot across from it staying where it is. */
    private fun even(h: ShapeHandle, x: Float, y: Float): Now {
        val still = ShapeHandles.box(start).first { it.id == ShapeHandles.opposite(h.id) }
        val wx = h.x - still.x
        val wy = h.y - still.y
        val s = (((x - still.x) * wx + (y - still.y) * wy) / (wx * wx + wy * wy).coerceAtLeast(0.01f)).coerceAtLeast(SMALLEST)
        return Now(start.copy(cx = still.x + wx * s / 2, cy = still.y + wy * s / 2, width = start.width * s, height = start.height * s), Aimed(x, y))
    }

    /** A dot that only goes one way. */
    private fun along(h: ShapeHandle, axis: ShapePoint, by: Float, tolerance: Float): Now {
        val x = h.x + axis.x * by
        val y = h.y + axis.y * by
        val level = abs(axis.y) < 0.001f
        val plumb = abs(axis.x) < 0.001f
        val s = if (level || plumb) aim.point(x, y, tolerance, alongX = level, alongY = plumb) else Aimed(x, y)
        val shape = ShapeHandles.drag(start, h.id, s.x, s.y, grab)
        if (ShapeHandles.isAxes(start)) {
            val o = ShapeHandles.origin(start)
            val d = AngleSnap.degrees(o.x, o.y, s.x, s.y)
            val exact = level || plumb
            val shown = if (exact) (Math.round(d / 90f) * 90 % 360).toFloat() else d
            return Now(shape, Aimed(s.x, s.y, s.guides, AngleShown(o.x, o.y, shown, null, false)))
        }
        // One side of a box: as long as the other one, if that's nearer than what it lined up with.
        if (h.id >= ShapeHandles.TOP_LEFT && start.shape in ShapeHandles.SQUARABLE) {
            val raw = ShapeHandles.drag(start, h.id, x, y, grab)
            val off = raw.height - raw.width
            if (abs(off) <= tolerance && (s.guides.isEmpty() || abs(off) < hypot(s.x - x, s.y - y))) {
                val still = ShapeHandles.box(start).first { it.id == ShapeHandles.opposite(h.id) }
                val length = hypot(h.x - still.x, h.y - still.y).coerceAtLeast(0.01f)
                val side = if (h.id == ShapeHandles.LEFT || h.id == ShapeHandles.RIGHT) start.height else start.width
                val sx = still.x + (h.x - still.x) / length * side
                val sy = still.y + (h.y - still.y) / length * side
                return Now(ShapeHandles.drag(start, h.id, sx, sy, grab), Aimed(sx, sy, square = true))
            }
        }
        return Now(shape, s)
    }

    private fun corner(h: ShapeHandle, x: Float, y: Float, tolerance: Float): Aimed {
        val still = ShapeHandles.box(start).first { it.id == ShapeHandles.opposite(h.id) }
        val squares = start.shape in ShapeHandles.SQUARABLE
        if (upright || start.shape in ShapeHandles.STRAIGHT) return aim.corner(still.x, still.y, x, y, tolerance, squares)
        if (!squares) return Aimed(x, y)
        // Turned: its sides line up with nothing, but it can still be square, seen in its own box.
        val o = ShapeHandles.own(start, still.x, still.y)
        val p = ShapeHandles.own(start, x, y)
        val q = SnapEngine.square(o.x, o.y, p.x, p.y, p.x, p.y, onX = false, onY = false, tolerance = tolerance)
        return ShapeHandles.placed(start, q.at.x, q.at.y).let { Aimed(it.x, it.y, square = q.square) }
    }

    companion object {
        private const val SMALLEST = 0.05f
        /** Their dots go round or in and out: lining those up with anything would only make them stick. */
        private val FOLLOWS_LOOSELY = setOf(ShapeKind.PIE, ShapeKind.ARC, ShapeKind.STAR, ShapeKind.RECTANGLE)
    }
}
