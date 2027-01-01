package io.github.parthkinkar.openink.canvas

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.util.LruCache
import io.github.parthkinkar.openink.model.PdfBackground
import java.io.Closeable
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.ceil
import kotlin.math.sqrt

/**
 * Renders pages of imported PDFs with Android's built-in [PdfRenderer], for any thread that waits
 * for the result (PDF export, thumbnails, screenshots). Not thread-safe: use one per thread, and
 * [close] it afterwards. Keeps each PDF file open between pages.
 */
class PdfPageSource(private val dir: File) : Closeable {

    private val open = HashMap<String, Pair<ParcelFileDescriptor, PdfRenderer>>()

    private fun renderer(asset: String): PdfRenderer? = open[asset]?.second ?: runCatching {
        val fd = ParcelFileDescriptor.open(File(dir, asset), ParcelFileDescriptor.MODE_READ_ONLY)
        val pdf = PdfRenderer(fd)
        open[asset] = fd to pdf
        pdf
    }.getOrNull()

    /**
     * The part [area] (PDF points; null = whole page) of a page at [pxPerPt] pixels per point.
     * A whole page is rendered at a lower resolution if it would exceed [maxPixels] (posters and
     * design-tool exports can be many times A4). Transparent where the PDF paints nothing, so the
     * paper colour shows through.
     */
    fun render(bg: PdfBackground, pxPerPt: Float, area: RectF? = null, maxPixels: Int = MAX_BLOCKING_PIXELS): Bitmap? = runCatching {
        val pdf = renderer(bg.asset) ?: return null
        if (bg.pageIndex !in 0 until pdf.pageCount) return null
        pdf.openPage(bg.pageIndex).use { page ->
            val r = area ?: RectF(0f, 0f, page.width.toFloat(), page.height.toFloat())
            val scale = if (area == null) wholeScale(r.width(), r.height(), pxPerPt, maxPixels) else pxPerPt
            val w = ceil(r.width() * scale).toInt().coerceAtLeast(1)
            val h = ceil(r.height() * scale).toInt().coerceAtLeast(1)
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val m = Matrix().apply { setTranslate(-r.left, -r.top); postScale(scale, scale) }
            page.render(bitmap, null, m, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            if (area == null) {
                PdfTones.note(dir, bg, bitmap)
                PdfEdges.note(dir, bg, bitmap)
            }
            bitmap
        }
    }.getOrNull()

    private val links = PdfLinks.Reader(dir)

    /** Reads the clickable links of a page, for [PdfLinks.of]. */
    fun readLinks(bg: PdfBackground) {
        renderer(bg.asset)?.let { links.read(bg, it) }
    }

    override fun close() {
        links.close()
        open.values.forEach { (fd, pdf) -> runCatching { pdf.close(); fd.close() } }
        open.clear()
    }

    companion object {
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

        /** Largest whole-page bitmap for export, thumbnails and screenshots (64 MB). */
        const val MAX_BLOCKING_PIXELS = 16_000_000

        /** [wanted] pixels per point, lowered until a [width]×[height] pt page fits [maxPixels]. */
        fun wholeScale(width: Float, height: Float, wanted: Float, maxPixels: Int): Float =
            minOf(wanted, sqrt(maxPixels / (width * height)), 2f * sqrt(maxPixels.toFloat()) / maxOf(width, height))

        /** Draws [bg] over a page of [width]×[height] points (the canvas is in page points). */
        fun drawBlocking(canvas: Canvas, source: PdfPageSource, bg: PdfBackground, width: Float, height: Float, pxPerPt: Float) {
            val bitmap = source.render(bg, pxPerPt) ?: return
            canvas.drawBitmap(bitmap, null, RectF(0f, 0f, width, height), paint)
            bitmap.recycle()
        }
    }
}

/**
 * PDF page backgrounds on screen. Never blocks the UI: everything renders on one background thread
 * (a [PdfRenderer] renders one page at a time) and [onReady] asks for a redraw.
 *
 * Two layers per page:
 * - a whole-page bitmap at [BASE_PX_PER_PT] (kept for recently seen pages), shown at once while
 *   scrolling, a little soft when zoomed in;
 * - a sharp "detail" bitmap of just the visible part, at screen resolution, rendered once the view
 *   stops moving ([requestDetail]).
 */
class PdfPageRenderer(dir: File, var onReady: () -> Unit) {

