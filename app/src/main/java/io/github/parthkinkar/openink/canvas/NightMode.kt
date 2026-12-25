package io.github.parthkinkar.openink.canvas

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import androidx.ink.strokes.Stroke
import io.github.parthkinkar.openink.model.Element
import io.github.parthkinkar.openink.model.ImageElement
import io.github.parthkinkar.openink.model.ShapeElement
import io.github.parthkinkar.openink.model.TextElement
import java.util.WeakHashMap
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Night mode for documents: light paper shown dark, like the night mode of a PDF viewer. Lightness
 * is inverted but hues are kept (red stays reddish, blue stays bluish): an invert followed by a
 * 180° hue turn, squeezed into [PAPER]…[INK] so it's neither pure black nor pure white.
 *
 * Paper, PDF pages, sticky notes and tables go through that colour filter. Ink, shapes and text on
 * the bare page don't: a colour that reads well on dark paper is shown exactly as picked, and only
 * darker ones are lightened ([ink]).
 *
 * All of it happens on the way to the screen only. Nothing stored or exported changes.
 */
object NightMode {

    /** What white paper becomes, and what black ink becomes. */
    private val PAPER = intArrayOf(22, 23, 27)
    private val BLACK_PAPER = intArrayOf(0, 0, 0)
    private val INK = intArrayOf(232, 232, 235)

    /** The area around pages in night mode, when the app itself is in light mode. */
    const val DESK = 0xFF2B2D32.toInt()

    /** Pure black paper instead of dark grey (a setting; the open notebook's view sets it). */
    @Volatile var blackPaper = false

    private val greyMatrix = matrixFor(PAPER)
    private val blackMatrix = matrixFor(BLACK_PAPER)
    private val matrix get() = if (blackPaper) blackMatrix else greyMatrix

    /** 4×5 colour matrix (rows R, G, B, A; the last column is an offset in 0–255). */
    private fun matrixFor(paper: IntArray): FloatArray {
        val hueTurn = arrayOf(
            floatArrayOf(-0.574f, 1.430f, 0.144f),
            floatArrayOf(0.426f, 0.430f, 0.144f),
            floatArrayOf(0.426f, 1.430f, -0.856f),
        )
        return FloatArray(20).also { m ->
            for (row in 0..2) {
                val range = (INK[row] - paper[row]) / 255f
                for (col in 0..2) m[row * 5 + col] = -range * hueTurn[row][col]
                m[row * 5 + 4] = INK[row].toFloat()
            }
            m[18] = 1f // alpha unchanged
        }
    }

    private val greyPaint by lazy { Paint().apply { colorFilter = ColorMatrixColorFilter(ColorMatrix(greyMatrix)) } }
    private val blackPaint by lazy { Paint().apply { colorFilter = ColorMatrixColorFilter(ColorMatrix(blackMatrix)) } }

    /** How one colour looks in night mode (the same maths as the filter), keeping its alpha. */
    fun color(argb: Int): Int {
        val matrix = matrix
        val r = Color.red(argb)
        val g = Color.green(argb)
        val b = Color.blue(argb)
        fun channel(row: Int) =
            (matrix[row * 5] * r + matrix[row * 5 + 1] * g + matrix[row * 5 + 2] * b + matrix[row * 5 + 4]).roundToInt().coerceIn(0, 255)
        return Color.argb(Color.alpha(argb), channel(0), channel(1), channel(2))
    }

    /** The least contrast with the dark paper at which ink keeps its own colour. */
    private const val READABLE = 4.0

    /** How ink of this colour looks in night mode: unchanged if it reads well on dark paper, else lightened. */
    fun ink(argb: Int): Int = if (contrast(argb, PAPER_ARGB) >= READABLE) argb else color(argb)

