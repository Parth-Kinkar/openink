package io.github.parthkinkar.openink.storage

import io.github.parthkinkar.openink.model.Page
import io.github.parthkinkar.openink.model.PageStyle
import io.github.parthkinkar.openink.model.PdfBackground
import io.github.parthkinkar.openink.model.newId
import java.io.File

/** A PDF read for the import window: a copy in the cache, and the size of each of its pages (points). */
class StagedPdf(val file: File, val name: String, val sizes: List<Pair<Float, Float>>)

/** Where the pages of a PDF go in a notebook that has pages already. */
enum class InsertPlace { AFTER, START, END, OTHER }

/** The rules of importing a PDF into an open notebook. */
object PdfInsert {
    /**
     * The number of pages before the new ones, or null without a valid choice. [after]: the page
     * asked about (1-based); [typed]: what was typed for [InsertPlace.OTHER]; [count]: pages now.
     */
    fun position(place: InsertPlace, after: Int, typed: String, count: Int): Int? = when (place) {
        InsertPlace.AFTER -> after.coerceIn(0, count)
        InsertPlace.START -> 0
        InsertPlace.END -> count
        InsertPlace.OTHER -> typed.trim().toIntOrNull()?.takeIf { it in 1..count }
    }

    /** The places worth offering: none that means the same as another. */
    fun places(after: Int, count: Int): List<InsertPlace> = buildList {
        add(InsertPlace.AFTER)
        add(InsertPlace.START)
        if (after < count) add(InsertPlace.END)
        if (count > 2) add(InsertPlace.OTHER)
    }

    /** A page for each page of a PDF at its own size, or for the [chosen] ones (1-based) in the PDF's order. */
    fun pages(asset: String, sizes: List<Pair<Float, Float>>, chosen: Set<Int>? = null): List<Page> =
        sizes.mapIndexedNotNull { i, (w, h) ->
            if (chosen != null && i + 1 !in chosen) null
            else Page(newId(), PageStyle(customWidth = w, customHeight = h), PdfBackground(asset, i))
        }

    /** "They become pages 13–17." */
    fun outcome(position: Int, added: Int): String =
        if (added == 1) "It becomes page ${position + 1}." else "They become pages ${position + 1}–${position + added}."
}
