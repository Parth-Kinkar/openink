package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.storage.InsertPlace
import io.github.parthkinkar.openink.storage.PdfInsert
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PdfInsertTest {
    private val sizes = listOf(595f to 842f, 960f to 540f, 595f to 842f)

    @Test fun `every page of the PDF keeps its size and its place in the file`() {
        val pages = PdfInsert.pages("a.pdf", sizes)
        assertEquals(listOf(0, 1, 2), pages.map { it.pdf!!.pageIndex })
        assertEquals(960f, pages[1].style.width)
        assertEquals(540f, pages[1].style.height)
        assertEquals(3, pages.map { it.id }.toSet().size)
    }

    @Test fun `chosen pages come in the order of the PDF`() {
        assertEquals(listOf(0, 2), PdfInsert.pages("a.pdf", sizes, setOf(3, 1)).map { it.pdf!!.pageIndex })
    }

    @Test fun `places become positions`() {
        assertEquals(4, PdfInsert.position(InsertPlace.AFTER, 4, "", 9))
        assertEquals(0, PdfInsert.position(InsertPlace.START, 4, "", 9))
        assertEquals(9, PdfInsert.position(InsertPlace.END, 4, "", 9))
        assertEquals(7, PdfInsert.position(InsertPlace.OTHER, 4, " 7 ", 9))
        // The page asked about went away meanwhile.
        assertEquals(2, PdfInsert.position(InsertPlace.AFTER, 4, "", 2))
    }

    @Test fun `a typed page must exist`() {
        for (bad in listOf("", "0", "10", "x")) assertNull(bad, PdfInsert.position(InsertPlace.OTHER, 1, bad, 9))
    }

    @Test fun `no place is offered twice`() {
        assertEquals(listOf(InsertPlace.AFTER, InsertPlace.START), PdfInsert.places(1, 1))
        assertEquals(listOf(InsertPlace.AFTER, InsertPlace.START, InsertPlace.END), PdfInsert.places(1, 2))
        assertEquals(listOf(InsertPlace.AFTER, InsertPlace.START, InsertPlace.OTHER), PdfInsert.places(9, 9))
    }

    @Test fun `says which numbers the pages get`() {
        assertEquals("It becomes page 1.", PdfInsert.outcome(0, 1))
        assertEquals("They become pages 13–17.", PdfInsert.outcome(12, 5))
    }
}
