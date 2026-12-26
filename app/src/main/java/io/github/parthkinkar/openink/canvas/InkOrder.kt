package io.github.parthkinkar.openink.canvas

import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.ink.strokes.Stroke
import io.github.parthkinkar.openink.model.PdfBackground
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * The order ink is drawn in, everywhere (screen, thumbnails, exports): highlighter first, so it
 * always lies under pen ink. It is blended into what's below like a real marker: black print stays
 * fully black on light paper, white print stays white on dark paper.
 */
object InkOrder {

    private val onLight = Paint().apply { blendMode = BlendMode.MULTIPLY }
    private val onDark = Paint().apply { blendMode = BlendMode.SCREEN }

    fun isHighlighter(stroke: Stroke) = Brushes.isHighlighter(stroke.brush.family)

    /** Draws a layer of highlighter ink; [dark] = the paper looks dark where it goes. */
    inline fun highlights(canvas: Canvas, dark: Boolean, draw: () -> Unit) {
        val save = canvas.saveLayer(null, blend(dark))
        draw()
        canvas.restoreToCount(save)
    }

    fun blend(dark: Boolean): Paint = if (dark) onDark else onLight

    /** Calls [drawOne] for each of [strokes] in drawing order. */
    inline fun draw(canvas: Canvas, strokes: List<Stroke>, dark: Boolean, drawOne: (Stroke) -> Unit) {
        if (strokes.any(::isHighlighter)) highlights(canvas, dark) { for (s in strokes) if (isHighlighter(s)) drawOne(s) }
        for (s in strokes) if (!isHighlighter(s)) drawOne(s)
    }
}

/** Which imported PDF pages are dark (slides on a black background), found when a page is rendered. */
object PdfTones {
    private val dark = ConcurrentHashMap<String, Boolean>()

    private fun key(dir: File, bg: PdfBackground) = "${dir.path}/${bg.asset}#${bg.pageIndex}"

    /** Null until the page was rendered once. */
    fun isDark(dir: File?, bg: PdfBackground?): Boolean? = if (dir == null || bg == null) null else dark[key(dir, bg)]

    /** Measures the average lightness of a rendered whole page (see-through parts count as white). */
    fun note(dir: File, bg: PdfBackground, page: Bitmap) {
        val key = key(dir, bg)
        if (dark.containsKey(key)) return
        val pixels = IntArray(SIZE * SIZE)
        for (y in 0 until SIZE) for (x in 0 until SIZE) {
            pixels[y * SIZE + x] = page.getPixel((x * 2 + 1) * page.width / (SIZE * 2), (y * 2 + 1) * page.height / (SIZE * 2))
        }
        val light = pixels.sumOf { p ->
            val a = Color.alpha(p) / 255.0
            (0.299 * Color.red(p) + 0.587 * Color.green(p) + 0.114 * Color.blue(p)) * a + 255 * (1 - a)
        } / pixels.size
        dark[key] = light < 110
    }

    private const val SIZE = 24
}
