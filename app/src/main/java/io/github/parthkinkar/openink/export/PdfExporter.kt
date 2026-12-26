package io.github.parthkinkar.openink.export

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import androidx.ink.strokes.Stroke
import io.github.parthkinkar.openink.canvas.AssetCache
import io.github.parthkinkar.openink.canvas.AssetSource
import io.github.parthkinkar.openink.canvas.Brushes
import io.github.parthkinkar.openink.canvas.ElementGeometry
import io.github.parthkinkar.openink.canvas.ElementPainter
import io.github.parthkinkar.openink.canvas.InkOrder
import io.github.parthkinkar.openink.canvas.NightMode
import io.github.parthkinkar.openink.canvas.PagePainter
import io.github.parthkinkar.openink.canvas.PdfPageSource
import io.github.parthkinkar.openink.canvas.PdfTones
import io.github.parthkinkar.openink.canvas.StickyFold
import io.github.parthkinkar.openink.canvas.SelectionMath
import io.github.parthkinkar.openink.model.Element
import io.github.parthkinkar.openink.model.NotebookKind
import io.github.parthkinkar.openink.model.Page
import io.github.parthkinkar.openink.model.PdfBackground
import io.github.parthkinkar.openink.model.PageStyle
import io.github.parthkinkar.openink.model.Paper
import io.github.parthkinkar.openink.storage.NotebookStore
import java.io.File
import java.io.OutputStream
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Turns a notebook into a PDF using Android's built-in PdfDocument.
 *
 * Page notebooks map 1:1: one A4 PDF page per notebook page (our page coordinates are already PDF
 * points). Ink is drawn as vector paths, so it stays sharp at any zoom; pictures are embedded.
 * An infinite canvas is either split into A4 pages or exported as one tall page.
 *
 * Reads everything from disk, so it works from the library too. Slow for big notebooks: call it
 * with [io.github.parthkinkar.openink.storage.afterSaves], never on the disk thread, where opening
 * a notebook would wait for it. Files are replaced whole, so reading during a save is safe.
 */
object PdfExporter {

    enum class CanvasLayout(val label: String) {
        SPLIT_PAGES("Split into A4 pages"),
        SINGLE_PAGE("One long page"),
    }

    data class Options(
        /** Paper colour and its lines/grid/dots. Off = ink and objects on plain white. */
        val includeBackground: Boolean = true,
        val canvasLayout: CanvasLayout = CanvasLayout.SPLIT_PAGES,
        /** Page notebooks: export only these pages (in notebook order); null = all pages. */
        val pageIds: Set<String>? = null,
        /** Resolution of imported PDF pages, pixels per point (default ~216 dpi). */
        val pdfPagePxPerPt: Float = PDF_PAGE_PX_PER_PT,
    )

    /** Imported PDF pages are embedded as pictures at this resolution (~216 dpi). */
    private const val PDF_PAGE_PX_PER_PT = 3f

    private const val MAX_PART_BYTES = 150f * 1024 * 1024
    private const val MAX_PART_PAGES = 50

    /** Margin around canvas content, points. */
    internal const val MARGIN = 24f
    /** Largest page side most PDF viewers accept (200 inches). */
    private const val MAX_PAGE_SIDE = 14400f

    fun export(store: NotebookStore, notebookId: String, options: Options, out: OutputStream) {
        val info = store.readInfo(notebookId)
        val renderer = Brushes.createOffscreenRenderer() // bitmap/PDF canvases can't draw GPU meshes
        val pictures = AssetCache(store.assetsDir(notebookId)).blocking
        when (info.kind) {
            NotebookKind.PAGES -> PdfPageSource(store.assetsDir(notebookId)).use { pdfPages ->
                exportPages(store, notebookId, info, options, renderer, pictures, pdfPages, out)
            }
            NotebookKind.CANVAS -> {
                val doc = PdfDocument()
                try {
                    exportCanvas(doc, store, notebookId, info.style, options, renderer, pictures)
                    doc.writeTo(out)
                } finally {
                    doc.close()
                }
            }
        }
    }

