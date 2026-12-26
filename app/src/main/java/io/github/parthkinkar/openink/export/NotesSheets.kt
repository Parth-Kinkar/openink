package io.github.parthkinkar.openink.export

import io.github.parthkinkar.openink.model.Page

/** One sheet of an exported PDF: a page, and in a side-by-side export the notes next to it. */
data class Sheet(val page: Page?, val note: Page? = null)

/** Which pages go next to each other in a side-by-side export. */
object NotesSheets {
    /**
     * A sheet for each of [pages]; a page with several notes pages comes once with each of them, one
     * without notes gets an empty half. With [all], notes whose page is gone come last, on their own.
     */
    fun pair(pages: List<Page>, notes: List<Page>, all: Boolean): List<Sheet> {
        val bySource = notes.groupBy { it.source?.pageId }
        val sheets = pages.flatMap { page -> bySource[page.id]?.map { Sheet(page, it) } ?: listOf(Sheet(page)) }
        if (!all) return sheets
        val ids = pages.map { it.id }.toSet()
        return sheets + notes.filter { it.source?.pageId !in ids }.map { Sheet(null, it) }
    }
}