    /**
     * The colour to store when [argb] was picked while night mode was on. White and light greys
     * are stored as the dark grey that looks like them, so they don't vanish on white paper once
     * night mode is off or in a PDF; every other colour is stored as picked.
     */
    fun pickedInk(argb: Int): Int {
        val rgb = intArrayOf((argb shr 16) and 0xFF, (argb shr 8) and 0xFF, argb and 0xFF)
        if (rgb.max() - rgb.min() > 12 || contrast(argb, 0xFFFFFFFF.toInt()) >= 2.0) return argb
        val grey = ((INK[0] - rgb.average()) / (INK[0] - PAPER[0]) * 255).roundToInt().coerceIn(0, 255)
        return (argb and 0xFF000000.toInt()) or (grey shl 16) or (grey shl 8) or grey
    }

    private const val PAPER_ARGB = 0xFF16171B.toInt()

    /** WCAG contrast of two colours (alpha ignored): 1 (same) to 21 (black on white). */
    private fun contrast(a: Int, b: Int): Double {
        val x = luminance(a)
        val y = luminance(b)
        return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05)
    }

    private fun luminance(argb: Int): Double {
        fun linear(c: Int) = (c / 255.0).let { if (it <= 0.04045) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
        return 0.2126 * linear((argb shr 16) and 0xFF) + 0.7152 * linear((argb shr 8) and 0xFF) + 0.0722 * linear(argb and 0xFF)
    }

    /** Strokes recoloured for the screen, kept while the original stroke lives. */
    private val nightStrokes = WeakHashMap<Stroke, Stroke>()

    /** [stroke] as drawn in night mode (itself when its colour doesn't change). */
    fun ink(stroke: Stroke): Stroke {
        val argb = stroke.brush.colorIntArgb
        val shown = ink(argb)
        if (shown == argb) return stroke
        return synchronized(nightStrokes) {
            nightStrokes[stroke]?.takeIf { it.brush.colorIntArgb == shown }
                ?: stroke.copy(stroke.brush.copyWithColorIntArgb(shown)).also { nightStrokes[stroke] = it }
        }
    }

    /** Shapes and text on the bare page follow [ink]; null for objects that go through the filter. */
    private fun inkElement(e: Element): Element? = when {
        e is ShapeElement && e.fillArgb == null -> ink(e.strokeArgb).let { if (it == e.strokeArgb) e else e.copy(strokeArgb = it) }
        e is TextElement && e.backgroundArgb == null -> ink(e.colorArgb).let { if (it == e.colorArgb) e else e.copy(colorArgb = it) }
        else -> null
    }

    fun isDarkPaper(argb: Int): Boolean =
        0.299 * Color.red(argb) + 0.587 * Color.green(argb) + 0.114 * Color.blue(argb) < 128

    /** Runs [content], through the night filter if [on] (drawn into a layer, then filtered). */
    inline fun draw(canvas: Canvas, on: Boolean, content: () -> Unit) {
        if (!on) {
            content()
            return
        }
        val save = saveFiltered(canvas)
        content()
        canvas.restoreToCount(save)
    }

    fun saveFiltered(canvas: Canvas): Int = canvas.saveLayer(null, if (blackPaper) blackPaint else greyPaint)

    /**
     * Draws objects in their order. In night mode, runs of them share one filtered layer; pictures
     * are drawn unfiltered unless [invertPictures], shapes and text in their night ink.
     */
    fun drawElements(canvas: Canvas, elements: List<Element>, night: Boolean, invertPictures: Boolean, drawOne: (Element) -> Unit) {
        var layer = -1
        for (e in elements) {
            val ink = if (night) inkElement(e) else null
            val filtered = night && ink == null && (invertPictures || e !is ImageElement)
            if (filtered && layer < 0) layer = saveFiltered(canvas)
            if (!filtered && layer >= 0) {
                canvas.restoreToCount(layer)
                layer = -1
            }
            drawOne(ink ?: e)
        }
        if (layer >= 0) canvas.restoreToCount(layer)
    }
}
