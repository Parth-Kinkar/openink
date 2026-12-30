package io.github.parthkinkar.openink.canvas

import io.github.parthkinkar.openink.model.TapeElement
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import androidx.ink.strokes.Stroke
import io.github.parthkinkar.openink.model.Element
import io.github.parthkinkar.openink.model.ImageElement
import io.github.parthkinkar.openink.model.PageStyle
import io.github.parthkinkar.openink.model.ShapeElement
import io.github.parthkinkar.openink.model.StickyElement
import io.github.parthkinkar.openink.model.TableElement
import io.github.parthkinkar.openink.model.TextElement
import java.util.WeakHashMap
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Night mode for documents: light paper shown dark, like the night mode of a PDF viewer. Lightness
 * is inverted but hues are kept (red stays reddish, blue stays bluish): an invert followed by a
 * 180° hue turn, squeezed into [PAPER]…[INK] so it's neither pure black nor pure white.
 *
 * Paper and PDF pages go through that colour filter. Ink, shapes and text on the bare page don't: a
 * colour that reads well on dark paper is shown exactly as picked, and only darker ones are
 * lightened ([ink]). Sticky notes and other filled objects keep their colour, dimmed ([fill]).
 *
 * All of it happens on the way to the screen only. Nothing stored or exported changes.
 */
object NightMode {

    /** What white paper becomes, and what black ink becomes. */
    private val PAPER = intArrayOf(22, 23, 27)
    private val BLACK_PAPER = intArrayOf(0, 0, 0)
    private val INK = intArrayOf(232, 232, 235)
    private val INK_ON_BLACK = intArrayOf(241, 243, 245)

    /** The area around pages in night mode, when the app itself is in light mode. */
    const val DESK = 0xFF2B2D32.toInt()

    /** The same with [blackPaper]; the thin line around each page still shows where it ends. */
    const val BLACK_DESK = 0xFF000000.toInt()

    /**
     * Pure black paper instead of dark grey (a setting; the open notebook's view sets it). It looks the
     * same as a notebook with black paper: the same dots and lines ([onBlack]), the same pen colours
     * ([blackInks]). Only filled objects stay dimmed ([fill]), or they would glare in the dark.
     */
    @Volatile var blackPaper = false

    /** Pen colours for light paper → the ones in their place for dark paper, both without alpha (see [blackPaper]). */
    @Volatile var blackInks: Map<Int, Int> = emptyMap()

    /** Light paper as it's drawn at night with [blackPaper]: black, with the lines black paper has. */
    fun onBlack(style: PageStyle): PageStyle = style.copy(
        paperArgb = BLACK_DESK,
        lineArgb = if (style.lineArgb == 0) 0 else ink(style.lineArgb), accentArgb = if (style.accentArgb == 0) 0 else ink(style.accentArgb),
    )

    private val greyMatrix = matrixFor(PAPER, INK)
    private val blackMatrix = matrixFor(BLACK_PAPER, INK_ON_BLACK)
    private val matrix get() = if (blackPaper) blackMatrix else greyMatrix

    /** 4×5 colour matrix (rows R, G, B, A; the last column is an offset in 0–255). */
    private fun matrixFor(paper: IntArray, ink: IntArray): FloatArray {
        val hueTurn = arrayOf(
            floatArrayOf(-0.574f, 1.430f, 0.144f),
            floatArrayOf(0.426f, 0.430f, 0.144f),
            floatArrayOf(0.426f, 1.430f, -0.856f),
        )
        return FloatArray(20).also { m ->
            for (row in 0..2) {
                val range = (ink[row] - paper[row]) / 255f
                for (col in 0..2) m[row * 5 + col] = -range * hueTurn[row][col]
                m[row * 5 + 4] = ink[row].toFloat()
            }
            m[18] = 1f // alpha unchanged
        }
    }

    private val greyPaint by lazy { Paint().apply { colorFilter = ColorMatrixColorFilter(ColorMatrix(greyMatrix)) } }
    private val blackPaint by lazy { Paint().apply { colorFilter = ColorMatrixColorFilter(ColorMatrix(blackMatrix)) } }

    /** The night colours as a colour matrix (4 × 5), for pictures of pages shown in the app's own screens. */
    fun matrix(): FloatArray = if (blackPaper) blackMatrix else greyMatrix

    private fun argb(a: Int, r: Int, g: Int, b: Int) = (a shl 24) or (r shl 16) or (g shl 8) or b

    /** How one colour looks in night mode (the same maths as the filter), keeping its alpha. */
    fun color(argb: Int): Int {
        val matrix = matrix
        val r = (argb shr 16 and 0xFF)
        val g = (argb shr 8 and 0xFF)
        val b = (argb and 0xFF)
        fun channel(row: Int) =
            (matrix[row * 5] * r + matrix[row * 5 + 1] * g + matrix[row * 5 + 2] * b + matrix[row * 5 + 4]).roundToInt().coerceIn(0, 255)
        return argb((argb ushr 24), channel(0), channel(1), channel(2))
    }

    /** The least contrast with the dark paper at which ink keeps its own colour. */
    private const val READABLE = 4.0

    /** How ink of this colour looks in night mode: unchanged if it reads well on dark paper, else lightened. */
    fun ink(argb: Int): Int {
        if (blackPaper) blackInks[argb and 0xFFFFFF]?.let { return (argb and 0xFF000000.toInt()) or it }
        return if (contrast(argb, PAPER_ARGB) >= READABLE) argb else color(argb)
    }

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
    fun ink(stroke: Stroke): Stroke = recoloured(stroke, ink(stroke.brush.colorIntArgb))

