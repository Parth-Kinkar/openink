package io.github.parthkinkar.openink.canvas

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tan

/*
 * The ruler: a straight edge, a protractor or a set square lying on the glass. It works alongside
 * any tool: the pen and highlighter follow its edges (and the protractor's arc), and draw nothing
 * on its body; fingers move it (one finger), turn and resize it (two). It stays put on screen
 * while the page scrolls; its markings measure page units (1 cm = 1 cm on the exported page).
 */

enum class RulerKind(val label: String) { STRAIGHT("Straight edge"), PROTRACTOR("Protractor"), TRIANGLE("Triangle") }

/** The set square's two sharp angles (the third is the right angle). [tanB]: tangent of the first. */
enum class TriangleAngles(val label: String, val tanB: Float) {
    A60_30("60° · 30°", tan(PI / 3).toFloat()),
    A45_45("45° · 45°", 1f),
    A30_60("30° · 60°", tan(PI / 6).toFloat()),
}

/**
 * Everything about the ruler: shown or not, its kind and options, and where it lies. The centre is
 * a fraction of the view's size (so it survives rotation); sizes are in dp; [angle] in degrees,
 * clockwise.
 */
data class RulerState(
    val on: Boolean = false,
    val kind: RulerKind = RulerKind.STRAIGHT,
    val imperial: Boolean = false,
    /** Protractor: a full 360° circle instead of a half one. */
    val fullCircle: Boolean = false,
    val triangle: TriangleAngles = TriangleAngles.A45_45,
    /** Triangle: can't be resized (a pinch in puts it away instead). */
    val fixedSize: Boolean = false,
    val fx: Float = 0.5f,
    val fy: Float = 0.45f,
    val angle: Float = 0f,
    val protractorDp: Float = DEFAULT_PROTRACTOR_DP,
    val triangleDp: Float = DEFAULT_TRIANGLE_DP,
) {
    /** Whether a pinch resizes it (else a pinch in puts it away). */
    val resizable get() = kind == RulerKind.PROTRACTOR || (kind == RulerKind.TRIANGLE && !fixedSize)

    companion object {
        const val STRAIGHT_WIDTH_DP = 76f
        const val DEFAULT_PROTRACTOR_DP = 170f
        const val DEFAULT_TRIANGLE_DP = 280f
        const val MIN_PROTRACTOR_DP = 80f
        const val MAX_PROTRACTOR_DP = 420f
        const val MIN_TRIANGLE_DP = 120f
        const val MAX_TRIANGLE_DP = 640f
    }
}

/** A straight side of a ruler shape, in its own coordinates (px). [nx], [ny]: unit normal pointing out. */
class RulerEdge(val x0: Float, val y0: Float, val x1: Float, val y1: Float, insideX: Float, insideY: Float) {
    val len = hypot(x1 - x0, y1 - y0)
    val ux = (x1 - x0) / len
    val uy = (y1 - y0) / len
    val nx: Float
    val ny: Float

    init {
        // Of the two normals, the one pointing away from a point inside the shape.
        val s = if ((insideX - x0) * uy + (insideY - y0) * -ux > 0) -1f else 1f
        nx = uy * s
        ny = -ux * s
    }
}

/** How a stroke near the ruler is bent onto it: [project] moves a screen point onto the edge. */
sealed class RulerSnap {
    /** Which edge to highlight (index in [RulerShape.edges]), or -1 for the arc. */
    abstract val edge: Int
    abstract fun project(x: Float, y: Float, out: FloatArray)
    /** Follows the pen (projected point) so [readout] stays current. */
    abstract fun track(x: Float, y: Float)
    abstract fun readout(pxPerPt: Float, imperial: Boolean): String

