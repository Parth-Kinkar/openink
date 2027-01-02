package io.github.parthkinkar.openink.canvas

import io.github.parthkinkar.openink.model.TapeElement
import io.github.parthkinkar.openink.model.TapePattern
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.text.Layout
import android.graphics.Typeface
import android.text.StaticLayout
import android.text.TextPaint
import android.util.LruCache
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import io.github.parthkinkar.openink.model.Element
import io.github.parthkinkar.openink.model.ImageElement
import io.github.parthkinkar.openink.model.PdfPageElement
import io.github.parthkinkar.openink.model.ShapeElement
import io.github.parthkinkar.openink.model.ShapeKind
import io.github.parthkinkar.openink.model.StickyElement
import io.github.parthkinkar.openink.model.TextElement
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Where element painting gets pictures from. */
fun interface AssetSource {
    /** The decoded picture (or rendered PDF page), or null if it isn't available (yet). */
    fun bitmap(asset: String, pdfPage: Int): Bitmap?
}

/**
 * Decoded pictures for one notebook, kept in memory (up to [MAX_BYTES]). On screen, [bitmap]
 * never blocks: a missing picture is decoded in the background and [onLoaded] fires when it's
 * ready (the canvas then redraws). [blocking] is for background rendering (PDF, thumbnails).
 */
class AssetCache(val dir: File, private val onLoaded: () -> Unit = {}) : AssetSource {

    private val cache = object : LruCache<String, Bitmap>(MAX_BYTES) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }
    private val loading = mutableSetOf<String>()
    private val main = Handler(Looper.getMainLooper())

    override fun bitmap(asset: String, pdfPage: Int): Bitmap? {
        val key = "$asset#$pdfPage"
        cache.get(key)?.let { return it }
        synchronized(loading) { if (!loading.add(key)) return null }
        decoder.execute {
            val bitmap = runCatching { decode(asset, pdfPage) }.getOrNull()
            if (bitmap != null) cache.put(key, bitmap)
            synchronized(loading) { loading.remove(key) }
            main.post(onLoaded)
        }
        return null
    }

    /** Same pictures, but waits for decoding. Only call this off the main thread. */
    val blocking = AssetSource { asset, page ->
        val key = "$asset#$page"
        cache.get(key) ?: runCatching { decode(asset, page) }.getOrNull()?.also { cache.put(key, it) }
    }

    private fun decode(asset: String, pdfPage: Int): Bitmap {
        val file = File(dir, asset)
        if (asset.endsWith(".pdf", ignoreCase = true)) {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                PdfRenderer(fd).use { pdf ->
                    pdf.openPage(pdfPage).use { page ->
                        // ~150 dpi: sharp on screen at normal zoom without using too much memory.
                        val scale = 150f / 72f
                        val bmp = Bitmap.createBitmap((page.width * scale).toInt(), (page.height * scale).toInt(), Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(android.graphics.Color.WHITE)
                        page.render(bmp, null, Matrix().apply { setScale(scale, scale) }, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        return bmp
                    }
                }
            }
        }
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE // drawable into PDFs and bitmaps too
            // Imports make pictures smaller than this. One that got here another way would stop the app: Android draws 100 MB at most.
            val longest = maxOf(info.size.width, info.size.height)
            if (longest > MAX_SIDE) decoder.setTargetSize((info.size.width.toLong() * MAX_SIDE / longest).toInt().coerceAtLeast(1), (info.size.height.toLong() * MAX_SIDE / longest).toInt().coerceAtLeast(1))
        }
    }

    private companion object {
        const val MAX_BYTES = 96 * 1024 * 1024
        const val MAX_SIDE = 4096
        val decoder = Executors.newFixedThreadPool(2) { r -> Thread(r, "openink-assets") }
    }
}

