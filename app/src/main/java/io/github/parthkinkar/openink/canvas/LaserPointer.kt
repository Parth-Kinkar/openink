package io.github.parthkinkar.openink.canvas

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import android.view.View

/**
 * The laser pointer: a glowing mark that points at things and is never saved.
 * - [DOT]: a dot under the pen.
 * - [LINE]: a trail behind the pen showing its last [LaserSettings.trailSeconds] of movement.
 * - [DELAY]: lines stay while you keep drawing and fade out together
 *   [LaserSettings.fadeDelaySeconds] after the pen last lifted.
 */
enum class LaserMode(val label: String) { DOT("Dot"), LINE("Line"), DELAY("Delay") }

data class LaserSettings(
    val mode: LaserMode = LaserMode.DOT,
    /** 1–5. */
    val size: Int = 3,
    val colorArgb: Int = DEFAULT_COLOR,
    val trailSeconds: Float = 0.5f,
    val fadeDelaySeconds: Float = 1.5f,
) {
    /** Dot radius (and half the line width) in dp: a screen size, the same at any zoom. */
    val radiusDp: Float get() = RADII_DP[size.coerceIn(1, RADII_DP.size) - 1]

    companion object {
        private val RADII_DP = floatArrayOf(2.5f, 3.5f, 4.5f, 6f, 8f)
        const val DEFAULT_COLOR = 0xFFFF1744.toInt()
        const val TRAIL_MIN = 0.2f
        const val TRAIL_MAX = 2f
        const val DELAY_MIN = 0.5f
        const val DELAY_MAX = 5f
    }
}

/** Draws laser marks; shared by the canvas overlay and the preview in the laser's settings card. */
object LaserPainter {
    /** How long the Delay mode's lines take to fade out once their delay is over. */
    const val FADE_MS = 400L

    private const val WHITE = 0xFFFFFFFF.toInt()

    private val dotGlow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private var glowRadius = -1f

    /** Passes from the outside in: width (× radius), alpha, white core or not. */
    private val passes = listOf(
        Triple(4.4f, 0.14f, false),
        Triple(2.9f, 0.32f, false),
        Triple(2f, 1f, false),
        Triple(0.8f, 1f, true),
    )

    /** A glowing dot: soft halo, coloured ring, white middle. */
    fun drawDot(canvas: Canvas, x: Float, y: Float, r: Float, color: Int, alpha: Float = 1f) {
        if (alpha <= 0f) return
        if (glowRadius != r) {
            dotGlow.maskFilter = BlurMaskFilter(r * 1.4f, BlurMaskFilter.Blur.NORMAL)
            glowRadius = r
        }
        dotGlow.color = withAlpha(color, 0.6f * alpha)
        canvas.drawCircle(x, y, r * 1.9f, dotGlow)
        fill.color = withAlpha(color, alpha)
        canvas.drawCircle(x, y, r, fill)
        fill.color = withAlpha(WHITE, alpha)
        canvas.drawCircle(x, y, r * 0.45f, fill)
    }

    /**
     * A trail that thins towards its tail. Points are in screen pixels, oldest first; [newness] is
     * 0 at the tail end of the trail and 1 at the pen. Each pass is drawn opaque into its own layer,
     * then the layer is blended, so overlapping segments don't make darker beads.
     */
    fun drawComet(canvas: Canvas, xs: FloatArray, ys: FloatArray, newness: FloatArray, n: Int, r: Float, color: Int) {
        if (n < 2) return
        var l = xs[0]; var t = ys[0]; var rt = xs[0]; var b = ys[0]
        for (i in 1 until n) {
            l = minOf(l, xs[i]); rt = maxOf(rt, xs[i]); t = minOf(t, ys[i]); b = maxOf(b, ys[i])
        }
        val pad = r * 3f
        val bounds = RectF(l - pad, t - pad, rt + pad, b + pad)
        for ((w, a, core) in passes) {
            canvas.saveLayerAlpha(bounds, (a * 255).toInt())
            line.color = if (core) WHITE else (color or 0xFF000000.toInt())
            for (i in 1 until n) {
                line.strokeWidth = r * w * (0.25f + 0.75f * newness[i])
                canvas.drawLine(xs[i - 1], ys[i - 1], xs[i], ys[i], line)
            }
            canvas.restore()
        }
    }

