package io.github.parthkinkar.openink.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.RectF
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import io.github.parthkinkar.openink.canvas.PdfPageSource
import io.github.parthkinkar.openink.model.PdfBackground
import kotlinx.coroutines.delay
import java.io.Closeable

/**
 * Finds the printed text on imported PDF pages (Latin script) by reading a picture of each page with
 * ML Kit Text Recognition, on the tablet. The model is delivered by Google Play services.
 */
class PdfTextReader : Closeable {

    private val client = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    /** Lines of text on a page of [width] × [height] points, with their boxes in page points. */
    suspend fun read(source: PdfPageSource, bg: PdfBackground, width: Float): List<Pair<String, RectF>> =
        process(source, bg, width) { text, scale ->
            text.textBlocks.flatMap { it.lines }.mapNotNull { line -> line.boundingBox?.let { line.text to it.scaled(scale) } }
        }

    /** The same page word by word, numbered by line, for selecting text. */
    suspend fun words(source: PdfPageSource, bg: PdfBackground, width: Float): List<Word> =
        process(source, bg, width) { text, scale ->
            text.textBlocks.flatMap { it.lines }.flatMapIndexed { n, line ->
                line.elements.mapNotNull { e -> e.boundingBox?.let { Word(e.text, it.scaled(scale), n) } }
            }
        }

    private fun Rect.scaled(f: Float) = RectF(left * f, top * f, right * f, bottom * f)

    private suspend fun <T> process(source: PdfPageSource, bg: PdfBackground, width: Float, result: (Text, Float) -> T): T {
        val page = source.render(bg, PX_PER_PT, maxPixels = MAX_PIXELS) ?: error("Couldn't render the PDF page")
        // PDF pages are transparent where nothing is painted; the recognizer needs white paper.
        val bitmap = Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply { drawColor(Color.WHITE); drawBitmap(page, 0f, 0f, null) }
        page.recycle()
        try {
            return result(client.process(InputImage.fromBitmap(bitmap, 0)).await(), width / bitmap.width)
        } finally {
            bitmap.recycle()
        }
    }

    override fun close() = client.close()

    companion object {
        private const val PX_PER_PT = 3f
        private const val MAX_PIXELS = 8_000_000

        /** Makes sure Play services has the text model, asking it to download it if not. */
        suspend fun ensureModel(context: Context) {
            PdfTextReader().use { reader ->
                val modules = ModuleInstall.getClient(context)
                if (modules.areModulesAvailable(reader.client).await().areModulesAvailable()) return
                modules.installModules(ModuleInstallRequest.newBuilder().addApi(reader.client).build()).await()
                repeat(120) {
                    if (modules.areModulesAvailable(reader.client).await().areModulesAvailable()) return
                    delay(1000)
                }
                error("Google Play services didn't finish downloading the text model")
            }
        }
    }
}