    private val source = PdfPageSource(dir) // only used on [worker]
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "openink-pdf") }
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var closed = false

    private val base = object : LruCache<PdfBackground, Bitmap>(BASE_BYTES) {
        override fun sizeOf(key: PdfBackground, value: Bitmap) = value.allocationByteCount
    }
    /** Pages waiting for a base bitmap, newest last; the worker takes the newest first. */
    private val wanted = ArrayDeque<PdfBackground>()

    /** Sharp bitmap of part of one page. [area] is in PDF points. */
    class Detail(val bg: PdfBackground, val area: RectF, val pxPerPt: Float, val bitmap: Bitmap)
    /** Main thread only. */
    private var details: List<Detail> = emptyList()
    private var detailGeneration = 0
    private var lastDetailKey = ""

    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    /** Pages that couldn't be rendered: not asked for again, or every redraw would retry. */
    private val failed: MutableSet<PdfBackground> = ConcurrentHashMap.newKeySet()

    /** Draws [bg] on a page of [width]×[height] points; the canvas must be in page points. */
    fun draw(canvas: Canvas, bg: PdfBackground, width: Float, height: Float) {
        val whole = base.get(bg)
        if (whole != null) canvas.drawBitmap(whole, null, RectF(0f, 0f, width, height), paint) else if (bg !in failed) requestBase(bg)
        for (d in details) if (d.bg == bg) canvas.drawBitmap(d.bitmap, null, d.area, paint)
    }

    private fun requestBase(bg: PdfBackground) {
        if (closed) return
        synchronized(wanted) {
            val known = wanted.remove(bg)
            wanted.addLast(bg)
            while (wanted.size > MAX_WANTED) wanted.removeFirst() // scrolled past long ago
            if (known) return // a task for it is already queued; it just moved to the front
        }
        worker.execute {
            val next = synchronized(wanted) { wanted.removeLastOrNull() } ?: return@execute
            if (base.get(next) != null || closed) return@execute
            val bitmap = source.render(next, BASE_PX_PER_PT, maxPixels = MAX_BASE_PIXELS)
            if (bitmap == null) {
                failed += next
                return@execute
            }
            base.put(next, onGpu(bitmap))
            main.post { if (!closed) onReady() }
            source.readLinks(next)
        }
    }

    /** The picture in graphics memory, so drawing a frame never uploads it again (as it is if that fails). */
    private fun onGpu(bitmap: Bitmap): Bitmap {
        val hardware = runCatching { bitmap.copy(Bitmap.Config.HARDWARE, false) }.getOrNull() ?: return bitmap
        bitmap.recycle()
        return hardware
    }

    /** What a sharp detail should cover: [area] (PDF points) of [bg] at [pxPerPt]. */
    class DetailRequest(
        val bg: PdfBackground, val area: RectF, val pxPerPt: Float,
        val pageWidth: Float, val pageHeight: Float,
    )

    /**
     * Makes the visible parts sharp. Call when the view has stopped moving; an empty list (or a
     * zoom where the base bitmaps are sharp enough) drops the details.
     */
    fun requestDetail(requests: List<DetailRequest>) {
        if (closed) return
        // Large pages have a coarser whole-page bitmap, so they need the detail at lower zooms.
        val needed = requests.filter {
            it.pxPerPt > PdfPageSource.wholeScale(it.pageWidth, it.pageHeight, BASE_PX_PER_PT, MAX_BASE_PIXELS) * 1.05f
        }
        // Already covered at this zoom? Then nothing to do.
        if (needed.size == details.size && needed.all { r ->
                details.any { d -> d.bg == r.bg && kotlin.math.abs(d.pxPerPt - r.pxPerPt) < 0.01f && d.area.contains(r.area) }
            }) return
        if (needed.isEmpty()) {
            // Zoomed out: the whole-page bitmaps are sharp enough.
            ++detailGeneration
            lastDetailKey = ""
            if (details.isNotEmpty()) {
                details = emptyList()
                onReady()
            }
            return
        }
        // Same request as last time (e.g. a page that fails to render): don't retry on every redraw.
        val key = needed.joinToString { "${it.bg}|${it.area}|${it.pxPerPt}" }
        if (key == lastDetailKey) return
        lastDetailKey = key
        val generation = ++detailGeneration
        worker.execute {
            if (closed) return@execute
            val rendered = needed.mapNotNull { r ->
                source.render(r.bg, r.pxPerPt, r.area)?.let { Detail(r.bg, RectF(r.area), r.pxPerPt, onGpu(it)) }
            }
            main.post {
                if (closed || generation != detailGeneration) return@post
                details = rendered
                onReady()
            }
        }
    }

    /** Frees the bitmaps and closes the PDF files. The renderer can't be used afterwards. */
    fun close() {
        if (closed) return
        closed = true
        details = emptyList()
        worker.execute {
            source.close()
            base.evictAll()
        }
        worker.shutdown()
    }

    companion object {
        /** Whole-page resolution: ~144 dpi (an A4 page is about 8 MB). */
        const val BASE_PX_PER_PT = 2f
        private const val BASE_BYTES = 80 * 1024 * 1024
        /** Largest whole-page bitmap on screen (24 MB): well within the cache and Android's draw limit. */
        private const val MAX_BASE_PIXELS = 6_000_000
        private const val MAX_WANTED = 8
    }
}
