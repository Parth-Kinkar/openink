package io.github.parthkinkar.openink.ai

import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.graphics.pdf.models.selection.SelectionBoundary
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.LruCache
import androidx.annotation.RequiresApi
import io.github.parthkinkar.openink.canvas.ElementGeometry
import io.github.parthkinkar.openink.canvas.PdfPageSource
import io.github.parthkinkar.openink.canvas.TextMeasure
import io.github.parthkinkar.openink.model.PdfBackground
import io.github.parthkinkar.openink.model.TextElement
import io.github.parthkinkar.openink.storage.NotebookStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * Finds the text under a long press, for selecting it: a typed text box, handwriting (when
 * recognition is on), or the printed text of an imported PDF page. PDF text comes from the file
 * itself on Android 15+; scanned pages and pictures of words are read with OCR when it's on.
 */
class TextFinder(private val ai: AiManager, private val notebooks: NotebookStore) {

    private val pdfWords = LruCache<String, List<Word>>(8)
    private val ocrWords = LruCache<String, List<Word>>(8)

    /** The block with a word at ([x], [y]) (region coordinates, within [slack]), and that word. */
    suspend fun find(notebookId: String, snapshot: RegionSnapshot, x: Float, y: Float, slack: Float): Pair<TextBlock, Int>? {
        fun hit(words: List<Word>): Pair<TextBlock, Int>? {
            val block = TextBlock(snapshot.regionKey, words)
            return block.wordAt(x, y, slack)?.let { block to it }
        }
        // Typed text boxes, topmost first.
        for (e in snapshot.elements.asReversed()) if (e is TextElement) hit(typedWords(e))?.let { return it }

        if (ai.canReadInk) {
            val lines = withContext(Dispatchers.Default) { InkLines.group(snapshot.strokes) }
            if (lines.any { RectF(it.box).apply { inset(-slack, -slack) }.contains(x, y) }) {
                val texts = ai.lineTexts(notebookId, snapshot.regionKey, lines)
                var n = 0
                val words = lines.zip(texts).flatMap { (line, text) -> if (text.isBlank()) emptyList() else inkWords(line, text, n++) }
                hit(words)?.let { return it }
            }
        }

        val bg = snapshot.pdf?.takeIf { it.templateId.isEmpty() } ?: return null
        val assets = notebooks.assetsDir(notebookId)
        val key = "$notebookId/${bg.asset}#${bg.pageIndex}"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            val words = pdfWords.get(key) ?: withContext(Dispatchers.IO) {
                runCatching { embeddedWords(File(assets, bg.asset), bg.pageIndex) }.getOrDefault(emptyList())
            }.also { pdfWords.put(key, it) }
            hit(words)?.let { return it }
        }
        if (ai.canReadPdf) {
            val words = ocrWords.get(key) ?: ai.pdfWords(assets, bg, snapshot.width).also { ocrWords.put(key, it) }
            hit(words)?.let { return it }
        }
        return null
    }

    /**
     * Every text of a page (or the canvas) that has something in [near] (region coordinates), each
     * in reading order. Handwriting is only read where it lies under [near].
     */
    suspend fun textsNear(notebookId: String, snapshot: RegionSnapshot, near: List<RectF>): List<List<Word>> {
        val out = ArrayList<List<Word>>()
        fun touches(box: RectF) = near.any { RectF.intersects(it, box) }
        for (e in snapshot.elements) if (e is TextElement) typedWords(e).let { w -> if (w.any { touches(it.box) }) out += w }
        if (ai.canReadInk) {
            val lines = withContext(Dispatchers.Default) { InkLines.group(snapshot.strokes) }.filter { touches(it.box) }
            if (lines.isNotEmpty()) {
                val texts = ai.lineTexts(notebookId, snapshot.regionKey, lines)
                var n = 0
                out += lines.zip(texts).flatMap { (line, text) -> if (text.isBlank()) emptyList() else inkWords(line, text, n++) }
            }
        }
        val bg = snapshot.pdf?.takeIf { it.templateId.isEmpty() } ?: return out
        val assets = notebooks.assetsDir(notebookId)
        val key = "$notebookId/${bg.asset}#${bg.pageIndex}"
        var printed = emptyList<Word>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            printed = pdfWords.get(key) ?: withContext(Dispatchers.IO) {
                runCatching { embeddedWords(File(assets, bg.asset), bg.pageIndex) }.getOrDefault(emptyList())
            }.also { pdfWords.put(key, it) }
        }
        if (printed.isEmpty() && ai.canReadPdf) {
            printed = ocrWords.get(key) ?: ai.pdfWords(assets, bg, snapshot.width).also { ocrWords.put(key, it) }
        }
        out += printed
        return out.filter { it.isNotEmpty() }
    }

    /** The words of a text box, where its layout puts them. */
    private fun typedWords(e: TextElement): List<Word> {
        val layout = TextMeasure.boxLayout(e, e.width)
        val left = -e.width / 2 + TextMeasure.PAD
        val top = -e.height / 2 + TextMeasure.PAD
        val angle = Math.toRadians(e.rotation.toDouble())
        val c = cos(angle).toFloat()
        val s = sin(angle).toFloat()
        return Regex("\\S+").findAll(e.text).map { m ->
            val line = layout.getLineForOffset(m.range.first)
            val x0 = layout.getPrimaryHorizontal(m.range.first)
            val end = m.range.last + 1
            val x1 = if (end < layout.getLineEnd(line)) layout.getPrimaryHorizontal(end) else layout.getLineRight(line)
            // Box-local → region, through the box's rotation.
            val local = RectF(left + minOf(x0, x1), top + layout.getLineTop(line), left + max(x0, x1), top + layout.getLineBottom(line))
            val xs = floatArrayOf(local.left, local.right, local.right, local.left)
            val ys = floatArrayOf(local.top, local.top, local.bottom, local.bottom)
            val out = RectF(Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
            for (i in 0..3) {
                val px = e.cx + xs[i] * c - ys[i] * s
                val py = e.cy + xs[i] * s + ys[i] * c
                out.set(minOf(out.left, px), minOf(out.top, py), max(out.right, px), max(out.bottom, py))
            }
            Word(m.value, out, line)
        }.toList()
    }

    /**
     * Where each word of a recognised line is: the recognizer doesn't say, so the line is cut at its
     * widest gaps between strokes. If there aren't enough gaps (joined writing), by letter count.
     */
    private fun inkWords(line: InkLine, text: String, number: Int): List<Word> {
        val tokens = text.split(' ').filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return emptyList()
        val runs = mutableListOf<RectF>()
        for (b in line.strokes.mapNotNull { InkLines.boundsOf(it) }.sortedBy { it.left }) {
            val last = runs.lastOrNull()
            if (last != null && b.left <= last.right + 0.5f) last.union(b) else runs += RectF(b)
        }
        if (runs.size >= tokens.size) {
            val cuts = (1 until runs.size).sortedByDescending { runs[it].left - runs[it - 1].right }.take(tokens.size - 1).sorted()
            val starts = listOf(0) + cuts
            return tokens.mapIndexed { i, token ->
                val end = starts.getOrElse(i + 1) { runs.size }
                Word(token, RectF(runs[starts[i]].left, line.box.top, runs[end - 1].right, line.box.bottom), number)
            }
        }
        val perChar = line.box.width() / text.length.coerceAtLeast(1)
        var at = 0
        return tokens.map { token ->
            val start = text.indexOf(token, at).coerceAtLeast(0)
            at = start + token.length
            Word(token, RectF(line.box.left + start * perChar, line.box.top, line.box.left + at * perChar, line.box.bottom), number)
        }
    }

    /** The words stored in the PDF itself, with their boxes (Android 15+). */
    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    private fun embeddedWords(file: File, pageIndex: Int): List<Word> =
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { pdf ->
                pdf.openPage(pageIndex).use { page ->
                    val text = page.textContents.joinToString("") { it.text }
                    var line = 0
                    var previous: RectF? = null
                    Regex("\\S+").findAll(text).take(MAX_PDF_WORDS).mapNotNull { m ->
                        val selected = page.selectContent(SelectionBoundary(m.range.first), SelectionBoundary(m.range.last + 1))
                            ?.selectedTextContents ?: return@mapNotNull null
                        val box = RectF()
                        selected.forEach { content -> content.bounds.forEach { if (box.isEmpty) box.set(it) else box.union(it) } }
                        if (box.isEmpty) return@mapNotNull null
                        previous?.let { p -> if (abs(box.centerY() - p.centerY()) > 0.6f * p.height() || box.left < p.left) line++ }
                        previous = box
                        Word(m.value, box, line)
                    }.toList()
                }
            }
        }

    private companion object {
        const val MAX_PDF_WORDS = 4000
    }
}
