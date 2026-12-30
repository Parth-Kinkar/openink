package io.github.parthkinkar.openink.canvas

import io.github.parthkinkar.openink.model.LinkBox
import io.github.parthkinkar.openink.model.TapeElement
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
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
    private fun lineColor(style: PageStyle) = style.lineArgb.orElse { if (isDark(style.paperArgb)) 0x66B9C7E6 else 0xFFC9D6EA.toInt() }
    private fun gridColor(style: PageStyle) = style.lineArgb.orElse { if (isDark(style.paperArgb)) 0x40FFFFFF else 0xFFDDE3EA.toInt() }
    private fun dotColor(style: PageStyle) = style.lineArgb.orElse { if (isDark(style.paperArgb)) 0x80FFFFFF.toInt() else 0xFFAEB8C6.toInt() }
    private fun textColor(style: PageStyle) = style.lineArgb.orElse { if (isDark(style.paperArgb)) 0xB3D5DDEB.toInt() else 0xFF8792A6.toInt() }
    fun accentColor(style: PageStyle) = style.accentArgb.orElse { if (isDark(style.paperArgb)) 0xB3FF8A92.toInt() else 0xFFEE9AA0.toInt() }
    /** The normal lines' colour as shown in the template settings. */
    fun mainColor(style: PageStyle) = when (style.template) {
        PageTemplate.DOTTED -> dotColor(style)
        PageTemplate.GRID, PageTemplate.ISOMETRIC -> gridColor(style)
        else -> lineColor(style)
    }

    /** What typed text can stand on: the lines of [printedLines] and the rows of dotted paper, and the columns of grids and dots. */
    fun textGuide(style: PageStyle, page: Boolean, nearY: Float): TextGuide? {
        if (style.template == PageTemplate.DOTTED) {
            val step = style.spacing(DOT_SPACING)
            val first = if (page) step else (floor(nearY / step) - 50) * step
            val last = if (page) first + max(0f, floor((style.height - first) / step)) * step else first + 100 * step
            return TextGuide(first, step, last, 0f, step)
        }
        val g = printedLines(style, page, nearY) ?: return null
        return TextGuide(g.first, g.spacing, g.last, 0f, if (style.template == PageTemplate.GRID) g.spacing else 0f)
    }

    /** A colour the user picked, or an automatic one (0). */
    private inline fun Int.orElse(automatic: () -> Int) = if (this != 0) this else automatic()

    /**
     * The printed horizontal lines of ruled or grid paper ([page] as in [drawLines]; the endless
     * canvas's go on for ever around [nearY]), or null for blank and dotted paper.
     */
    fun printedLines(style: PageStyle, page: Boolean, nearY: Float): Tidy.Guide? {
        val spacing = when (style.template) {
            PageTemplate.RULED -> style.spacing(RULED_SPACING)
            PageTemplate.GRID -> style.spacing(GRID_SPACING)
            else -> return if (page) Templates.sheet(style)?.guide else null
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

    /** Only a page's lines, without its paper: over a PDF page that is there already. */
    fun drawPageLines(canvas: Canvas, style: PageStyle) = drawLines(canvas, style, RectF(0f, 0f, style.width, style.height), scale = null, page = true)

    /** "Page 7" at the top left of a page of side notes: the page they belong to. */
    fun drawSource(canvas: Canvas, number: Int, dark: Boolean, link: Boolean = false) {
        val argb = when {
            link -> if (dark) 0xFF8FA3FF else 0xFF3B5BDB
            else -> if (dark) 0xFF8A8D99 else 0xFF9598A5
        }
        canvas.drawText("Page $number", 24f, 24f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = argb.toInt(); textSize = 10f })
    }

    /** The mark "Notes" in an exported PDF, in [box]: readable on any page. */
    fun drawNotesMark(canvas: Canvas, box: LinkBox) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFE4E9FB.toInt() }
        val round = (box.bottom - box.top) / 2
        canvas.drawRoundRect(box.left, box.top, box.right, box.bottom, round, round, paint)
        paint.apply { color = 0xFF3B5BDB.toInt(); textSize = 8f; textAlign = Paint.Align.CENTER }
        canvas.drawText("Notes", (box.left + box.right) / 2, (box.top + box.bottom) / 2 + 2.8f, paint)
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
            else -> {
                if (page) Templates.sheet(style)?.let { drawSheet(canvas, style, it, scale) }
                else if (style.template == PageTemplate.ISOMETRIC) drawIsometric(canvas, style, area, scale)
                return
            }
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
            else -> Unit
        }
    }

    private fun drawIsometric(canvas: Canvas, style: PageStyle, area: RectF, scale: Float?) {
        var spacing = Templates.isometricSpacing(style)
        if (scale != null) while (spacing * scale < MIN_SCREEN_SPACING_PX) spacing *= 2
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = gridColor(style)
            strokeWidth = maxOf(style.stroke(GRID_WIDTH), if (scale != null) 1f / scale else 0f)
        }
        canvas.drawLines(Templates.coordinatesOf(Templates.isometric(area.left, area.top, area.right, area.bottom, spacing)), paint)
    }

    /** A page laid out by [Templates]: normal lines first, the coloured ones over them, then the words. */
    private fun drawSheet(canvas: Canvas, style: PageStyle, sheet: Templates.Sheet, scale: Float?) {
        val minWidth = if (scale != null) 1f / scale else 0f
        fun paint(tone: Templates.Tone) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.style = Paint.Style.STROKE
            color = when (tone) {
                Templates.Tone.LINE -> lineColor(style)
                Templates.Tone.GRID -> gridColor(style)
                Templates.Tone.ACCENT -> accentColor(style)
            }
            strokeWidth = maxOf(style.stroke(if (tone == Templates.Tone.GRID) GRID_WIDTH else LINE_WIDTH), minWidth)
        }
        if (sheet.dots.isNotEmpty()) canvas.drawPoints(sheet.dotPoints, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = dotColor(style)
            strokeCap = Paint.Cap.ROUND
            strokeWidth = maxOf(style.stroke(DOT_RADIUS) * 2, 2.5f * minWidth)
        })
        for (tone in listOf(Templates.Tone.GRID, Templates.Tone.LINE, Templates.Tone.ACCENT)) {
            val paint = paint(tone)
            sheet.coordinates[tone]?.let { canvas.drawLines(it, paint) }
            for (a in sheet.arcs) if (a.tone == tone) canvas.drawArc(a.cx - a.r, a.cy - a.r, a.cx + a.r, a.cy + a.r, a.start, a.sweep, false, paint)
            for (c in sheet.circles) if (c.tone == tone) canvas.drawCircle(c.cx, c.cy, c.r, paint)
            for (b in sheet.boxes) if (b.tone == tone) canvas.drawRoundRect(b.left, b.top, b.right, b.bottom, b.radius, b.radius, paint)
        }
        // Exact letter widths: rounded to whole pixels at this size, zoomed-in letters would overlap.
        val text = Paint(Paint.ANTI_ALIAS_FLAG or Paint.LINEAR_TEXT_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply { color = textColor(style) }
        for (l in sheet.labels) {
            text.textSize = l.size
            text.typeface = if (l.bold) BOLD else Typeface.DEFAULT
            text.textAlign = when { l.align < 0 -> Paint.Align.LEFT; l.align > 0 -> Paint.Align.RIGHT; else -> Paint.Align.CENTER }
            canvas.drawText(l.text, l.x, l.y, text)
        }
    }

    private val BOLD: Typeface by lazy { Typeface.create(Typeface.DEFAULT, 600, false) }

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
        NightMode.drawPaper(canvas, night, style) { paper ->
            canvas.drawColor(paper.paperArgb)
            drawPattern(canvas, paper, visible, scale)
        }
        NightMode.drawElements(canvas, elements.filterNot { it is TapeElement }, night, invertPictures) { ElementPainter.draw(canvas, it, assets, regionToCanvas = matrix, inkRenderer = renderer) }
        val dim = TaskMarks.dimmer(elements)
        InkOrder.draw(canvas, strokes, dark = night || isDark(style.paperArgb)) { stroke ->
            (if (night) NightMode.ink(stroke) else stroke).let { renderer.draw(canvas, dim?.invoke(it) ?: it, matrix) }
        }
        NightMode.drawElements(canvas, elements.filterIsInstance<TapeElement>(), night, invertPictures) { ElementPainter.draw(canvas, it, assets, regionToCanvas = matrix, inkRenderer = renderer) }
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
        for (e in elements) if (e !is TapeElement) ElementPainter.draw(canvas, e, assets, regionToCanvas = matrix, inkRenderer = renderer)
        val dim = TaskMarks.dimmer(elements)
        val dark = PdfTones.isDark(pdf?.first, pdf?.second) ?: isDark(style.paperArgb)
        InkOrder.draw(canvas, strokes, dark) { renderer.draw(canvas, dim?.invoke(it) ?: it, matrix) }
        for (e in elements) if (e is TapeElement) ElementPainter.draw(canvas, e, assets, regionToCanvas = matrix, inkRenderer = renderer)
        return bitmap
    }
}