    /** A line of even width (Delay mode), in screen pixels. */
    fun drawLine(canvas: Canvas, path: Path, r: Float, color: Int, alpha: Float) {
        if (alpha <= 0f) return
        for ((w, a, core) in passes) {
            line.strokeWidth = r * w
            line.color = withAlpha(if (core) WHITE else color, a * alpha)
            canvas.drawPath(path, line)
        }
    }

    /** A smooth path through points (midpoint quadratic curves). */
    fun smoothPath(xs: FloatArray, ys: FloatArray, n: Int, out: Path) {
        out.rewind()
        if (n == 0) return
        out.moveTo(xs[0], ys[0])
        if (n == 1) { out.lineTo(xs[0] + 0.01f, ys[0]); return }
        for (i in 1 until n - 1) {
            out.quadTo(xs[i], ys[i], (xs[i] + xs[i + 1]) / 2, (ys[i] + ys[i + 1]) / 2)
        }
        out.lineTo(xs[n - 1], ys[n - 1])
    }

    private fun withAlpha(color: Int, alpha: Float): Int {
        val a = ((color ushr 24) * alpha.coerceIn(0f, 1f)).toInt()
        return (color and 0x00FFFFFF) or (a shl 24)
    }
}

/**
 * Overlay that shows the laser on top of the page. Marks are kept in document coordinates, so they
 * stay on what they point at when the page scrolls; their size is in screen pixels.
 * Not Compose: it's an Android View redrawn straight from touch events, for low latency.
 */
@SuppressLint("ViewConstructor")
class LaserLayer(context: Context, private val docToScreen: Matrix) : View(context) {

    var settings = LaserSettings()
        set(value) {
            if (value.mode != field.mode) clear()
            field = value
            invalidate()
        }

    private val density = resources.displayMetrics.density

    // Line mode: recent pen positions (doc coordinates) with their times.
    private var trailX = FloatArray(256)
    private var trailY = FloatArray(256)
    private var trailT = LongArray(256)
    private var trailStart = 0
    private var trailEnd = 0

    // Delay mode: every line since the marks last faded (doc coordinates: x, y, x, y…).
    private val lines = mutableListOf<FloatList>()
    private var current: FloatList? = null
    /** When the Delay lines start fading (uptime ms); Long.MAX_VALUE = not scheduled. */
    private var fadeAt = Long.MAX_VALUE

    private var touching = false
    private var headX = 0f
    private var headY = 0f
    private var hovering = false
    private var hoverX = 0f
    private var hoverY = 0f

    /** Anything is on screen, or will be shortly (so scrolling must redraw this layer). */
    val hasContent get() = touching || hovering || trailEnd > trailStart || lines.isNotEmpty()

    fun hover(docX: Float, docY: Float) {
        hovering = true
        hoverX = docX
        hoverY = docY
        invalidate()
    }

    fun hoverEnd() {
        if (!hovering) return
        hovering = false
        invalidate()
    }

    fun down(docX: Float, docY: Float, time: Long) {
        touching = true
        hovering = false
        headX = docX
        headY = docY
        when (settings.mode) {
            LaserMode.DOT -> {}
            LaserMode.LINE -> { trailStart = 0; trailEnd = 0; addTrail(docX, docY, time) }
            LaserMode.DELAY -> {
                fadeAt = Long.MAX_VALUE // touching again keeps every line up
                current = FloatList().also { it.add(docX, docY); lines += it }
            }
        }
        invalidate()
    }

    fun move(docX: Float, docY: Float, time: Long) {
        if (!touching) return
        if (docX == headX && docY == headY) return
        headX = docX
        headY = docY
        when (settings.mode) {
            LaserMode.DOT -> {}
            LaserMode.LINE -> addTrail(docX, docY, time)
            LaserMode.DELAY -> current?.add(docX, docY)
        }
        invalidate()
    }

    fun up(time: Long) {
        if (!touching) return
        touching = false
        current = null
        if (settings.mode == LaserMode.DELAY && lines.isNotEmpty()) {
            fadeAt = time + (settings.fadeDelaySeconds * 1000).toLong()
        }
        invalidate()
    }

