package io.github.parthkinkar.openink.canvas

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import androidx.ink.strokes.Stroke
import io.github.parthkinkar.openink.model.Element
import io.github.parthkinkar.openink.model.PageStyle
import io.github.parthkinkar.openink.model.PageTemplate
import io.github.parthkinkar.openink.model.PdfBackground
import java.io.File
import kotlin.math.floor
import kotlin.math.max

/**
 * Draws paper: its colour and its line pattern (ruled, grid, dots), following a [PageStyle].
 * Everything is in page/canvas coordinates (points). Thread-safe (no shared mutable Paints), so
 * thumbnails and PDFs can be drawn on background threads.
 */
object PagePainter {

    // Pattern geometry at density 5 / line width 3 (the original look).
    private const val RULED_SPACING = 24f // ~8.5 mm
    private const val RULED_TOP = 72f
    private const val RULED_BOTTOM = 24f
    private const val GRID_SPACING = 18f // 1/4 inch
    private const val DOT_SPACING = 18f
    private const val LINE_WIDTH = 0.6f
    private const val GRID_WIDTH = 0.5f
    private const val DOT_RADIUS = 0.9f

    /** Endless patterns thin out until lines are at least this far apart on screen. */
    private const val MIN_SCREEN_SPACING_PX = 12f

    private fun isDark(argb: Int): Boolean {
        val l = 0.299 * Color.red(argb) + 0.587 * Color.green(argb) + 0.114 * Color.blue(argb)
        return l < 128
    }

    /** Line colours that stay visible on light and on dark paper. */
    private fun lineColor(style: PageStyle) = if (isDark(style.paperArgb)) 0x66B9C7E6 else 0xFFC9D6EA.toInt()
    private fun gridColor(style: PageStyle) = if (isDark(style.paperArgb)) 0x40FFFFFF else 0xFFDDE3EA.toInt()
    private fun dotColor(style: PageStyle) = if (isDark(style.paperArgb)) 0x80FFFFFF.toInt() else 0xFFAEB8C6.toInt()

    /**
     * The printed horizontal lines of ruled or grid paper ([page] as in [drawLines]; the endless
     * canvas's go on for ever around [nearY]), or null for blank and dotted paper.
     */
    fun printedLines(style: PageStyle, page: Boolean, nearY: Float): Tidy.Guide? {
        val spacing = when (style.template) {
            PageTemplate.RULED -> style.spacing(RULED_SPACING)
            PageTemplate.GRID -> style.spacing(GRID_SPACING)
            else -> return null
        }
        if (!page) {
            val first = (floor(nearY / spacing) - 50) * spacing
            return Tidy.Guide(first, spacing, first + 100 * spacing)
        }
        val first = if (style.template == PageTemplate.RULED) RULED_TOP else spacing
        val end = style.height - if (style.template == PageTemplate.RULED) RULED_BOTTOM else 0f
        return Tidy.Guide(first, spacing, first + max(0f, floor((end - first) / spacing)) * spacing)
    }

    /**
     * A whole page: paper colour plus pattern, within 0,0 – width,height. Pass [pxPerPt] when
     * drawing very small (previews) so lines stay at least 1 px wide; spacing is never changed.
     */
    fun drawPaper(canvas: Canvas, style: PageStyle, pxPerPt: Float? = null, background: ((Canvas) -> Unit)? = null) {
        canvas.drawRect(0f, 0f, style.width, style.height, Paint().apply { color = style.paperArgb })
        // An imported PDF page goes between the paper colour and the lines.
        background?.invoke(canvas)
        drawLines(canvas, style, RectF(0f, 0f, style.width, style.height), scale = pxPerPt, page = true)
    }