/** Draws elements. The canvas must already be in the element's region coordinates (points). */
object ElementPainter {

    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val placeholderFill = Paint().apply { color = 0xFFE9ECEF.toInt() }
    private val placeholderLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xFFADB5BD.toInt()
        strokeWidth = 1f
    }

    /**
     * [hiddenWords]: character ranges of a text box drawn invisible (being erased).
     * [regionToCanvas] is the region's already-applied canvas transform, when the caller knows it
     * (required for the most accurate ink anti-aliasing on hardware canvases). The actual geometry
     * is always transformed by Canvas, not by the renderer's transform hint.
     */
    fun draw(
        canvas: Canvas, e: Element, assets: AssetSource?, hiddenWords: Collection<IntRange> = emptyList(),
        regionToCanvas: Matrix? = null, inkRenderer: CanvasStrokeRenderer? = null,
    ) {
        if (e is StickyElement && e.folded) { StickyFold.drawMarker(canvas, e); return }
        val save = canvas.save()
        canvas.translate(e.cx, e.cy)
        canvas.rotate(e.rotation)
        val box = RectF(-e.width / 2, -e.height / 2, e.width / 2, e.height / 2)
        when (e) {
            is TapeElement -> drawTape(canvas, box, e)
            is ImageElement -> drawImage(canvas, box, e, assets?.bitmap(e.asset, 0))
            is PdfPageElement -> drawBitmapOrPlaceholder(canvas, box, assets?.bitmap(e.asset, e.pageIndex))
            is TextElement -> drawText(canvas, box, e, hiddenWords)
            is ShapeElement -> drawShape(canvas, box, e)
            is StickyElement -> drawSticky(canvas, box, e, regionToCanvas, inkRenderer)
            is io.github.parthkinkar.openink.model.TableElement -> Tables.draw(canvas, box, e)
            is io.github.parthkinkar.openink.model.TaskMarkElement -> TaskMarks.draw(canvas, e)
            is io.github.parthkinkar.openink.model.LinkMarkElement -> LinkMarks.draw(canvas, e)
            is io.github.parthkinkar.openink.model.RecordingMarkElement -> RecordingMarks.draw(canvas, e)
        }
        canvas.restoreToCount(save)
    }

    /** Interactive preview only. The alpha is applied to the whole tape (pattern included),
     * with a bounded local layer; static painting always uses [draw] and remains opaque.
     */
    fun drawTapePreview(canvas: Canvas, tape: TapeElement, alpha: Int) {
        if (alpha >= 255) {
            draw(canvas, tape, null)
            return
        }
        val save = canvas.save()
        canvas.translate(tape.cx, tape.cy)
        canvas.rotate(tape.rotation)
        val box = RectF(-tape.width / 2, -tape.height / 2, tape.width / 2, tape.height / 2)
        val layer = canvas.saveLayerAlpha(box, alpha.coerceIn(0, 255))
        drawTape(canvas, box, tape)
        canvas.restoreToCount(layer)
        canvas.restoreToCount(save)
    }

    private fun drawTape(canvas: Canvas, box: RectF, tape: TapeElement) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tape.opaqueColor }
        canvas.drawRect(box, paint)
        if (tape.pattern == TapePattern.SOLID) return
        canvas.clipRect(box)
        paint.color = if (android.graphics.Color.luminance(tape.opaqueColor) > 0.4f) 0x44000000 else 0x55FFFFFF
        val step = maxOf(4f, tape.height / 3f, tape.width / 2048f)
        paint.strokeWidth = step / 3f
        for (i in 0..(tape.width / step).toInt() + 3) {
            val x = box.left + (i + 0.5f) * step
            if (tape.pattern == TapePattern.STRIPES) {
                canvas.drawLine(x, box.top, x - tape.height, box.bottom, paint)
            } else {
                for (row in -1..1) canvas.drawCircle(x, row * step, step / 6f, paint)
            }
        }
    }

    private fun drawBitmapOrPlaceholder(canvas: Canvas, box: RectF, bitmap: Bitmap?) {
        if (bitmap != null && !bitmap.isRecycled) {
            canvas.drawBitmap(bitmap, null, box, bitmapPaint)
        } else {
            canvas.drawRect(box, placeholderFill)
            canvas.drawRect(box, placeholderLine)
        }
    }

    private val imagePaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

    /** A picture: its cropped part, rounded corners, opacity, then the border on top. */
    private fun drawImage(canvas: Canvas, box: RectF, e: ImageElement, bitmap: Bitmap?) {
        val radius = e.cornerRadius.coerceIn(0f, 1f) * minOf(box.width(), box.height()) / 2
        val save = canvas.save()
        if (radius > 0f) canvas.clipPath(Path().apply { addRoundRect(box, radius, radius, Path.Direction.CW) })
        if (bitmap != null && !bitmap.isRecycled) {
            val src = android.graphics.Rect(
                (e.cropLeft * bitmap.width).toInt(), (e.cropTop * bitmap.height).toInt(),
                (e.cropRight * bitmap.width).toInt().coerceAtLeast(1), (e.cropBottom * bitmap.height).toInt().coerceAtLeast(1),
            )
            imagePaint.alpha = (e.opacity.coerceIn(0f, 1f) * 255).toInt()
            if (e.mirrored) canvas.scale(-1f, 1f, box.centerX(), box.centerY())
            canvas.drawBitmap(bitmap, src, box, imagePaint)
        } else {
            canvas.drawRect(box, placeholderFill)
            canvas.drawRect(box, placeholderLine)
        }
        canvas.restoreToCount(save)
        if (e.borderWidth > 0f) {
            val half = e.borderWidth / 2
            val inner = RectF(box.left + half, box.top + half, box.right - half, box.bottom - half)
            val r = (radius - half).coerceAtLeast(0f)
            canvas.drawRoundRect(inner, r, r, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = e.borderWidth
                color = e.borderArgb
            })
        }
    }

    private fun drawText(canvas: Canvas, box: RectF, e: TextElement, hiddenWords: Collection<IntRange>) {
        e.backgroundArgb?.let { canvas.drawRect(box, Paint().apply { color = it }) }
        val layout = TextMeasure.boxLayout(e, box.width(), hiddenWords)
        canvas.save()
        // Tight lines let the last one's tails reach out of the box a little.
        val out = if (TextMeasure.plain(e)) 0f else e.fontSize / 2
        // In Sans, because its own font isn't here, the text can need more lines than the box has: show them all.
        val fontMissing = OwnFonts.idOf(e.font) != null && OwnFonts.typeface(e.font) == null
        val bottom = if (fontMissing) maxOf(box.bottom, box.top + layout.height + 2 * TextMeasure.PAD) else box.bottom
        canvas.clipRect(box.left - out, box.top - out, box.right + out, bottom + out)
        canvas.translate(box.left + TextMeasure.PAD, box.top + TextMeasure.PAD)
        layout.draw(canvas)
        canvas.restore()
    }

    // A renderer is not shared by the editor, thumbnail and export threads. Force paths on the
    // fallback renderer: a PDF/bitmap Canvas cannot draw the GPU meshes used by the screen.
    private val stickyInkRenderer = ThreadLocal.withInitial { Brushes.createOffscreenRenderer() }

    /** A sticky note: paper, text, then the note's own handwriting, all in its local frame. */
    private fun drawSticky(
        canvas: Canvas, box: RectF, e: StickyElement, regionToCanvas: Matrix?, inkRenderer: CanvasStrokeRenderer?,
    ) {
        val stickyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val f = StickyMeasure.fold(e)
        val paper = Path().apply {
            moveTo(box.left, box.top); lineTo(box.right, box.top); lineTo(box.right, box.bottom - f)
            lineTo(box.right - f, box.bottom); lineTo(box.left, box.bottom); close()
        }
        val unit = e.width / 100f
        stickyPaint.style = Paint.Style.FILL
        stickyPaint.color = e.fillArgb
        stickyPaint.setShadowLayer(2.5f * unit, 0f, 1.2f * unit, 0x38000000)
        canvas.drawPath(paper, stickyPaint)
        stickyPaint.clearShadowLayer()
        // The folded flap: a darker triangle lying on the paper.
        val flap = Path().apply {
            moveTo(box.right - f, box.bottom); lineTo(box.right, box.bottom - f); lineTo(box.right - f, box.bottom - f); close()
        }
        stickyPaint.color = darker(e.fillArgb, 0.82f)
        canvas.drawPath(flap, stickyPaint)

        val layout = StickyMeasure.layout(e)
        val pad = StickyMeasure.pad(e)
        val ref = StickyMeasure.reference(e)
        val free = box.height() - 2 * pad - ref - layout.height
        val shift = when (e.valign) {
            "CENTER" -> free / 2
            "BOTTOM" -> free
            else -> 0f
        }.coerceAtLeast(0f)
        canvas.save()
        canvas.clipRect(box)
        canvas.translate(box.left, box.top)
        PassageLinks.drawReference(canvas, e)
        canvas.translate(pad, pad + ref + shift)
        layout.draw(canvas)
        canvas.restore()
        if (e.ink.isNotEmpty()) drawStickyInk(canvas, box, paper, e, regionToCanvas, inkRenderer)
    }

    /**
     * Handwriting belongs to the note rather than the page. Clip the whole stroke (including its
     * brush width and the cutout at the lower-right corner), then scale both axes by the width
     * ratio only. Text auto-fit may extend or shrink the clip but must never stretch the writing.
     */
    private fun drawStickyInk(
        canvas: Canvas, box: RectF, paper: Path, e: StickyElement,
        regionToCanvas: Matrix?, inkRenderer: CanvasStrokeRenderer?,
    ) {
        val k = StickyInkGeometry.scale(e)
        val save = canvas.save()
        try {
            canvas.clipPath(paper)
            canvas.translate(box.left, box.top)
            canvas.scale(k, k)
            val m = if (regionToCanvas != null) Matrix(regionToCanvas).apply {
                preTranslate(e.cx, e.cy)
                preRotate(e.rotation)
                preTranslate(box.left, box.top)
                preScale(k, k)
            } else currentMatrix(canvas)
            val renderer = inkRenderer ?: stickyInkRenderer.get()
            InkOrder.draw(canvas, e.ink, dark = NightMode.isDarkPaper(e.fillArgb)) { stroke ->
                renderer.draw(canvas, stroke, m)
            }
        } finally {
            canvas.restoreToCount(save)
        }
    }

    /** Compose's Type editor already owns the paper, text and rotation. Paint only the
     * persisted handwriting, measured from that editor's top-left corner. */
    fun drawStickyInkOverlay(canvas: Canvas, e: StickyElement, height: Float, pxPerPt: Float) {
        if (e.ink.isEmpty() || height <= 0f || pxPerPt <= 0f) return
        val open = e.opened().copy(cx = e.width / 2, cy = height / 2, height = height, rotation = 0f)
        val box = RectF(-open.width / 2, -height / 2, open.width / 2, height / 2)
        val f = StickyMeasure.fold(open)
        val paper = Path().apply {
            moveTo(box.left, box.top); lineTo(box.right, box.top); lineTo(box.right, box.bottom - f)
            lineTo(box.right - f, box.bottom); lineTo(box.left, box.bottom); close()
        }
        val save = canvas.save()
        try {
            canvas.translate(open.cx, open.cy)
            drawStickyInk(canvas, box, paper, open, Matrix().apply { setScale(pxPerPt, pxPerPt) }, null)
        } finally { canvas.restoreToCount(save) }
    }

    // The fallback is needed for legacy call sites. Bitmap/PDF canvases give an exact matrix;
    // screen call sites can pass the known explicit transform rather than depending on this API.
    @Suppress("DEPRECATION")
    private fun currentMatrix(canvas: Canvas): Matrix = canvas.matrix

    private fun darker(argb: Int, k: Float): Int {
        val a = argb ushr 24
        val r = ((argb shr 16 and 0xFF) * k).toInt()
        val g = ((argb shr 8 and 0xFF) * k).toInt()
        val b = ((argb and 0xFF) * k).toInt()
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun pathOf(outline: ShapeOutline) = Path().apply {
        var started = false
        for (part in outline.parts) for (q in part) {
            if (started) lineTo(q.x, q.y) else moveTo(q.x, q.y)
            started = true
        }
        if (outline.closed) close()
    }

    /** Shapes whose outline never crosses itself. */
    private val ONE_LINE = setOf(ShapeKind.RECTANGLE, ShapeKind.ELLIPSE, ShapeKind.LINE)

    private fun drawShape(canvas: Canvas, box: RectF, e: ShapeElement) {
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = e.strokeArgb
            strokeWidth = e.strokeWidth
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            val w = e.strokeWidth
            pathEffect = when (e.lineStyle) {
                "DASHED" -> DashPathEffect(floatArrayOf(w * 3, w * 2.5f), 0f)
                "LONG_DASH" -> DashPathEffect(floatArrayOf(w * 7, w * 3.5f), 0f)
                "DOTTED" -> DashPathEffect(floatArrayOf(0.01f, w * 2.4f), 0f)
                else -> null
            }
        }
        val fill = e.fillArgb?.let { c -> Paint(Paint.ANTI_ALIAS_FLAG).apply { color = c } }
        // Several see-through lines would be darker where they cross: they're drawn solid and faded together.
        val clear = stroke.alpha
        // Two points of a polygon are only a line yet: without its border there would be nothing to see.
        if (clear == 0 && e.shape == ShapeKind.POLYGON && e.points.size <= 4) return drawShape(canvas, box, e.copy(strokeArgb = e.strokeArgb or (0xFF shl 24)))
        if (clear < 255 && e.shape !in ONE_LINE) {
            if (fill != null) for (o in ShapeOutlines.of(e)) if (o.closed) canvas.drawPath(pathOf(o), fill)
            if (clear == 0) return
            val room = e.strokeWidth * 5 + 8f
            val layer = canvas.saveLayerAlpha(box.left - room, box.top - room, box.right + room, box.bottom + room, clear)
            drawShape(canvas, box, e.copy(strokeArgb = e.strokeArgb or (0xFF shl 24), fillArgb = null))
            canvas.restoreToCount(layer)
            return
        }
        when (e.shape) {
            ShapeKind.RECTANGLE -> {
                val r = e.cornerRadius.coerceIn(0f, minOf(e.width, e.height) / 2)
                fill?.let { canvas.drawRoundRect(box, r, r, it) }
                if (r > 0f) canvas.drawRoundRect(box, r, r, stroke) else canvas.drawRect(box, stroke)
            }
            ShapeKind.ELLIPSE -> {
                fill?.let { canvas.drawOval(box, it) }
                canvas.drawOval(box, stroke)
            }
            ShapeKind.LINE -> canvas.drawLine(box.left, 0f, box.right, 0f, stroke)
            ShapeKind.ARROW -> {
                canvas.drawLine(box.left, 0f, box.right, 0f, stroke)
                val head = (e.strokeWidth * 4).coerceAtLeast(6f)
                val path = Path().apply {
                    moveTo(box.right - head, -head * 0.6f)
                    lineTo(box.right, 0f)
                    lineTo(box.right - head, head * 0.6f)
                }
                canvas.drawPath(path, stroke.apply { pathEffect = null })
            }
            else -> {
                val outlines = ShapeOutlines.of(e)
                if (fill != null) for (o in outlines) if (o.closed) canvas.drawPath(pathOf(o), fill)
                val style = stroke.pathEffect
                val back = DashPathEffect(floatArrayOf(e.strokeWidth * 1.5f, e.strokeWidth * 2.5f), 0f)
                outlines.forEachIndexed { i, o ->
                    val head = e.shape == ShapeKind.DOUBLE_ARROW && i > 0
                    canvas.drawPath(pathOf(o), stroke.apply { pathEffect = if (o.hidden) back else style.takeIf { !head } })
                }
            }
        }
    }
}

