package io.github.parthkinkar.openink.export

import io.github.parthkinkar.openink.model.TapeElement
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import androidx.ink.strokes.Stroke
import io.github.parthkinkar.openink.ai.CANVAS_REGION
import io.github.parthkinkar.openink.canvas.AssetCache
import io.github.parthkinkar.openink.canvas.AssetSource
import io.github.parthkinkar.openink.canvas.Brushes
import io.github.parthkinkar.openink.canvas.ElementGeometry
import io.github.parthkinkar.openink.canvas.ElementPainter
import io.github.parthkinkar.openink.canvas.InkOrder
import io.github.parthkinkar.openink.canvas.NightMode
import io.github.parthkinkar.openink.canvas.OutlineEntry
import io.github.parthkinkar.openink.canvas.PagePainter
import io.github.parthkinkar.openink.canvas.PassageLinks
import io.github.parthkinkar.openink.canvas.PdfOutline
import io.github.parthkinkar.openink.canvas.PdfPageSource
import io.github.parthkinkar.openink.canvas.PdfTones
import io.github.parthkinkar.openink.canvas.StickyFold
import io.github.parthkinkar.openink.canvas.SelectionMath
import io.github.parthkinkar.openink.canvas.LinkMarks
import io.github.parthkinkar.openink.model.Element
import io.github.parthkinkar.openink.model.LayerRegistry
import io.github.parthkinkar.openink.model.LinkBox
import io.github.parthkinkar.openink.model.LinkMarkElement
import io.github.parthkinkar.openink.model.LinkTarget
import io.github.parthkinkar.openink.model.NotebookKind
import io.github.parthkinkar.openink.model.Page
import io.github.parthkinkar.openink.model.PdfBackground
import io.github.parthkinkar.openink.model.PageStyle
import io.github.parthkinkar.openink.model.Paper
import io.github.parthkinkar.openink.model.StickyElement
import io.github.parthkinkar.openink.model.target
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
        /** Page notebooks: the side notes to add (null = the pages alone), and where they go. */
        val notesId: String? = null,
        val notesLayout: NotesLayout = NotesLayout.BESIDE,
        /** Optional captured registry for generated-copy callers that record the omission policy. */
        val expectedLayers: LayerRegistry? = null,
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
        val generation = ExportLayerGeneration(notebookId)
        val info = store.readInfo(notebookId)
        val renderer = Brushes.createOffscreenRenderer() // bitmap/PDF canvases can't draw GPU meshes
        val pictures = AssetCache(store.assetsDir(notebookId)).blocking
        when (info.kind) {
            NotebookKind.PAGES -> PdfPageSource(store.assetsDir(notebookId)).use { pdfPages ->
                exportPages(store, notebookId, info, options, renderer, pictures, pdfPages, out, generation)
            }
            NotebookKind.CANVAS -> {
                val links = ArrayList<PdfJoiner.Link>()
                val layers = CanvasExportLayers(store, notebookId, options.expectedLayers, generation)
                fun write(to: OutputStream) {
                    val doc = PdfDocument()
                    try {
                        exportCanvas(doc, notebookId, info.style, options, renderer, pictures, links, layers.content)
                        doc.writeTo(to)
                    } finally {
                        doc.close()
                    }
                }
                val part = File.createTempFile("export-", ".part")
                try {
                    part.outputStream().use(::write)
                    layers.validate()
                    finish(mutableListOf(part), out, emptyList(), links)
                } finally {
                    part.delete()
                }
            }
        }
    }

    /**
     * The imported PDF itself when notebook [id] would look exactly like it: all its pages in order,
     * no visible ink or objects and no changed background. Hidden editable content remains in the
     * notebook; the unchanged original makes a smaller visual copy and preserves its text and links.
     */
    fun untouchedOriginal(store: NotebookStore, id: String, info: NotebookStore.Info, expectedLayers: LayerRegistry? = null): File? {
        val asset = info.pages.firstOrNull()?.pdf?.asset ?: return null
        val same = info.pages.withIndex().all { (i, page) ->
            page.pdf == PdfBackground(asset, i) && page.style == PageStyle(customWidth = page.style.customWidth, customHeight = page.style.customHeight)
        }
        if (!same) return null
        val file = File(store.assetsDir(id), asset)
        val count = android.os.ParcelFileDescriptor.open(file, android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { fd -> android.graphics.pdf.PdfRenderer(fd).use { it.pageCount } }
        if (count != info.pages.size) return null
        val layers = PageExportLayers(store, id, info.pages.map(Page::id), expectedLayers)
        val untouched = info.pages.all { layers.isEmpty(it.id) }
        layers.validate()
        return file.takeIf { untouched }
    }

    /**
     * Pages per part of a big export: PdfDocument holds every page's pictures uncompressed until
     * it's written (18 MB for one A4 PDF page), so a long PDF must not be made in one go.
     */
    private fun parts(sheets: List<Sheet>, pxPerPt: Float): List<List<Sheet>> {
        val parts = mutableListOf<MutableList<Sheet>>(mutableListOf())
        var bytes = 0f
        for (sheet in sheets) {
            val page = sheet.page
            val size = if (page?.pdf == null) 0f else {
                val scale = PdfPageSource.wholeScale(page.style.width, page.style.height, pxPerPt, PdfPageSource.MAX_BLOCKING_PIXELS)
                page.style.width * page.style.height * scale * scale * 4
            }
            if (parts.last().isNotEmpty() && (bytes + size > MAX_PART_BYTES || parts.last().size >= MAX_PART_PAGES)) {
                parts += mutableListOf<Sheet>()
                bytes = 0f
            }
            parts.last() += sheet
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
        generation: ExportLayerGeneration,
    ) {
        val chosen = options.pageIds?.let { ids -> info.pages.filter { it.id in ids } } ?: info.pages
        val layers = PageExportLayers(store, id, info.pages.map(Page::id), options.expectedLayers, generation)
        val beside = options.notesLayout == NotesLayout.BESIDE
        val notes = options.notesId?.let { notesId ->
            val notesGeneration = ExportLayerGeneration(notesId)
            val allPages = store.readInfo(notesId).pages
            val notesLayers = PageExportLayers(store, notesId, allPages.map(Page::id), generation = notesGeneration)
            val written = allPages.filter { beside || !notesLayers.isEmpty(it.id) }
            Notes(notesId, written, AssetCache(store.assetsDir(notesId)).blocking, notesLayers)
        }
        val all = options.pageIds == null
        val sheets = when {
            notes == null -> chosen.map { Sheet(it) }
            beside -> NotesSheets.pair(chosen, notes.pages, all)
            else -> NotesSheets.follow(chosen, notes.pages, all, afterEach = options.notesLayout == NotesLayout.AFTER_EACH)
        }
        val marked = if (beside) emptySet() else NotesSheets.firstNotes(sheets).keys
        val parts = parts(sheets, options.pdfPagePxPerPt)
        val main = Passages.of(info.pages, layers)
        val side = notes?.let { Passages.of(it.pages, it.layers) }
        fun write(pages: List<Sheet>, to: OutputStream) {
            val doc = PdfDocument()
            try {
                drawPages(doc, store, id, pages, notes, options, renderer, pictures, pdfPages, layers, main, side, marked)
                layers.validate()
                notes?.layers?.validate()
                doc.writeTo(to)
            } finally {
                doc.close()
            }
        }
        // The outline of an imported PDF comes along, as far as its pages do.
        val chapters = PdfOutline.ofPages(store.assetsDir(id), sheets.map { it.page })
        val outline = if (beside) chapters else chapters + listOfNotNull(NotesSheets.outline(sheets))
        val links = links(sheets, main, side, notes?.pages.orEmpty(), beside) + badgeLinks(id, sheets, notes, beside, layers) + if (beside) emptyList() else NotesSheets.links(sheets)
        if (parts.size == 1 && outline.isEmpty() && links.isEmpty()) return write(parts.first(), out)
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
            layers.validate()
            notes?.layers?.validate()
            finish(files, out, outline, links)
        } finally {
            files.forEach { it.delete() }
        }
    }

    /** Writes the finished [files] as one PDF, with its outline and links. */
    private fun finish(files: List<File>, out: OutputStream, outline: List<OutlineEntry>, links: List<PdfJoiner.Link>) {
        if (files.size > 1) return PdfJoiner.join(files, out, outline, links)
        val one = files.single()
        if (outline.isEmpty() && links.isEmpty()) return one.inputStream().use { it.copyTo(out) }
        // Only for the outline and the links: without them, the PDF is still complete.
        val whole = File.createTempFile("export-", ".part")
        try {
            val joined = runCatching { whole.outputStream().buffered().use { PdfJoiner.join(files, it, outline, links) } }
                .onFailure { android.util.Log.w("OpeninkPdf", "Exported without its outline and links", it) }.isSuccess
            (if (joined) whole else one).inputStream().use { it.copyTo(out) }
        } finally {
            whole.delete()
        }
    }

    /** What an export needs of a notebook's linked notes: the pages' numbers, and the notes by the page their passage is on. */
    internal class Passages(private val numbers: Map<String, Int>, private val notes: Map<String, List<Pair<String, StickyElement>>>) {
        /** Every linked note, with the page it's on. */
        val all get() = notes.values.flatten()

        fun numbered(e: Element) = PassageLinks.numbered(e) { numbers[it] }

        fun draw(canvas: Canvas, m: Matrix, region: String, dark: Boolean) {
            for ((_, note) in notes[region].orEmpty()) PassageLinks.drawPassage(canvas, m, note.link ?: continue, note.fillArgb, dark)
        }

        companion object {
            fun of(pages: List<Page>, layers: PageExportLayers) = Passages(
                pages.withIndex().associate { (i, p) -> p.id to i + 1 },
                PassageLinks.byRegion(pages.asSequence().map { it.id to layers.elements(it.id) }),
            )

            fun ofCanvas(elements: List<Element>) = Passages(emptyMap(), PassageLinks.byRegion(sequenceOf(CANVAS_REGION to elements)))
        }
    }

    /** The references in linked notes, as places in the PDF that lead to the passages (as far as their pages are in it). */
    private fun links(sheets: List<Sheet>, main: Passages, side: Passages?, notesPages: List<Page>, beside: Boolean): List<PdfJoiner.Link> {
        val out = ArrayList<PdfJoiner.Link>()
        fun add(linked: Passages, page: (Sheet) -> Page?, left: (Sheet) -> Float, scale: (Sheet) -> Float) {
            for ((on, note) in linked.all) {
                val link = note.link ?: continue
                val to = sheets.indexOfFirst { page(it)?.id == link.region }.takeIf { it >= 0 } ?: continue
                val r = PassageLinks.referenceBox(note.opened())
                sheets.forEachIndexed { i, sheet ->
                    if (page(sheet)?.id != on) return@forEachIndexed
                    val l = left(sheet)
                    val s = scale(sheet)
                    out += PdfJoiner.Link(i, LinkBox(l + r.left * s, r.top * s, l + r.right * s, r.bottom * s), to, (link.bounds.top - 24f) * scale(sheets[to]))
                }
            }
        }
        add(main, { it.page }, { 0f }, { 1f })
        if (side != null && !beside) add(side, { it.note }, { 0f }, { 1f })
        if (side != null && beside) {
            fun mainStyle(s: Sheet) = s.page?.style ?: s.note!!.style
            add(side, { it.note }, { mainStyle(it).width }, { s -> mainStyle(s).height / (s.note?.style ?: notesPages.firstOrNull()?.style ?: mainStyle(s)).height })
        }
        return out
    }

    /**
     * The link badges on the sheets, as places in the PDF: web and email addresses, and pages that
     * are in the PDF too. Links to other notebooks have nowhere to lead in a file.
     */
    private fun badgeLinks(id: String, sheets: List<Sheet>, notes: Notes?, beside: Boolean, layers: PageExportLayers): List<PdfJoiner.Link> {
        val out = ArrayList<PdfJoiner.Link>()
        fun add(notebookId: String, page: Page, sheet: Int, left: Float, scale: Float, projected: PageExportLayers) {
            for (e in projected.elements(page.id)) {
                if (e !is LinkMarkElement) continue
                val box = PdfLinkPlaces.box(e, left, scale, page.style.width, page.style.height) ?: continue
                when (val to = e.target(notebookId)) {
                    is LinkTarget.ExternalUrl -> LinkTarget.normalizeUrl(to.url)?.let { out += PdfJoiner.Link(sheet, box, -1, 0f, it) }
                    is LinkTarget.InternalPage, is LinkTarget.Notebook -> {
                        val at = sheets.indexOfFirst { (e.targetNotebookId == id && it.page?.id == e.targetPageId && it.page != null) || (notes != null && e.targetNotebookId == notes.id && it.note?.id == e.targetPageId && it.note != null) }
                        if (at >= 0) {
                            val destination = sheets[at]
                            val isNote = notes != null && e.targetNotebookId == notes.id
                            val targetPage = (if (isNote) destination.note else destination.page) ?: continue
                            val targetScale = if (beside && isNote)
                                (destination.page?.style?.height ?: targetPage.style.height) / targetPage.style.height else 1f
                            out += PdfJoiner.Link(sheet, box, at, PdfLinkPlaces.destinationY(e, targetPage, targetScale))
                        }
                    }
                }
            }
        }
        sheets.forEachIndexed { i, sheet ->
            sheet.page?.let { add(id, it, i, 0f, 1f, layers) }
            val note = sheet.note
            if (notes != null && note != null) {
                if (beside) { val main = sheet.page?.style ?: note.style; add(notes.id, note, i, main.width, main.height / note.style.height, notes.layers) } else add(notes.id, note, i, 0f, 1f, notes.layers)
            }
        }
        return out
    }

    /** The side notes of an export. */
    private class Notes(val id: String, val pages: List<Page>, val pictures: AssetSource, val layers: PageExportLayers)

    private fun drawPages(
        doc: PdfDocument, store: NotebookStore, id: String, sheets: List<Sheet>, notes: Notes?,
        options: Options, renderer: CanvasStrokeRenderer, pictures: AssetSource, pdfPages: PdfPageSource,
        layers: PageExportLayers, linked: Passages, linkedNotes: Passages?, marked: Set<String>,
    ) {
        val beside = notes != null && options.notesLayout == NotesLayout.BESIDE
        sheets.forEachIndexed { i, (page, note) ->
            // Each PDF page has the notebook page's own size (A3…A7); notes get the same height.
            val main = page?.style ?: note!!.style
            val like = note?.style ?: notes?.pages?.firstOrNull()?.style ?: main
            val scale = main.height / like.height
            val width = main.width + if (beside) like.width * scale else 0f
            val outPage = doc.startPage(PdfDocument.PageInfo.Builder(ceil(width).toInt(), ceil(main.height).toInt(), i + 1).create())
            val canvas = outPage.canvas
            if (beside) canvas.drawColor(Color.WHITE)
            if (page != null) drawPage(canvas, 0f, 1f, store, id, page, options, renderer, pictures, pdfPages, layers, linked)
            if (page != null && page.id in marked) PagePainter.drawNotesMark(canvas, NotesSheets.mark(main.width))
            if (notes != null && !beside && note != null) drawPage(canvas, 0f, 1f, store, notes.id, note, options, renderer, notes.pictures, null, notes.layers, linkedNotes, backTo = note.source?.pageId in marked)
            if (notes != null && beside) {
                if (note != null) drawPage(canvas, main.width, scale, store, notes.id, note, options, renderer, notes.pictures, null, notes.layers, linkedNotes)
                canvas.drawLine(main.width, 0f, main.width, main.height, Paint().apply { color = 0xFFC9CCD6.toInt(); strokeWidth = 0.75f })
            }
            doc.finishPage(outPage)
        }
    }

    /** Draws a page [left] points from the sheet's left edge, [scale] times its size. */
    internal fun drawPage(
        canvas: Canvas, left: Float, scale: Float, store: NotebookStore, id: String, page: Page,
        options: Options, renderer: CanvasStrokeRenderer, pictures: AssetSource, pdfPages: PdfPageSource?, layers: PageExportLayers, linked: Passages?,
        backTo: Boolean = false,
    ) {
        val style = page.style
        val m = Matrix().apply { setScale(scale, scale); postTranslate(left, 0f) }
        val sheet = canvas.save()
        canvas.clipRect(left, 0f, left + style.width * scale, style.height * scale)
        // An imported PDF page is part of the document, so it's always included (as a picture);
        // a template of the user's own is paper, like the built-in ones.
        val bg = page.pdf?.takeIf { pdfPages != null && (options.includeBackground || it.templateId.isEmpty()) }
        val pdfPage: ((Canvas) -> Unit)? = bg?.let {
            { c -> PdfPageSource.drawBlocking(c, pdfPages!!, it, style.width, style.height, options.pdfPagePxPerPt) }
        }
        val paper = canvas.save()
        canvas.concat(m)
        if (options.includeBackground) {
            PagePainter.drawPaper(canvas, style, background = pdfPage)
        } else {
            canvas.drawColor(Color.WHITE)
            pdfPage?.invoke(canvas)
        }
        val dark = PdfTones.isDark(store.assetsDir(id), bg) ?: (options.includeBackground && NightMode.isDarkPaper(style.paperArgb))
        page.source?.let { PagePainter.drawSource(canvas, it.number, dark, link = backTo) }
        canvas.restoreToCount(paper)
        val (strokes, elements) = layers.content(page.id)
        drawContent(canvas, m, LinkMarks.measured(elements, strokes, page.style.width), strokes, renderer, pictures, dark, linked, page.id)
        canvas.restoreToCount(sheet)
    }

    private fun exportCanvas(
        doc: PdfDocument, id: String, style: PageStyle,
        options: Options, renderer: CanvasStrokeRenderer, pictures: AssetSource, links: MutableList<PdfJoiner.Link>,
        content: NotebookStore.RegionContent,
    ) {
        val (strokes, elements) = content

        // Area to export: all content plus a margin (a blank A4 sheet for an empty canvas).
        val area = contentBounds(strokes, elements)?.apply { inset(-MARGIN, -MARGIN) }
            ?: RectF(0f, 0f, Paper.WIDTH, Paper.HEIGHT)

        /** Where the sheets show the references of linked notes and their passages; [placed]: the sheet and matrix for a point. */
        fun addLinks(sheetOf: (Float) -> Pair<Int, Matrix>) {
            for (e in elements) {
                val note = (e as? StickyElement)?.opened()?.takeIf { it.link != null } ?: continue
                val r = PassageLinks.referenceBox(note)
                val (from, m) = sheetOf((r.top + r.bottom) / 2)
                val (to, target) = sheetOf(note.link!!.bounds.top)
                val box = RectF(r.left, r.top, r.right, r.bottom).also(m::mapRect)
                val at = floatArrayOf(0f, note.link.bounds.top - 24f).also(target::mapPoints)
                links += PdfJoiner.Link(from, LinkBox(box.left, box.top, box.right, box.bottom), to, maxOf(0f, at[1]))
            }
            for (e in elements) {
                if (e !is LinkMarkElement) continue
                val r = PdfLinkPlaces.box(e) ?: continue
                val (from, m) = sheetOf((r.top + r.bottom) / 2)
                val box = RectF(r.left, r.top, r.right, r.bottom).also(m::mapRect)
                val place = LinkBox(box.left, box.top, box.right, box.bottom)
                when (val to = e.target(id)) {
                    is LinkTarget.ExternalUrl -> LinkTarget.normalizeUrl(to.url)?.let { links += PdfJoiner.Link(from, place, -1, 0f, it) }
                    is LinkTarget.InternalPage -> to.spot?.let { spot ->
                        val (sheet, target) = sheetOf(spot.y)
                        val at = floatArrayOf(0f, spot.y).also(target::mapPoints)
                        links += PdfJoiner.Link(from, place, sheet, maxOf(0f, at[1]))
                    }
                    is LinkTarget.Notebook -> {}
                }
            }
        }

        when (options.canvasLayout) {
            CanvasLayout.SINGLE_PAGE -> {
                val scale = min(1f, MAX_PAGE_SIDE / max(area.width(), area.height()))
                val w = ceil(area.width() * scale).toInt().coerceAtLeast(1)
                val h = ceil(area.height() * scale).toInt().coerceAtLeast(1)
                val page = doc.startPage(PdfDocument.PageInfo.Builder(w, h, 1).create())
                val m = Matrix().apply { setTranslate(-area.left, -area.top); postScale(scale, scale) }
                drawCanvasPart(page.canvas, m, area, scale, style, options.includeBackground, Color.WHITE, elements, strokes, renderer, pictures)
                doc.finishPage(page)
                addLinks { 0 to m }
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
                addLinks { y ->
                    val i = ((y - area.top) / sliceHeight).toInt().coerceIn(0, count - 1)
                    i to Matrix().apply { setTranslate(-area.left, -(area.top + i * sliceHeight)); postScale(scale, scale) }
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
        drawContent(canvas, m, visibleElements, visibleStrokes, renderer, pictures, dark = includeBackground && NightMode.isDarkPaper(style.paperArgb), Passages.ofCanvas(elements), CANVAS_REGION)
    }

    /** Objects first, ink on top (same order as on screen). [m] maps region → output coordinates; [dark] = dark paper. */
    internal fun drawContent(
        canvas: Canvas, m: Matrix, elements: List<Element>, strokes: List<Stroke>,
        renderer: CanvasStrokeRenderer, pictures: AssetSource, dark: Boolean, linked: Passages? = null, region: String = "",
    ) {
        val save = canvas.save()
        canvas.concat(m)
        for (e in StickyFold.opened(elements)) if (e !is TapeElement) ElementPainter.draw(canvas, linked?.numbered(e) ?: e, pictures, regionToCanvas = m, inkRenderer = renderer) // folded notes are opened for export
        canvas.restoreToCount(save)
        val dim = io.github.parthkinkar.openink.canvas.TaskMarks.dimmer(elements)
        InkOrder.draw(canvas, strokes, dark) { stroke ->
            val s = canvas.save()
            canvas.concat(m)
            renderer.draw(canvas, dim?.invoke(stroke) ?: stroke, m)
            canvas.restoreToCount(s)
        }
        if (linked != null) {
            val s = canvas.save()
            PassageLinks.clipOutNotes(canvas, m, StickyFold.opened(elements))
            linked.draw(canvas, m, region, dark)
            canvas.restoreToCount(s)
        }
        val overlay = canvas.save()
        canvas.concat(m)
        for (e in elements) if (e is TapeElement) ElementPainter.draw(canvas, e, pictures, regionToCanvas = m, inkRenderer = renderer)
        canvas.restoreToCount(overlay)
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