    /** A stroke on coloured sticky paper uses the same night contrast rule as text on that fill. */
    fun stickyInk(stroke: Stroke, fillArgb: Int): Stroke =
        recoloured(stroke, onFill(stroke.brush.colorIntArgb, fillArgb))

    private fun recoloured(stroke: Stroke, shown: Int): Stroke {
        if (shown == stroke.brush.colorIntArgb) return stroke
        return synchronized(nightStrokes) {
            nightStrokes[stroke]?.takeIf { it.brush.colorIntArgb == shown }
                ?: stroke.copy(stroke.brush.copyWithColorIntArgb(shown)).also { nightStrokes[stroke] = it }
        }
    }

    // ---- Filled objects (sticky notes, tables, text boxes and shapes with a fill) --------------

    /** White and near-white fills are paper: they turn dark like the page does. */
    private fun isPaperLike(argb: Int) = minOf((argb shr 16 and 0xFF), (argb shr 8 and 0xFF), (argb and 0xFF)) >= 0xF0

    /** A fill so dark that it would vanish on the night page: it turns light, as black ink does. */
    private fun vanishes(argb: Int) = contrast(argb, PAPER_ARGB) < 1.35

    /** How much of a fill's brightness stays: all of it for dark colours, 70% for bright ones, which would glare. */
    private fun dim(argb: Int) = 1.0 - 0.3 * ((luminance(argb) - 0.15) / 0.35).coerceIn(0.0, 1.0)

    private fun scaled(argb: Int, by: Double) = argb(
        (argb ushr 24), ((argb shr 16 and 0xFF) * by).roundToInt(), ((argb shr 8 and 0xFF) * by).roundToInt(), ((argb and 0xFF) * by).roundToInt(),
    )

    /** How a fill looks in night mode: the colour that was picked, dimmed so it doesn't glare. */
    fun fill(argb: Int): Int = if (isPaperLike(argb) || vanishes(argb)) color(argb) else scaled(argb, dim(argb))

    /** How text or a line of colour [argb] looks on a fill of colour [fillArgb], which is shown as [fill]. */
    fun onFill(argb: Int, fillArgb: Int): Int = when {
        isPaperLike(fillArgb) -> ink(argb)
        vanishes(fillArgb) -> color(argb)
        // Darker than its fill: dimmed as much as the fill, so it stays as readable as in the day.
        luminance(argb) < luminance(fillArgb) -> scaled(argb, dim(fillArgb))
        else -> argb
    }

    /** Objects drawn in their own night colours; null for objects that go through the filter. */
    fun nightElement(e: Element): Element? = when (e) {
        is TapeElement -> e.copy(color = fill(e.opaqueColor))
        is ShapeElement -> e.copy(strokeArgb = ink(e.strokeArgb), fillArgb = e.fillArgb?.let(::fill))
        is TextElement -> e.copy(
            colorArgb = e.backgroundArgb?.let { onFill(e.colorArgb, it) } ?: ink(e.colorArgb),
            backgroundArgb = e.backgroundArgb?.let(::fill),
        )
        is StickyElement -> e.copy(
            textArgb = onFill(e.textArgb, e.fillArgb),
            fillArgb = fill(e.fillArgb),
            ink = if (e.ink.isEmpty()) e.ink else e.ink.map { stickyInk(it, e.fillArgb) },
        )
        is TableElement -> {
            fun on(argb: Int, fillArgb: Int?) = fillArgb?.let { onFill(argb, it) } ?: ink(argb)
            e.copy(
                borderArgb = on(e.borderArgb, e.fillArgb), textArgb = on(e.textArgb, e.fillArgb), fillArgb = e.fillArgb?.let(::fill),
                cells = e.cells.map { c ->
                    if (c.fillArgb == null && c.textArgb == null && c.borderArgb == null) c
                    else c.copy(fillArgb = c.fillArgb?.let(::fill), textArgb = on(c.textArgb ?: e.textArgb, c.fillArgb ?: e.fillArgb), borderArgb = c.borderArgb?.let { on(it, e.fillArgb) })
                },
            )
        }
        else -> null
    }

    fun isDarkPaper(argb: Int): Boolean =
        0.299 * (argb shr 16 and 0xFF) + 0.587 * (argb shr 8 and 0xFF) + 0.114 * (argb and 0xFF) < 128

    /** Draws paper of [style] with [content], which gets the style to draw. Black night paper isn't filtered: it is drawn as black paper. */
    inline fun drawPaper(canvas: Canvas, night: Boolean, style: PageStyle, content: (PageStyle) -> Unit) {
        if (night && blackPaper) content(onBlack(style)) else draw(canvas, night) { content(style) }
    }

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
     * are drawn unfiltered unless [invertPictures], shapes, text, notes and tables in their night colours.
     */
    fun drawElements(canvas: Canvas, elements: List<Element>, night: Boolean, invertPictures: Boolean, drawOne: (Element) -> Unit) {
        var layer = -1
        for (e in elements) {
            val own = if (night) nightElement(e) else null
            val filtered = night && own == null && (invertPictures || e !is ImageElement)
            if (filtered && layer < 0) layer = saveFiltered(canvas)
            if (!filtered && layer >= 0) {
                canvas.restoreToCount(layer)
                layer = -1
            }
            drawOne(own ?: e)
        }
        if (layer >= 0) canvas.restoreToCount(layer)
    }
}
