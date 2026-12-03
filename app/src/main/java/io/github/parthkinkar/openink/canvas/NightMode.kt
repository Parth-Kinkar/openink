package io.github.parthkinkar.openink.canvas

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import io.github.parthkinkar.openink.model.Element
import io.github.parthkinkar.openink.model.ImageElement
import kotlin.math.roundToInt

/**
 * Night mode for documents: light paper shown dark, like the night mode of a PDF viewer. Lightness
 * is inverted but hues are kept (red stays reddish, blue stays bluish): an invert followed by a
 * 180° hue turn, squeezed into [PAPER]…[INK] so it's neither pure black nor pure white.
 *
 * It's a colour filter on the way to the screen only. Nothing stored or exported changes.
 */
object NightMode {

    /** What white paper becomes, and what black ink becomes. */
    private val PAPER = intArrayOf(22, 23, 27)
    private val INK = intArrayOf(232, 232, 235)

    /** The area around pages in night mode, when the app itself is in light mode. */
    const val DESK = 0xFF2B2D32.toInt()

    /** 4×5 colour matrix (rows R, G, B, A; the last column is an offset in 0–255). */
    private val matrix: FloatArray = run {
        val hueTurn = arrayOf(
            floatArrayOf(-0.574f, 1.430f, 0.144f),
            floatArrayOf(0.426f, 0.430f, 0.144f),
            floatArrayOf(0.426f, 1.430f, -0.856f),
        )
        FloatArray(20).also { m ->
            for (row in 0..2) {
                val range = (INK[row] - PAPER[row]) / 255f
                for (col in 0..2) m[row * 5 + col] = -range * hueTurn[row][col]
                m[row * 5 + 4] = INK[row].toFloat()
            }
            m[18] = 1f // alpha unchanged
        }
    }

    private val paint = Paint().apply { colorFilter = ColorMatrixColorFilter(ColorMatrix(matrix)) }

    /** How one colour looks in night mode (the same maths as the filter), keeping its alpha. */
    fun color(argb: Int): Int {
        val r = Color.red(argb)
        val g = Color.green(argb)
        val b = Color.blue(argb)
        fun channel(row: Int) =
            (matrix[row * 5] * r + matrix[row * 5 + 1] * g + matrix[row * 5 + 2] * b + matrix[row * 5 + 4]).roundToInt().coerceIn(0, 255)
        return Color.argb(Color.alpha(argb), channel(0), channel(1), channel(2))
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

    fun saveFiltered(canvas: Canvas): Int = canvas.saveLayer(null, paint)

    /**
     * Draws objects in their order. In night mode, runs of them share one filtered layer; pictures
     * are drawn unfiltered unless [invertPictures].
     */
    fun drawElements(canvas: Canvas, elements: List<Element>, night: Boolean, invertPictures: Boolean, drawOne: (Element) -> Unit) {
        var layer = -1
        for (e in elements) {
            val filtered = night && (invertPictures || e !is ImageElement)
            if (filtered && layer < 0) layer = saveFiltered(canvas)
            if (!filtered && layer >= 0) {
                canvas.restoreToCount(layer)
                layer = -1
            }
            drawOne(e)
        }
        if (layer >= 0) canvas.restoreToCount(layer)
    }
}