/** Geometry shared by selection, hit-testing and tile bookkeeping. */
object ElementGeometry {

    /** The 4 corners (x0,y0 … x3,y3) in document coordinates, given the region origin. */
    fun corners(e: Element, originX: Float, originY: Float): FloatArray {
        val rad = Math.toRadians(e.rotation.toDouble())
        val c = cos(rad).toFloat()
        val s = sin(rad).toFloat()
        val hw = e.width / 2
        val hh = e.height / 2
        val out = FloatArray(8)
        val xs = floatArrayOf(-hw, hw, hw, -hw)
        val ys = floatArrayOf(-hh, -hh, hh, hh)
        for (i in 0..3) {
            out[i * 2] = e.cx + originX + xs[i] * c - ys[i] * s
            out[i * 2 + 1] = e.cy + originY + xs[i] * s + ys[i] * c
        }
        return out
    }

    /** Axis-aligned bounds of the (possibly rotated) element, document coordinates. */
    fun bounds(e: Element, originX: Float, originY: Float, out: RectF): RectF {
        val p = corners(e, originX, originY)
        out.set(p[0], p[1], p[0], p[1])
        for (i in 1..3) out.union(p[i * 2], p[i * 2 + 1])
        return out
    }

    /**
     * Applies a move/scale/rotate [transform] (document → document) and re-expresses the
     * result relative to a new region origin. A transform that mirrors (left to right or top to
     * bottom, no scaling) follows the rules in [Flip].
     */
    fun transformed(e: Element, fromX: Float, fromY: Float, transform: Matrix, toX: Float, toY: Float): Element {
        val v = FloatArray(9).also(transform::getValues)
        val scale = sqrt(v[Matrix.MSCALE_X] * v[Matrix.MSCALE_X] + v[Matrix.MSKEW_Y] * v[Matrix.MSKEW_Y])
        val angle = Math.toDegrees(atan2(v[Matrix.MSKEW_Y], v[Matrix.MSCALE_X]).toDouble()).toFloat()
        val center = floatArrayOf(e.cx + fromX, e.cy + fromY)
        transform.mapPoints(center)
        Stretch.of(transform)?.let { (sx, sy) -> return Stretch.element(e, sx, sy, center[0] - toX, center[1] - toY) }
        if (SelectionMath.mirrors(transform)) return Flip.element(e, v[Matrix.MSCALE_X] < 0f, center[0] - toX, center[1] - toY)
        return e.placed(center[0] - toX, center[1] - toY, e.width * scale, e.height * scale, e.rotation + angle)
    }
}