    /** Along a straight line through ([qx], [qy]) in direction ([ux], [uy]), all in screen px. */
    class Line(override val edge: Int, val qx: Float, val qy: Float, val ux: Float, val uy: Float, startX: Float, startY: Float) : RulerSnap() {
        private val s0 = (startX - qx) * ux + (startY - qy) * uy
        private var s = s0
        override fun project(x: Float, y: Float, out: FloatArray) {
            val t = (x - qx) * ux + (y - qy) * uy
            out[0] = qx + ux * t
            out[1] = qy + uy * t
        }
        override fun track(x: Float, y: Float) { s = (x - qx) * ux + (y - qy) * uy }
        override fun readout(pxPerPt: Float, imperial: Boolean): String {
            val pt = abs(s - s0) / pxPerPt
            return if (imperial) "%.2f in".format(pt / 72f) else "%.1f cm".format(pt * 2.54f / 72f)
        }
    }

    /** Around a circle of radius [r] about ([cx], [cy]) (screen px). The readout is the angle swept. */
    class Arc(val cx: Float, val cy: Float, val r: Float, startX: Float, startY: Float) : RulerSnap() {
        override val edge = -1
        private var last = atan2(startY - cy, startX - cx)
        private var swept = 0.0
        override fun project(x: Float, y: Float, out: FloatArray) {
            val d = hypot(x - cx, y - cy).coerceAtLeast(0.001f)
            out[0] = cx + (x - cx) * r / d
            out[1] = cy + (y - cy) * r / d
        }
        override fun track(x: Float, y: Float) {
            val a = atan2(y - cy, x - cx)
            var delta = (a - last).toDouble()
            if (delta > PI) delta -= 2 * PI
            if (delta < -PI) delta += 2 * PI
            swept += delta
            last = a
        }
        override fun readout(pxPerPt: Float, imperial: Boolean) = "${abs(Math.toDegrees(swept)).roundToInt().coerceAtMost(360)}°"
    }
}

/** The ruler as laid out in a view [viewW] × [viewH] px: outline, edges, hit tests and snapping. */
class RulerShape(val state: RulerState, viewW: Int, viewH: Int, private val density: Float) {
    val cx = state.fx * viewW
    val cy = state.fy * viewH
    private val rad = Math.toRadians(state.angle.toDouble())
    private val cos = cos(rad).toFloat()
    private val sin = sin(rad).toFloat()

    /** Body outline in the shape's own coordinates (origin at [cx], [cy], unrotated). */
    val body = Path()
    val edges = mutableListOf<RulerEdge>()
    /** Protractor radius (0 = no arc) and whether its arc goes all round. */
    val arcR: Float
    val fullCircle: Boolean
    /** Edges that carry a scale (the straight edge's long sides, all three triangle sides). */
    val scaled: List<Int>

    init {
        when (state.kind) {
            RulerKind.STRAIGHT -> {
                val l = max(viewW, viewH) * 1.3f
                val w = RulerState.STRAIGHT_WIDTH_DP * density
                body.addRect(-l / 2, -w / 2, l / 2, w / 2, Path.Direction.CW)
                edges += RulerEdge(-l / 2, -w / 2, l / 2, -w / 2, 0f, 0f)
                edges += RulerEdge(-l / 2, w / 2, l / 2, w / 2, 0f, 0f)
                arcR = 0f
                fullCircle = false
                scaled = listOf(0, 1)
            }
            RulerKind.PROTRACTOR -> {
                val r = state.protractorDp * density
                arcR = r
                fullCircle = state.fullCircle
                if (fullCircle) {
                    body.addCircle(0f, 0f, r, Path.Direction.CW)
                } else {
                    body.addArc(RectF(-r, -r, r, r), 180f, 180f)
                    body.close()
                    edges += RulerEdge(-r, 0f, r, 0f, 0f, -r / 2)
                }
                scaled = emptyList()
            }
            RulerKind.TRIANGLE -> {
                val s = state.triangleDp * density
                val t = state.triangle.tanB
                // Right angle at A; B along the base, C straight up. The longer side is [s] long.
                val a = if (t > 1f) s / t else s
                val b = if (t > 1f) s else s * t
                val gx = a / 3
                val gy = -b / 3
                val ax = -gx; val ay = -gy
                val bx = a - gx; val by = -gy
                val cxx = -gx; val cyy = -b - gy
                body.moveTo(ax, ay); body.lineTo(bx, by); body.lineTo(cxx, cyy); body.close()
                edges += RulerEdge(ax, ay, bx, by, 0f, 0f)   // base
                edges += RulerEdge(cxx, cyy, ax, ay, 0f, 0f) // upright side, read from the top down
                edges += RulerEdge(cxx, cyy, bx, by, 0f, 0f) // long side
                arcR = 0f
                fullCircle = false
                scaled = listOf(0, 1, 2)
            }
        }
    }

