package io.github.parthkinkar.openink.ai

import android.graphics.RectF
import io.github.parthkinkar.openink.model.Element
import io.github.parthkinkar.openink.model.PdfBackground
import kotlin.math.max

/** A word that can be selected: its box in region coordinates, and which line of its block it's on. */
class Word(val text: String, val box: RectF, val line: Int)

/**
 * Text that can be selected together, in reading order: one typed text box, the handwriting of a
 * page (or the canvas), or the printed text of a PDF page.
 */
class TextBlock(val regionKey: String, val words: List<Word>) {

    private fun dx(b: RectF, x: Float) = max(0f, max(b.left - x, x - b.right))
    private fun dy(b: RectF, y: Float) = max(0f, max(b.top - y, y - b.bottom))

    /** The word under a point (region coordinates), allowing [slack] around it. */
    fun wordAt(x: Float, y: Float, slack: Float): Int? = words.indices
        .filter { dx(words[it].box, x) <= slack && dy(words[it].box, y) <= slack }
        .minByOrNull { dx(words[it].box, x) + dy(words[it].box, y) }

    /** The word closest to a point; being on the right line matters more than the distance along it. */
    fun nearest(x: Float, y: Float): Int = words.indices.minByOrNull { dx(words[it].box, x) + 4 * dy(words[it].box, y) } ?: 0

    fun text(from: Int, to: Int): String = buildString {
        for (i in from..to) {
            if (i > from) append(if (words[i].line != words[i - 1].line) '\n' else ' ')
            append(words[i].text)
        }
    }

    /** One box per line covering the words [from]..[to]. */
    fun lineBoxes(from: Int, to: Int): List<RectF> {
        val boxes = mutableListOf<RectF>()
        for (i in from..to) {
            if (i > from && words[i].line == words[i - 1].line) boxes.last().union(words[i].box) else boxes += RectF(words[i].box)
        }
        return boxes
    }
}

/** What's on a page (or the canvas) at the moment of a long press; strokes are in region coordinates. */
class RegionSnapshot(
    val regionKey: String,
    val strokes: List<PlacedStroke>,
    val elements: List<Element>,
    val pdf: PdfBackground?,
    /** Page width in points (for PDF pages). */
    val width: Float,
)