/** Fonts offered for text boxes (Android's built-in families, so nothing is downloaded). */
enum class TextFont(val label: String, val family: String) {
    SANS("Sans", "sans-serif"),
    SERIF("Serif", "serif"),
    MONO("Mono", "monospace"),
    CONDENSED("Condensed", "sans-serif-condensed"),
    HANDWRITING("Handwriting", "casual"),
    SCRIPT("Script", "cursive");

    companion object {
        fun of(name: String) = entries.firstOrNull { it.name == name } ?: SANS
    }
}

/**
 * Lays out and sizes text boxes. The on-page editor, drawing, PDF export and sizing all use this,
 * so a box looks the same everywhere. All values in points.
 */
object TextMeasure {
    /** Inner margin between a box's edge (and background) and its text. */
    const val PAD = 4f
    /** Width of a text box made with a tap (a drag sets the width). */
    const val DEFAULT_WIDTH = 240f
    const val MIN_WIDTH = 24f

    fun typeface(e: TextElement): Typeface = typeface(e.font, e.bold, e.italic)

    fun typeface(font: String, bold: Boolean, italic: Boolean): Typeface = Typeface.create(
        OwnFonts.typeface(font) ?: Typeface.create(TextFont.of(font).family, Typeface.NORMAL),
        (if (bold) Typeface.BOLD else 0) or (if (italic) Typeface.ITALIC else 0),
    )