    fun toLocal(x: Float, y: Float, out: FloatArray) {
        val dx = x - cx
        val dy = y - cy
        out[0] = dx * cos + dy * sin
        out[1] = -dx * sin + dy * cos
    }

    fun toScreen(lx: Float, ly: Float, out: FloatArray) {
        out[0] = cx + lx * cos - ly * sin
        out[1] = cy + lx * sin + ly * cos
    }

    private val tmp = FloatArray(2)

    /** The point lies on the ruler's body (with [slop] px to spare outside it). */
    fun contains(x: Float, y: Float, slop: Float = 0f): Boolean {
        toLocal(x, y, tmp)
        val lx = tmp[0]
        val ly = tmp[1]
        if (arcR > 0f) {
            val r = hypot(lx, ly)
            return if (fullCircle) r <= arcR + slop else r <= arcR + slop && ly <= slop
        }
        if (insideEdges(lx, ly, 0f)) return true
        return slop > 0f && edges.any { e -> distToSegment(lx, ly, e) <= slop }
    }

    private fun insideEdges(lx: Float, ly: Float, margin: Float) =
        edges.all { e -> (lx - e.x0) * e.nx + (ly - e.y0) * e.ny <= margin }

    private fun distToSegment(lx: Float, ly: Float, e: RulerEdge): Float {
        val t = ((lx - e.x0) * e.ux + (ly - e.y0) * e.uy).coerceIn(0f, e.len)
        return hypot(lx - (e.x0 + e.ux * t), ly - (e.y0 + e.uy * t))
    }

    /**
     * Whether a stroke starting at ([x], [y]) follows an edge or the arc: within [reach] px outside
     * it, or [inside] px on the ruler. The line drawn lies [offset] px outside the edge (half the
     * pen's width), so the ink sits against the ruler. Null: no edge near.
     */
    fun snapAt(x: Float, y: Float, reach: Float, inside: Float, offset: Float): RulerSnap? {
        toLocal(x, y, tmp)
        val lx = tmp[0]
        val ly = tmp[1]
        var best: RulerSnap? = null
        var bestD = Float.MAX_VALUE
        if (arcR > 0f) {
            val r = hypot(lx, ly)
            val d = r - arcR
            val onArc = fullCircle || ly <= inside
            if (onArc && d in -inside..reach) {
                bestD = abs(d)
                best = RulerSnap.Arc(cx, cy, arcR + offset, x, y)
            }
        }
        edges.forEachIndexed { i, e ->
            val along = (lx - e.x0) * e.ux + (ly - e.y0) * e.uy
            val out = (lx - e.x0) * e.nx + (ly - e.y0) * e.ny
            if (along < -reach || along > e.len + reach || out !in -inside..reach) return@forEachIndexed
            if (abs(out) < bestD) {
                bestD = abs(out)
                val q = FloatArray(2)
                toScreen(e.x0 + e.nx * offset, e.y0 + e.ny * offset, q)
                best = RulerSnap.Line(i, q[0], q[1], e.ux * cos - e.uy * sin, e.ux * sin + e.uy * cos, x, y)
            }
        }
        return best
    }
}

/**
 * Draws the ruler over the page (screen coordinates), the edge a stroke is following, the live
 * length/angle readout, and the angle while the ruler is being turned.
 */
