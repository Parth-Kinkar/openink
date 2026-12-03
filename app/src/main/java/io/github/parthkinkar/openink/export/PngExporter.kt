package io.github.parthkinkar.openink.export

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.RectF
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import io.github.parthkinkar.openink.canvas.AssetCache
import io.github.parthkinkar.openink.canvas.Brushes
import io.github.parthkinkar.openink.canvas.PagePainter
import io.github.parthkinkar.openink.canvas.PdfPageSource
import io.github.parthkinkar.openink.model.NotebookKind
import io.github.parthkinkar.openink.model.Paper
import io.github.parthkinkar.openink.storage.NotebookStore
import java.io.OutputStream
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Turns notebook pages into PNG pictures: one picture per page, or one picture of everything on an
 * infinite canvas. Draws the same way as [PdfExporter], but into a bitmap.
 *
 * Reads from disk; call it on a background thread (the disk thread, so it runs after pending saves).
 * Only one picture's bitmap is in memory at a time.
 */
object PngExporter {

    /** [maxSide] and [maxPixels] keep huge canvases within memory and what photo apps can open. */
    enum class Quality(val label: String, val pxPerPt: Float, val maxSide: Int, val maxPixels: Int) {
        STANDARD("Standard", 2f, 4096, 12_000_000),
        HIGH("High", 4f, 8192, 32_000_000),
    }

    data class Options(
        /** Paper colour and its lines. Off = only ink and objects, on a transparent background. */
        val includeBackground: Boolean = true,
        val quality: Quality = Quality.HIGH,
    )

    /** One picture to make. [pageId] null = the whole canvas. */
    data class Picture(val notebookId: String, val pageId: String?, val fileName: String)

    /**
     * The pictures a notebook turns into, in page order, named after [baseName]:
     * "Name.png" for a canvas or a one-page notebook, else "Name - page 03.png".
     */
    fun pictures(store: NotebookStore, notebookId: String, baseName: String): List<Picture> {
        val info = store.readInfo(notebookId)
        if (info.kind == NotebookKind.CANVAS) return listOf(Picture(notebookId, null, "$baseName.png"))
        if (info.pages.size == 1) return listOf(Picture(notebookId, info.pages[0].id, "$baseName.png"))
        val digits = info.pages.size.toString().length
        return info.pages.mapIndexed { i, page ->
            Picture(notebookId, page.id, "$baseName - page ${(i + 1).toString().padStart(digits, '0')}.png")
        }
    }

    fun export(store: NotebookStore, picture: Picture, options: Options, out: OutputStream) {
        val bitmap = render(store, picture, options)
        try {
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) { "Couldn't write the picture" }
        } finally {
            bitmap.recycle()
        }
    }

    private fun render(store: NotebookStore, picture: Picture, options: Options): Bitmap {
        val id = picture.notebookId
        val info = store.readInfo(id)
        val renderer: CanvasStrokeRenderer = Brushes.createOffscreenRenderer()
        val assets = AssetCache(store.assetsDir(id)).blocking
        val pageId = picture.pageId

        if (pageId != null) {
            val page = info.pages.first { it.id == pageId }
            val style = page.style
            val scale = scaleFor(style.width, style.height, options.quality)
            return bitmap(style.width, style.height, scale) { canvas ->
                PdfPageSource(store.assetsDir(id)).use { pdfPages ->
                    val pdfPage: ((Canvas) -> Unit)? = page.pdf?.let {
                        { c -> PdfPageSource.drawBlocking(c, pdfPages, it, style.width, style.height, scale) }
                    }
                    val save = canvas.save()
                    canvas.scale(scale, scale)
                    if (options.includeBackground) {
                        PagePainter.drawPaper(canvas, style, pxPerPt = null, background = pdfPage)
                    } else if (pdfPage != null) {
                        // An imported PDF page is a sheet of its own: keep it white, not see-through.
                        canvas.drawColor(Color.WHITE)
                        pdfPage(canvas)
                    }
                    canvas.restoreToCount(save)
                }
                PdfExporter.drawContent(
                    canvas, Matrix().apply { setScale(scale, scale) },
                    store.readPageElements(id, pageId), store.readStrokes(id, pageId), renderer, assets,
                )
            }
        }

        val tiles = store.readTiles(id).values
        val strokes = tiles.flatMap { it.strokes }
        val elements = tiles.flatMap { it.elements }
        val area = PdfExporter.contentBounds(strokes, elements)?.apply { inset(-PdfExporter.MARGIN, -PdfExporter.MARGIN) }
            ?: RectF(0f, 0f, Paper.WIDTH, Paper.HEIGHT)
        val scale = scaleFor(area.width(), area.height(), options.quality)
        return bitmap(area.width(), area.height(), scale) { canvas ->
            val m = Matrix().apply { setTranslate(-area.left, -area.top); postScale(scale, scale) }
            PdfExporter.drawCanvasPart(
                canvas, m, area, scale, info.style, options.includeBackground, Color.TRANSPARENT,
                elements, strokes, renderer, assets,
            )
        }
    }

    /** Pixels per point: the quality's, lowered if the picture would get too large. */
    private fun scaleFor(width: Float, height: Float, q: Quality): Float =
        minOf(q.pxPerPt, q.maxSide / max(width, height), sqrt(q.maxPixels / (width * height)))

    private fun bitmap(width: Float, height: Float, scale: Float, draw: (Canvas) -> Unit): Bitmap {
        val bitmap = Bitmap.createBitmap(
            (width * scale).roundToInt().coerceAtLeast(1),
            (height * scale).roundToInt().coerceAtLeast(1),
            Bitmap.Config.ARGB_8888,
        )
        draw(Canvas(bitmap))
        return bitmap
    }
}
