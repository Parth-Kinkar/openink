package io.github.parthkinkar.openink.canvas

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
import android.text.StaticLayout
import android.text.TextPaint
import android.util.LruCache
import io.github.parthkinkar.openink.model.Element
import io.github.parthkinkar.openink.model.ImageElement
import io.github.parthkinkar.openink.model.PdfPageElement
import io.github.parthkinkar.openink.model.ShapeElement
import io.github.parthkinkar.openink.model.ShapeKind
import io.github.parthkinkar.openink.model.TextElement
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.atan2
import kotlin.math.cos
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
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, _, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE // drawable into PDFs and bitmaps too
        }
    }

    private companion object {
        const val MAX_BYTES = 96 * 1024 * 1024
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

    fun draw(canvas: Canvas, e: Element, assets: AssetSource?) {
        val save = canvas.save()
        canvas.translate(e.cx, e.cy)
        canvas.rotate(e.rotation)
        val box = RectF(-e.width / 2, -e.height / 2, e.width / 2, e.height / 2)
        when (e) {
            is ImageElement -> drawBitmapOrPlaceholder(canvas, box, assets?.bitmap(e.asset, 0))
            is PdfPageElement -> drawBitmapOrPlaceholder(canvas, box, assets?.bitmap(e.asset, e.pageIndex))
            is TextElement -> drawText(canvas, box, e)
            is ShapeElement -> drawShape(canvas, box, e)
        }
        canvas.restoreToCount(save)
    }

    private fun drawBitmapOrPlaceholder(canvas: Canvas, box: RectF, bitmap: Bitmap?) {
        if (bitmap != null && !bitmap.isRecycled) {
            canvas.drawBitmap(bitmap, null, box, bitmapPaint)
        } else {
            canvas.drawRect(box, placeholderFill)
            canvas.drawRect(box, placeholderLine)
        }
    }

    private fun drawText(canvas: Canvas, box: RectF, e: TextElement) {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = e.colorArgb
            textSize = e.fontSize
        }
        val layout = StaticLayout.Builder.obtain(e.text, 0, e.text.length, paint, box.width().toInt().coerceAtLeast(1))
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .build()
        canvas.save()
        canvas.clipRect(box)
        canvas.translate(box.left, box.top)
        layout.draw(canvas)
        canvas.restore()
    }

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
        when (e.shape) {
            ShapeKind.RECTANGLE -> {
                fill?.let { canvas.drawRect(box, it) }
                canvas.drawRect(box, stroke)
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
     * Applies a move/uniform-scale/rotate [transform] (document → document) and re-expresses the
     * result relative to a new region origin.
     */
    fun transformed(e: Element, fromX: Float, fromY: Float, transform: Matrix, toX: Float, toY: Float): Element {
        val v = FloatArray(9).also(transform::getValues)
        val scale = sqrt(v[Matrix.MSCALE_X] * v[Matrix.MSCALE_X] + v[Matrix.MSKEW_Y] * v[Matrix.MSKEW_Y])
        val angle = Math.toDegrees(atan2(v[Matrix.MSKEW_Y], v[Matrix.MSCALE_X]).toDouble()).toFloat()
        val center = floatArrayOf(e.cx + fromX, e.cy + fromY)
        transform.mapPoints(center)
        return e.placed(center[0] - toX, center[1] - toY, e.width * scale, e.height * scale, e.rotation + angle)
    }
}