@SuppressLint("ViewConstructor")
class RulerLayer(context: Context, private val pxPerPt: () -> Float) : View(context) {
    var shape: RulerShape? = null
        set(value) { field = value; invalidate() }
    var dark = false
        set(value) { field = value; invalidate() }
    /** The edge being drawn along, and the readout next to the pen. */
    var snap: RulerSnap? = null
    var readoutX = 0f
    var readoutY = 0f
    /** Shown in the ruler's middle while it's being turned (e.g. "45°"), or null. */
    var turning: String? = null

    private val d = resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val bubble = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bubbleText = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; color = 0xFFFFFFFF.toInt() }

    override fun onDraw(canvas: Canvas) {
        val s = shape ?: return
        val ink = if (dark) 0xFFE6E7EA.toInt() else 0xFF2B2D31.toInt()
        canvas.save()
        canvas.translate(s.cx, s.cy)
        canvas.rotate(s.state.angle)
        // See-through, so ink under the ruler still shows.
        fill.color = if (dark) 0xB02A2C31.toInt() else 0xB0F3F4F6.toInt()
        canvas.drawPath(s.body, fill)
        line.color = if (dark) 0x66FFFFFF else 0x55000000
        line.strokeWidth = 1f * d
        canvas.drawPath(s.body, line)
        line.color = ink
        text.color = ink
        text.textSize = 11f * d
        for (i in s.scaled) drawScale(canvas, s.edges[i], s.state.imperial)
        if (s.arcR > 0f) drawDegrees(canvas, s)
        // The edge being followed.
        snap?.let { sn ->
            line.color = 0xFF4C6EF5.toInt()
            line.strokeWidth = 3f * d
            if (sn.edge >= 0) {
                val e = s.edges[sn.edge]
                canvas.drawLine(e.x0, e.y0, e.x1, e.y1, line)
            } else {
                val r = s.arcR
                if (s.fullCircle) canvas.drawCircle(0f, 0f, r, line) else canvas.drawArc(RectF(-r, -r, r, r), 180f, 180f, false, line)
            }
        }
        canvas.restore()
        turning?.let { label(canvas, it, s.cx, s.cy) }
        snap?.let { label(canvas, it.readout(pxPerPt(), s.state.imperial), readoutX - 56 * d, readoutY - 44 * d) }
    }

    private fun label(canvas: Canvas, str: String, x: Float, y: Float) {
        bubbleText.textSize = 14f * d
        val w = bubbleText.measureText(str) + 20 * d
        val h = 28 * d
        bubble.color = 0xE6202124.toInt()
        canvas.drawRoundRect(x - w / 2, y - h / 2, x + w / 2, y + h / 2, h / 2, h / 2, bubble)
        canvas.drawText(str, x, y + 5 * d, bubbleText)
    }

    /**
     * Centimetres (mm ticks) or inches (sixteenth ticks) along an edge, from its start, pointing
     * into the ruler. Finer ticks are left out when they'd be closer than ~5 dp (zoomed out).
     */
    private fun drawScale(canvas: Canvas, e: RulerEdge, imperial: Boolean) {
        val scale = pxPerPt()
        val unit = if (imperial) scale * 72f / 16f else scale * 72f / 25.4f // px per 1/16 in, or per mm
        val major = if (imperial) 16 else 10 // units per inch / cm
        val minStep = 5 * d
        val steps = if (imperial) listOf(1, 2, 4, 8, 16, 32, 80, 160) else listOf(1, 5, 10, 50, 100, 500)
        val step = steps.firstOrNull { it * unit >= minStep } ?: return
        val labelEvery = listOf(1, 2, 5, 10, 20, 50).map { it * major }.firstOrNull { it * unit >= 28 * d } ?: return
        canvas.save()
        canvas.translate(e.x0, e.y0)
        canvas.rotate(Math.toDegrees(atan2(e.uy, e.ux).toDouble()).toFloat())
        // In this frame the edge runs along +x; which way is "into the ruler"?
        val inward = if ((-e.nx) * -e.uy + (-e.ny) * e.ux > 0) 1f else -1f
        line.strokeWidth = 1f * d
        val n = (e.len / unit).toInt()
        var i = step // no tick on the corner itself
        while (i <= n) {
            val x = i * unit
            val len = tickLength(i, imperial) * d
            canvas.drawLine(x, 0f, x, inward * len, line)
            if (i % labelEvery == 0 && x < e.len - 16 * d) {
                val y = inward * (len + 4 * d) + (if (inward > 0) text.textSize else 0f)
                canvas.drawText((i / major).toString(), x, y, text)
            }
            i += step
        }
        canvas.restore()
    }

    private fun tickLength(i: Int, imperial: Boolean): Float = if (imperial) when {
        i % 16 == 0 -> 18f
        i % 8 == 0 -> 13f
        i % 4 == 0 -> 10f
        i % 2 == 0 -> 7f
        else -> 5f
    } else when {
        i % 10 == 0 -> 18f
        i % 5 == 0 -> 12f
        else -> 7f
    }

    /** Degree marks round the protractor, numbered every 10° (or 30° when small), and its centre. */
    private fun drawDegrees(canvas: Canvas, s: RulerShape) {
        val r = s.arcR
        val top = if (s.fullCircle) 359 else 180
        val perDeg = r * PI.toFloat() / 180f
        val step = listOf(1, 5, 10).first { it * perDeg >= 4 * d || it == 10 }
        val labelEvery = if (perDeg * 10 >= 30 * d) 10 else 30
        line.strokeWidth = 1f * d
        var deg = 0
        while (deg <= top) {
            val a = Math.toRadians(deg.toDouble())
            val c = cos(a).toFloat()
            val sn = -sin(a).toFloat()
            val len = (if (deg % 10 == 0) 16f else if (deg % 5 == 0) 11f else 6f) * d
            canvas.drawLine(c * r, sn * r, c * (r - len), sn * (r - len), line)
            if (deg % labelEvery == 0) {
                val lr = r - 16 * d - 12 * d
                // On a half protractor, 0 and 180 sit just above the base, not on it.
                val y = if (s.fullCircle) sn * lr + 4 * d else minOf(sn * lr + 4 * d, -6 * d)
                canvas.drawText(deg.toString(), c * lr, y, text)
            }
            deg += step
        }
        // Centre mark and base line.
        val m = 8 * d
        canvas.drawLine(-m, 0f, m, 0f, line)
        canvas.drawLine(0f, -m, 0f, if (s.fullCircle) m else 0f, line)
    }
}