    fun clear() {
        touching = false
        hovering = false
        trailStart = 0
        trailEnd = 0
        lines.clear()
        current = null
        fadeAt = Long.MAX_VALUE
        invalidate()
    }

    private fun addTrail(x: Float, y: Float, t: Long) {
        if (trailEnd == trailX.size) {
            // Drop what has aged out, then grow if still full.
            val live = trailEnd - trailStart
            if (trailStart > 0) {
                System.arraycopy(trailX, trailStart, trailX, 0, live)
                System.arraycopy(trailY, trailStart, trailY, 0, live)
                System.arraycopy(trailT, trailStart, trailT, 0, live)
            }
            trailStart = 0
            trailEnd = live
            if (trailEnd == trailX.size) {
                trailX = trailX.copyOf(trailX.size * 2)
                trailY = trailY.copyOf(trailY.size * 2)
                trailT = trailT.copyOf(trailT.size * 2)
            }
        }
        trailX[trailEnd] = x
        trailY[trailEnd] = y
        trailT[trailEnd] = t
        trailEnd++
    }

    private val pt = FloatArray(2)
    private var sx = FloatArray(256)
    private var sy = FloatArray(256)
    private var sf = FloatArray(256)
    private val path = Path()
    private val docPath = Path()

    private fun ensure(n: Int) {
        if (sx.size >= n) return
        val size = maxOf(n, sx.size * 2)
        sx = FloatArray(size); sy = FloatArray(size); sf = FloatArray(size)
    }

    override fun onDraw(canvas: Canvas) {
        val now = SystemClock.uptimeMillis()
        val r = settings.radiusDp * density
        val color = settings.colorArgb
        when (settings.mode) {
            LaserMode.DOT -> {}
            LaserMode.LINE -> {
                val trailMs = (settings.trailSeconds * 1000).toLong()
                while (trailStart < trailEnd && now - trailT[trailStart] > trailMs) trailStart++
                val n = trailEnd - trailStart
                if (n >= 2) {
                    ensure(n)
                    for (i in 0 until n) {
                        val j = trailStart + i
                        pt[0] = trailX[j]; pt[1] = trailY[j]
                        docToScreen.mapPoints(pt)
                        sx[i] = pt[0]; sy[i] = pt[1]
                        sf[i] = (1f - (now - trailT[j]).toFloat() / trailMs).coerceIn(0f, 1f)
                    }
                    LaserPainter.drawComet(canvas, sx, sy, sf, n, r, color)
                }
                // The trail shrinks with time even while the pen stands still.
                if (n > 0) postInvalidateOnAnimation()
            }
            LaserMode.DELAY -> {
                val alpha = if (now < fadeAt) 1f else 1f - (now - fadeAt).toFloat() / LaserPainter.FADE_MS
                if (alpha <= 0f) {
                    lines.clear()
                    fadeAt = Long.MAX_VALUE
                } else {
                    for (l in lines) {
                        LaserPainter.smoothPath(l.xs, l.ys, l.size, docPath)
                        docPath.transform(docToScreen, path)
                        LaserPainter.drawLine(canvas, path, r, color, alpha)
                    }
                    when {
                        fadeAt == Long.MAX_VALUE -> {}
                        now < fadeAt -> postInvalidateDelayed(fadeAt - now)
                        else -> postInvalidateOnAnimation()
                    }
                }
            }
        }
        when {
            touching -> dot(canvas, headX, headY, r, color)
            hovering -> dot(canvas, hoverX, hoverY, r, color)
        }
    }

    private fun dot(canvas: Canvas, docX: Float, docY: Float, r: Float, color: Int) {
        pt[0] = docX; pt[1] = docY
        docToScreen.mapPoints(pt)
        LaserPainter.drawDot(canvas, pt[0], pt[1], r, color)
    }

    /** A growable list of x, y pairs. */
    private class FloatList {
        var xs = FloatArray(64)
        var ys = FloatArray(64)
        var size = 0
        fun add(x: Float, y: Float) {
            if (size == xs.size) { xs = xs.copyOf(size * 2); ys = ys.copyOf(size * 2) }
            xs[size] = x; ys[size] = y; size++
        }
    }
}