    /**
     * The imported PDF itself when notebook [id] is exactly that: all its pages in order, nothing
     * written or changed. Far smaller than an export, and its text and links still work.
     */
    fun untouchedOriginal(store: NotebookStore, id: String, info: NotebookStore.Info): File? {
        val asset = info.pages.firstOrNull()?.pdf?.asset ?: return null
        val same = info.pages.withIndex().all { (i, page) ->
            page.pdf == PdfBackground(asset, i) && page.style == PageStyle(customWidth = page.style.customWidth, customHeight = page.style.customHeight)
        }
        if (!same) return null
        val file = File(store.assetsDir(id), asset)
        val count = android.os.ParcelFileDescriptor.open(file, android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { fd -> android.graphics.pdf.PdfRenderer(fd).use { it.pageCount } }
        if (count != info.pages.size) return null
        return file.takeIf { info.pages.all { store.readPageElements(id, it.id).isEmpty() && store.readStrokes(id, it.id).isEmpty() } }
    }

    /**
     * Pages per part of a big export: PdfDocument holds every page's pictures uncompressed until
     * it's written (18 MB for one A4 PDF page), so a long PDF must not be made in one go.
     */
    private fun parts(pages: List<Page>, pxPerPt: Float): List<List<Page>> {
        val parts = mutableListOf<MutableList<Page>>(mutableListOf())
        var bytes = 0f
        for (page in pages) {
            val size = if (page.pdf == null) 0f else {
                val scale = PdfPageSource.wholeScale(page.style.width, page.style.height, pxPerPt, PdfPageSource.MAX_BLOCKING_PIXELS)
                page.style.width * page.style.height * scale * scale * 4
            }
            if (parts.last().isNotEmpty() && (bytes + size > MAX_PART_BYTES || parts.last().size >= MAX_PART_PAGES)) {
                parts += mutableListOf<Page>()
                bytes = 0f
            }
            parts.last() += page
            bytes += size
        }
        return parts
    }

    /**
     * Bytes one imported PDF page takes in an exported PDF at [pxPerPt] (the page alone, on white).
     * For the upload estimate in Settings → Google Drive.
     */
    fun pdfPageBytes(store: NotebookStore, notebookId: String, page: Page, pxPerPt: Float): Long {
        val bg = page.pdf ?: return 0
        val doc = PdfDocument()
        try {
            PdfPageSource(store.assetsDir(notebookId)).use { source ->
                val style = page.style
                val out = doc.startPage(PdfDocument.PageInfo.Builder(style.width.toInt(), style.height.toInt(), 1).create())
                out.canvas.drawColor(Color.WHITE)
                PdfPageSource.drawBlocking(out.canvas, source, bg, style.width, style.height, pxPerPt)
                doc.finishPage(out)
            }
            val counter = object : OutputStream() {
                var n = 0L
                override fun write(b: Int) { n++ }
                override fun write(b: ByteArray, off: Int, len: Int) { n += len }
            }
            doc.writeTo(counter)
            return counter.n
        } finally {
            doc.close()
        }
    }

    private fun exportPages(
        store: NotebookStore, id: String, info: NotebookStore.Info, options: Options,
        renderer: CanvasStrokeRenderer, pictures: AssetSource, pdfPages: PdfPageSource, out: OutputStream,
    ) {
        val chosen = options.pageIds?.let { ids -> info.pages.filter { it.id in ids } } ?: info.pages
        val parts = parts(chosen, options.pdfPagePxPerPt)
        fun write(pages: List<Page>, to: OutputStream) {
            val doc = PdfDocument()
            try {
                drawPages(doc, store, id, pages, options, renderer, pictures, pdfPages)
                doc.writeTo(to)
            } finally {
                doc.close()
            }
        }
        if (parts.size == 1) return write(parts.first(), out)
        // Parts left behind when Android stopped the app in the middle of an export.
        File(System.getProperty("java.io.tmpdir").orEmpty()).listFiles().orEmpty()
            .filter { it.name.startsWith("export-") && it.name.endsWith(".part") && System.currentTimeMillis() - it.lastModified() > 86_400_000L }
            .forEach { it.delete() }
        val files = mutableListOf<File>()
        try {
            for (pages in parts) {
                val file = File.createTempFile("export-", ".part").also { files += it }
                file.outputStream().use { write(pages, it) }
            }
            PdfJoiner.join(files, out)
        } finally {
            files.forEach { it.delete() }
        }
    }

    private fun drawPages(
        doc: PdfDocument, store: NotebookStore, id: String, pages: List<Page>,
        options: Options, renderer: CanvasStrokeRenderer, pictures: AssetSource, pdfPages: PdfPageSource,
    ) {
        pages.forEachIndexed { i, page ->
            // Each PDF page has the notebook page's own size (A3…A7).
            val style = page.style
            val outPage = doc.startPage(PdfDocument.PageInfo.Builder(style.width.toInt(), style.height.toInt(), i + 1).create())
            val canvas = outPage.canvas
            canvas.clipRect(0f, 0f, style.width, style.height)
            // An imported PDF page is part of the document, so it's always included (as a picture).
            val bg = page.pdf
            val pdfPage: ((Canvas) -> Unit)? = bg?.let {
                { c -> PdfPageSource.drawBlocking(c, pdfPages, it, style.width, style.height, options.pdfPagePxPerPt) }
            }
            if (options.includeBackground) {
                PagePainter.drawPaper(canvas, style, background = pdfPage)
            } else {
                canvas.drawColor(Color.WHITE)
                pdfPage?.invoke(canvas)
            }
            val dark = PdfTones.isDark(store.assetsDir(id), bg) ?: (options.includeBackground && NightMode.isDarkPaper(style.paperArgb))
            drawContent(canvas, Matrix(), store.readPageElements(id, page.id), store.readStrokes(id, page.id), renderer, pictures, dark)
            doc.finishPage(outPage)
        }
    }

    private fun exportCanvas(
        doc: PdfDocument, store: NotebookStore, id: String, style: PageStyle,
        options: Options, renderer: CanvasStrokeRenderer, pictures: AssetSource,
    ) {
        val tiles = store.readTiles(id).values
        val strokes = tiles.flatMap { it.strokes }
        val elements = tiles.flatMap { it.elements }

        // Area to export: all content plus a margin (a blank A4 sheet for an empty canvas).
        val area = contentBounds(strokes, elements)?.apply { inset(-MARGIN, -MARGIN) }
            ?: RectF(0f, 0f, Paper.WIDTH, Paper.HEIGHT)

        when (options.canvasLayout) {
            CanvasLayout.SINGLE_PAGE -> {
                val scale = min(1f, MAX_PAGE_SIDE / max(area.width(), area.height()))
                val w = ceil(area.width() * scale).toInt().coerceAtLeast(1)
                val h = ceil(area.height() * scale).toInt().coerceAtLeast(1)
                val page = doc.startPage(PdfDocument.PageInfo.Builder(w, h, 1).create())
                val m = Matrix().apply { setTranslate(-area.left, -area.top); postScale(scale, scale) }
                drawCanvasPart(page.canvas, m, area, scale, style, options.includeBackground, Color.WHITE, elements, strokes, renderer, pictures)
                doc.finishPage(page)
            }
            CanvasLayout.SPLIT_PAGES -> {
                // Shrink wide content to the A4 width (never enlarge), then cut it into A4-tall slices.
                val scale = min(1f, Paper.WIDTH / area.width())
                val sliceHeight = Paper.HEIGHT / scale
                val count = ceil(area.height() / sliceHeight).toInt().coerceAtLeast(1)
                for (i in 0 until count) {
                    val top = area.top + i * sliceHeight
                    val slice = RectF(area.left, top, area.left + Paper.WIDTH / scale, top + sliceHeight)
                    val page = doc.startPage(PdfDocument.PageInfo.Builder(Paper.WIDTH.toInt(), Paper.HEIGHT.toInt(), i + 1).create())
                    val m = Matrix().apply { setTranslate(-slice.left, -slice.top); postScale(scale, scale) }
                    drawCanvasPart(page.canvas, m, slice, scale, style, options.includeBackground, Color.WHITE, elements, strokes, renderer, pictures)
                    doc.finishPage(page)
                }
            }
        }
    }

    /**
     * Draws the part [visible] of the canvas; [m] maps canvas → output (PDF points or picture
     * pixels). Without the paper background the area is filled with [plainArgb].
     */
    internal fun drawCanvasPart(
        canvas: Canvas, m: Matrix, visible: RectF, scale: Float, style: PageStyle, includeBackground: Boolean, plainArgb: Int,
        elements: List<Element>, strokes: List<Stroke>, renderer: CanvasStrokeRenderer, pictures: AssetSource,
    ) {
        canvas.drawColor(if (includeBackground) style.paperArgb else plainArgb)
        if (includeBackground) {
            val save = canvas.save()
            canvas.concat(m)
            PagePainter.drawPattern(canvas, style, visible, scale)
            canvas.restoreToCount(save)
        }
        // Skip what's entirely outside this page.
        val r = RectF()
        val visibleElements = StickyFold.opened(elements).filter { RectF.intersects(ElementGeometry.bounds(it, 0f, 0f, r), visible) }
        val visibleStrokes = strokes.filter { SelectionMath.bounds(it, 0f, 0f, r) && RectF.intersects(r, visible) }
        drawContent(canvas, m, visibleElements, visibleStrokes, renderer, pictures, dark = includeBackground && NightMode.isDarkPaper(style.paperArgb))
    }

    /** Objects first, ink on top (same order as on screen). [m] maps region → output coordinates; [dark] = dark paper. */
    internal fun drawContent(
        canvas: Canvas, m: Matrix, elements: List<Element>, strokes: List<Stroke>,
        renderer: CanvasStrokeRenderer, pictures: AssetSource, dark: Boolean,
    ) {
        val save = canvas.save()
        canvas.concat(m)
        for (e in StickyFold.opened(elements)) ElementPainter.draw(canvas, e, pictures) // folded notes show their text
        canvas.restoreToCount(save)
        val dim = io.github.parthkinkar.openink.canvas.TaskMarks.dimmer(elements)
        InkOrder.draw(canvas, strokes, dark) { stroke ->
            val s = canvas.save()
            canvas.concat(m)
            renderer.draw(canvas, dim?.invoke(stroke) ?: stroke, m)
            canvas.restoreToCount(s)
        }
    }

    internal fun contentBounds(strokes: List<Stroke>, elements: List<Element>): RectF? {
        var union: RectF? = null
        val r = RectF()
        for (s in strokes) {
            if (!SelectionMath.bounds(s, 0f, 0f, r)) continue
            if (union == null) union = RectF(r) else union.union(r)
        }
        for (e in StickyFold.opened(elements)) {
            ElementGeometry.bounds(e, 0f, 0f, r)
            if (union == null) union = RectF(r) else union.union(r)
        }
        return union
    }
}