/** Rotation snaps to these steps (degrees) when within [ROTATION_SNAP_DEG]. */
const val ROTATION_STEP_DEG = 15f
const val ROTATION_SNAP_DEG = 2f

/** Normalises an angle to 0 ≤ a < 360. */
fun normalizeDeg(a: Float): Float = ((a % 360f) + 360f) % 360f

/** [a] snapped to the nearest 15° step when close enough, else unchanged. Returns (angle, snapped). */
fun snapRotation(a: Float): Pair<Float, Boolean> {
    val n = normalizeDeg(a)
    val nearest = (n / ROTATION_STEP_DEG).roundToInt() * ROTATION_STEP_DEG
    return if (abs(n - nearest) <= ROTATION_SNAP_DEG) normalizeDeg(nearest) to true else n to false
}

internal fun clampSize(state: RulerState, dp: Float): RulerState = when (state.kind) {
    RulerKind.PROTRACTOR -> state.copy(protractorDp = dp.coerceIn(RulerState.MIN_PROTRACTOR_DP, RulerState.MAX_PROTRACTOR_DP))
    RulerKind.TRIANGLE -> state.copy(triangleDp = dp.coerceIn(RulerState.MIN_TRIANGLE_DP, RulerState.MAX_TRIANGLE_DP))
    RulerKind.STRAIGHT -> state
}

internal fun sizeDp(state: RulerState): Float = when (state.kind) {
    RulerKind.PROTRACTOR -> state.protractorDp
    RulerKind.TRIANGLE -> state.triangleDp
    RulerKind.STRAIGHT -> 0f
}