    fun paint(e: TextElement) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = e.colorArgb
        textSize = e.fontSize
        typeface = typeface(e)
        isUnderlineText = e.underline
        isStrikeThruText = e.strike
        letterSpacing = e.letterSpacing
    }

    /** No spacing and no font of its own: laid out the way it always was, so older notes keep their lines. */
    fun plain(e: TextElement) = OwnFonts.idOf(e.font) == null && e.lineSpacing == 1f && e.wordSpacing == 0f && e.letterSpacing == 0f && e.lineHeight == 0f

    /** Points from one line to the next, or null for the font's own (with room for taller letters of other scripts). */
    fun lineHeight(e: TextElement): Float? = when {
        e.lineHeight > 0f -> e.lineHeight
        e.lineSpacing != 1f -> naturalLine(e) * e.lineSpacing
        else -> null
    }

    /** The font's own line height at the text's size. */
    fun naturalLine(e: TextElement): Float = paint(e).fontMetrics.let { it.descent - it.ascent }

    /** How far the letters stand above the lower edge of a line [height] high. */
    fun descentIn(e: TextElement, height: Float): Float = paint(e).fontMetrics.let { height * it.descent / (it.descent - it.ascent) }

    /** Units per point for boxes with their own spacing (see [TextBoxLayout]). */
    private const val FINE = 16f

    /** The right end of the words, measured from the box's left edge (a box is often wider than its text). */
    fun textRight(e: TextElement): Float =
        boxLayout(e, e.width).let { l -> (0 until l.lineCount).maxOf { l.getLineRight(it) } + 2 * PAD }.coerceAtMost(e.width)

    /**
     * The text of a box [boxWidth] wide, laid out inside its margins. Empty text measures as one
     * line. [hidden] character ranges are laid out but drawn invisible (words being erased).
     */
    fun boxLayout(e: TextElement, boxWidth: Float, hidden: Collection<IntRange> = emptyList()): TextBoxLayout {
        val unit = if (plain(e)) 1f else FINE
        return TextBoxLayout(layout(e, boxWidth, hidden, unit), unit)
    }

    /** [boxLayout] for text without its own spacing (tables, sticky notes), in points; larger by [unit] for the rest. */
    fun layout(e: TextElement, boxWidth: Float, hidden: Collection<IntRange> = emptyList(), unit: Float = 1f): StaticLayout {
        val done = io.github.parthkinkar.openink.tasks.Checklist.doneRanges(e.text)
        val text: CharSequence = if (hidden.isEmpty() && done.isEmpty() && unit == 1f) e.text.ifEmpty { " " } else android.text.SpannableString(e.text.ifEmpty { " " }).apply {
            lineHeight(e)?.let { h ->
                setSpan(ExactLineSpan((h * unit).roundToInt(), (descentIn(e, h) * unit).roundToInt()), 0, length, android.text.Spanned.SPAN_INCLUSIVE_INCLUSIVE)
            }
            if (e.wordSpacing != 0f) for (i in indices) if (this[i] == ' ') setSpan(WordSpaceSpan(e.wordSpacing), i, i + 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            // Ticked checklist lines: faded and struck through.
            val faded = (e.colorArgb and 0xFFFFFF) or (((e.colorArgb ushr 24) * 0.45f).toInt() shl 24)
            for (r in done) {
                setSpan(android.text.style.ForegroundColorSpan(faded), r.first, r.last + 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(android.text.style.StrikethroughSpan(), r.first, r.last + 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            for (r in hidden) if (r.last < length) setSpan(android.text.style.ForegroundColorSpan(android.graphics.Color.TRANSPARENT), r.first, r.last + 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        val inner = ((boxWidth - 2 * PAD) * unit).toInt().coerceAtLeast(1)
        return StaticLayout.Builder.obtain(text, 0, text.length, paint(e).apply { textSize *= unit }, inner)
            .setAlignment(
                when (e.align) {
                    "CENTER" -> Layout.Alignment.ALIGN_CENTER
                    "RIGHT" -> Layout.Alignment.ALIGN_OPPOSITE
                    else -> Layout.Alignment.ALIGN_NORMAL
                },
            )
            .setJustificationMode(if (e.align == "JUSTIFY") Layout.JUSTIFICATION_MODE_INTER_WORD else Layout.JUSTIFICATION_MODE_NONE)
            .setIncludePad(false)
            .build()
    }

    /** Height a box [width] wide needs for its text. */
    fun height(e: TextElement, width: Float = e.width): Float = boxLayout(e, width).height + 2 * PAD
}

/**
 * Sizes and lays out sticky notes. Margin, fold and text all scale with the note's width, so a
 * resized note looks the same, just bigger. All values in points.
 */
object StickyMeasure {
    /** Side of a note placed with a tap (a drag sets its size). */
    const val DEFAULT_SIZE = 180f
    const val MIN_SIZE = 48f
    const val DEFAULT_FONT_SIZE = 16

    fun pad(e: StickyElement) = e.width * 0.075f
    fun fold(e: StickyElement) = minOf(e.width, e.height) * 0.11f

    /** The note's text as a text box (its style, no background), for layout. */
    private fun asText(e: StickyElement) = TextElement(
        e.id, 0f, 0f, e.width, 0f, 0f, e.text, e.fontSize, e.textArgb,
        bold = e.bold, italic = e.italic, underline = e.underline, strike = e.strike, align = e.align,
    )

    fun layout(e: StickyElement): StaticLayout =
        TextMeasure.layout(asText(e), e.width - 2 * pad(e) + 2 * TextMeasure.PAD)

    /** Letters of a linked note's reference, as a part of the note's width. */
    const val REFERENCE_FONT = 0.056f

    /** Room the reference to a passage takes above the text; 0 without one. */
    fun reference(e: StickyElement): Float = if (e.link == null) 0f else e.width * REFERENCE_FONT * 1.9f

    /** Height the note needs: its own size, or taller when the text needs it. */
    /** A text edit cannot cut away handwriting that was added on a taller note. */
    fun inkHeight(e: StickyElement): Float = e.ink.maxOfOrNull { stroke ->
        stroke.shape.computeBoundingBox()?.let { box ->
            StickyInkGeometry.requiredHeightForInkBounds(e, box.xMax, box.yMax)
        } ?: 0f
    } ?: 0f

    fun height(e: StickyElement): Float = maxOf(e.baseHeight, layout(e).height + reference(e) + 2 * pad(e), inkHeight(e))

    /** The note as tall as it needs to be, its top edge staying where it is. */
    fun fitted(e: StickyElement): StickyElement {
        if (e.folded) return fitted(e.opened()).fold()
        val h = height(e)
        val shift = (h - e.height) / 2
        val a = Math.toRadians(e.rotation.toDouble())
        return e.copy(height = h, cx = e.cx - shift * kotlin.math.sin(a).toFloat(), cy = e.cy + shift * kotlin.math.cos(a).toFloat())
    }
}