    /** "Page 7" at the top left of a page of side notes: the page they belong to. */
    fun drawSource(canvas: Canvas, number: Int, dark: Boolean) {
        canvas.drawText("Page $number", 24f, 24f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (dark) 0xFF8A8D99.toInt() else 0xFF9598A5.toInt(); textSize = 10f })
    }

    /**
     * Endless pattern for the infinite canvas, drawn only over [visible] (canvas coordinates; the
     * canvas must already be scaled to [scale] px per point). Paper colour is drawn by the caller.
     */
    fun drawPattern(canvas: Canvas, style: PageStyle, visible: RectF, scale: Float) {
        drawLines(canvas, style, visible, scale, page = false)
    }

    /**
     * [page] = a page with margins (ruled lines start below a top margin). [scale] = px per point
     * for level of detail when zoomed out; null draws every line.
     */
    private fun drawLines(canvas: Canvas, style: PageStyle, area: RectF, scale: Float?, page: Boolean) {
        val base = when (style.template) {
            PageTemplate.BLANK -> return
            PageTemplate.RULED -> RULED_SPACING
            PageTemplate.GRID -> GRID_SPACING
            PageTemplate.DOTTED -> DOT_SPACING
        }
        var spacing = style.spacing(base)
        // Endless patterns thin out when zoomed far out; pages always show the true spacing.
        if (scale != null && !page) while (spacing * scale < MIN_SCREEN_SPACING_PX) spacing *= 2
        // Lines at least ~1 px wide on screen, however far out we zoom.
        val minWidth = if (scale != null) 1f / scale else 0f

        when (style.template) {
            PageTemplate.RULED -> {
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = lineColor(style)
                    strokeWidth = maxOf(style.stroke(LINE_WIDTH), minWidth)
                }
                val top = if (page) RULED_TOP else floor(area.top / spacing) * spacing
                val bottom = if (page) area.bottom - RULED_BOTTOM else area.bottom
                val ys = generateSequence(top) { it + spacing }.takeWhile { it < bottom }.toList()
                canvas.drawLines(FloatArray(ys.size * 4) { i ->
                    when (i % 4) { 0 -> area.left; 1 -> ys[i / 4]; 2 -> area.right; else -> ys[i / 4] }
                }, paint)
            }
            PageTemplate.GRID -> {
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = gridColor(style)
                    strokeWidth = maxOf(style.stroke(GRID_WIDTH), minWidth)
                }
                val x0 = if (page) spacing else floor(area.left / spacing) * spacing
                val y0 = if (page) spacing else floor(area.top / spacing) * spacing
                val xs = generateSequence(x0) { it + spacing }.takeWhile { it < area.right }.toList()
                val ys = generateSequence(y0) { it + spacing }.takeWhile { it < area.bottom }.toList()
                canvas.drawLines(FloatArray(ys.size * 4) { i ->
                    when (i % 4) { 0 -> area.left; 1 -> ys[i / 4]; 2 -> area.right; else -> ys[i / 4] }
                }, paint)
                canvas.drawLines(FloatArray(xs.size * 4) { i ->
                    when (i % 4) { 0 -> xs[i / 4]; 1 -> area.top; 2 -> xs[i / 4]; else -> area.bottom }
                }, paint)
            }
            PageTemplate.DOTTED -> {
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = dotColor(style)
                    strokeCap = Paint.Cap.ROUND
                    strokeWidth = maxOf(style.stroke(DOT_RADIUS) * 2, 2.5f * minWidth)
                }
                val x0 = if (page) spacing else floor(area.left / spacing) * spacing
                val y0 = if (page) spacing else floor(area.top / spacing) * spacing
                val cols = ((area.right - x0) / spacing).toInt().coerceAtLeast(0) + 1
                val rows = ((area.bottom - y0) / spacing).toInt().coerceAtLeast(0) + 1
                val points = FloatArray(cols * rows * 2)
                var k = 0
                for (r in 0 until rows) for (c in 0 until cols) {
                    points[k++] = x0 + c * spacing
                    points[k++] = y0 + r * spacing
                }
                canvas.drawPoints(points, paint)
            }
            PageTemplate.BLANK -> Unit
        }
    }

    /**
     * Renders part of an infinite canvas ([area], canvas coordinates) into a [widthPx]×[heightPx]
     * bitmap, scaled to fit and centred. Used for library thumbnails and the minimap.
     */
    fun renderCanvas(
        style: PageStyle,
        strokes: List<Stroke>,
        elements: List<Element>,
        assets: AssetSource?,
        area: RectF,
        renderer: CanvasStrokeRenderer,
        widthPx: Int,
        heightPx: Int,
        /** Night mode (the on-screen minimap only; thumbnails keep the real colours). */
        night: Boolean = false,
        invertPictures: Boolean = false,
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val scale = minOf(widthPx / area.width(), heightPx / area.height())
        val matrix = Matrix().apply {
            setTranslate(-area.centerX(), -area.centerY())
            postScale(scale, scale)
            postTranslate(widthPx / 2f, heightPx / 2f)
        }
        canvas.setMatrix(matrix)
        val visible = RectF(0f, 0f, widthPx.toFloat(), heightPx.toFloat())
        Matrix().also { matrix.invert(it) }.mapRect(visible)
        NightMode.draw(canvas, night) {
            canvas.drawColor(style.paperArgb)
            drawPattern(canvas, style, visible, scale)
        }
        NightMode.drawElements(canvas, elements, night, invertPictures) { ElementPainter.draw(canvas, it, assets) }
        val dim = TaskMarks.dimmer(elements)
        InkOrder.draw(canvas, strokes, dark = night || isDark(style.paperArgb)) { stroke ->
            (if (night) NightMode.ink(stroke) else stroke).let { renderer.draw(canvas, dim?.invoke(it) ?: it, matrix) }
        }
        return bitmap
    }

    /** One small picture of a PDF page, kept between thumbnails. */
    class PdfMemo {
        private var bg: PdfBackground? = null
        private var scale = 0f
        private var picture: Bitmap? = null

        @Synchronized
        fun get(bg: PdfBackground, scale: Float, render: () -> Bitmap?): Bitmap? {
            if (this.bg != bg || this.scale != scale || picture == null) {
                picture = render()
                this.bg = bg
                this.scale = scale
            }
            return picture
        }
    }

    /** Renders a page into a bitmap [widthPx] wide (height follows the page size), for thumbnails. */
    fun renderThumbnail(
        style: PageStyle,
        strokes: List<Stroke>,
        elements: List<Element>,
        assets: AssetSource?,
        renderer: CanvasStrokeRenderer,
        widthPx: Int,
        pdf: Pair<File, PdfBackground>? = null,
        memo: PdfMemo? = null,
    ): Bitmap {
        val scale = widthPx / style.width
        val bitmap = Bitmap.createBitmap(widthPx, (style.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val matrix = Matrix().apply { setScale(scale, scale) }
        canvas.setMatrix(matrix)
        val background: ((Canvas) -> Unit)? = pdf?.let { (dir, bg) ->
            { c ->
                if (memo == null) PdfPageSource(dir).use { PdfPageSource.drawBlocking(c, it, bg, style.width, style.height, scale) }
                else memo.get(bg, scale) { PdfPageSource(dir).use { it.render(bg, scale) } }
                    ?.let { c.drawBitmap(it, null, RectF(0f, 0f, style.width, style.height), Paint(Paint.FILTER_BITMAP_FLAG)) }
            }
        }
        drawPaper(canvas, style, pxPerPt = scale, background = background) // pxPerPt keeps lines visible when small
        for (e in elements) ElementPainter.draw(canvas, e, assets)
        val dim = TaskMarks.dimmer(elements)
        val dark = PdfTones.isDark(pdf?.first, pdf?.second) ?: isDark(style.paperArgb)
        InkOrder.draw(canvas, strokes, dark) { renderer.draw(canvas, dim?.invoke(it) ?: it, matrix) }
        return bitmap
    }
}
