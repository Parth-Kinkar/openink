package io.github.parthkinkar.openink.canvas

import androidx.ink.strokes.Stroke
import io.github.parthkinkar.openink.model.Element

/** Something sent from one notebook to the notes beside it ("Send to notes"), and the place it came from. */
sealed class SentNote {
    class Text(val text: String) : SentNote()
    /** A cut-out of a PDF page, saved in the receiving notebook's assets; size in points. */
    class Picture(val asset: String, val width: Float, val height: Float) : SentNote()
    /** Copies of ink and objects, their top-left corner at 0,0. */
    class Ink(val strokes: List<Stroke>, val elements: List<Element>, val width: Float, val height: Float) : SentNote()

    companion object {
        /** Space kept free at the sides of the page, and at the right for the link badge. */
        const val MARGIN = 36f
        const val BADGE = 16f
        const val GAP = 14f
        const val FONT = 12f
        const val MIN_FONT = 7f
        /** Where notes start on an empty page (under its "Page 7"). */
        const val TOP = 44f
        const val BOTTOM = 28f

        /** How much something [w] × [h] shrinks to fit in [maxW] × [maxH] (never enlarged). */
        fun fit(w: Float, h: Float, maxW: Float, maxH: Float): Float = minOf(1f, maxW / maxOf(w, 1f), maxH / maxOf(h, 1f))
    }
}
