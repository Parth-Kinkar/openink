package io.github.parthkinkar.openink.export

import android.graphics.pdf.PdfDocument
import android.graphics.Matrix
import io.github.parthkinkar.openink.canvas.AssetCache
import io.github.parthkinkar.openink.canvas.Brushes
import io.github.parthkinkar.openink.canvas.InkOrder
import io.github.parthkinkar.openink.canvas.LinkMarks
import io.github.parthkinkar.openink.canvas.PagePainter
import io.github.parthkinkar.openink.canvas.PdfPageSource
import io.github.parthkinkar.openink.canvas.PdfTones
import io.github.parthkinkar.openink.model.Page
import io.github.parthkinkar.openink.model.PageTemplate
import io.github.parthkinkar.openink.storage.NotebookStore
import java.io.File

/**
 * A notebook's writing as an addition to the PDF it was made from ([PdfUpdate]): the PDF's own pages
 * keep their text and links and get the ink on top; pages added in Openink are drawn like in an
 * export. Pages come in the notebook's order, and deleted ones are gone.
 */
object PdfOriginal {

    private const val WHITE = 0xFFFFFFFF.toInt()
    /** Pages with writing per part (PdfDocument keeps their pictures in memory). */
    private const val PART_PAGES = 25

    /**
     * Writes into [to] what must follow the bytes of the PDF [asset] of notebook [id]; [temp] is for
     * files made on the way. Returns false when the PDF needs nothing added.
     */
    fun addition(store: NotebookStore, id: String, asset: String, temp: File, to: File): Boolean {
        val generation = ExportLayerGeneration(id)
        val dir = store.assetsDir(id)
        val pages = store.readInfo(id).pages
        val renderer = Brushes.createOffscreenRenderer()
        val pictures = AssetCache(dir).blocking
        // Only the flattened addition is visible-only; the imported asset and all
        // editable layer contents on disk remain unchanged.
        val layers = PageExportLayers(store, id, pages.map(Page::id), generation = generation)
        val linked = PdfExporter.Passages.of(pages, layers)
        val parts = ArrayList<File>()
        var doc: PdfDocument? = null
        var count = 0
        fun close() {
            val d = doc ?: return
            doc = null
            try { parts[parts.size - 1].outputStream().use(d::writeTo) } finally { d.close() }
        }
        /** Draws one page into the current part. */
        fun drawn(page: Page, draw: (android.graphics.Canvas) -> Unit): PdfUpdate.Ink {
            if (count == PART_PAGES) { close(); count = 0 }
            val d = doc ?: PdfDocument().also { doc = it; count = 0; parts += File(temp, "part-${parts.size}.pdf") }
            val out = d.startPage(PdfDocument.PageInfo.Builder(page.style.width.toInt(), page.style.height.toInt(), count + 1).create())
            draw(out.canvas)
            d.finishPage(out)
            return PdfUpdate.Ink(parts.size - 1, count++)
        }
        try {
            return PdfPageSource(dir).use { source ->
                val sheets = pages.map { page ->
                    val own = page.imported?.takeIf { it.asset == asset }
                    if (own == null) return@map PdfUpdate.Added(drawn(page) { c ->
                        PdfExporter.drawPage(c, 0f, 1f, store, id, page, PdfExporter.Options(), renderer, pictures, source, layers, linked)
                    })
                    val (strokes, objects) = layers.content(page.id)
                    val elements = LinkMarks.measured(objects, strokes, page.style.width)
                    val lines = page.style.template != PageTemplate.BLANK
                    val ink = if (strokes.isEmpty() && elements.isEmpty() && !lines) null else drawn(page) { c ->
                        if (lines) PagePainter.drawPageLines(c, page.style)
                        // Highlighter is blended differently on a dark page; known once it was rendered.
                        if (PdfTones.isDark(dir, own) == null && strokes.any(InkOrder::isHighlighter)) source.render(own, 0.3f)?.recycle()
                        PdfExporter.drawContent(c, Matrix(), elements, strokes, renderer, pictures, PdfTones.isDark(dir, own) == true, linked, page.id)
                    }
                    PdfUpdate.Own(own.pageIndex, ink, page.style.paperArgb.takeIf { it != WHITE })
                }
                close()
                layers.validate()
                to.outputStream().buffered().use { PdfUpdate.write(File(dir, asset), parts, sheets, id, it) }.also { layers.validate() }
            }
        } finally {
            doc?.close()
            parts.forEach { it.delete() }
        }
    }
}
