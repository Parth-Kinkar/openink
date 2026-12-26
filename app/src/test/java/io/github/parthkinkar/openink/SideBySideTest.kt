package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.canvas.SentNote
import io.github.parthkinkar.openink.export.NotesSheets
import io.github.parthkinkar.openink.export.Sheet
import io.github.parthkinkar.openink.model.Page
import io.github.parthkinkar.openink.model.PageSource
import io.github.parthkinkar.openink.model.PageStyle
import io.github.parthkinkar.openink.storage.SplitStates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Side by side: what's remembered, which notes go next to which page, how sent things shrink. */
class SideBySideTest {
    private fun page(id: String, of: String? = null) = Page(id, PageStyle(), source = of?.let { PageSource("pdf", it, 1) })

    @Test fun sheetsPairPagesWithTheirNotes() {
        val pages = listOf(page("1"), page("2"), page("3"))
        val a = page("a", "1"); val b = page("b", "3"); val b2 = page("b2", "3"); val lost = page("x", "gone"); val free = page("y")
        assertEquals(
            listOf(Sheet(pages[0], a), Sheet(pages[1]), Sheet(pages[2], b), Sheet(pages[2], b2), Sheet(null, lost), Sheet(null, free)),
            NotesSheets.pair(pages, listOf(a, b, b2, lost, free), all = true),
        )
        // Some pages only: nothing from other pages comes along.
        assertEquals(listOf(Sheet(pages[0], a)), NotesSheets.pair(pages.take(1), listOf(a, b, lost), all = false))
    }

    @Test fun sentThingsShrinkButNeverGrow() {
        assertEquals(1f, SentNote.fit(100f, 50f, 400f, 400f), 0f)
        assertEquals(0.5f, SentNote.fit(800f, 50f, 400f, 400f), 0f)
        assertEquals(0.25f, SentNote.fit(800f, 1600f, 400f, 400f), 0f)
    }

    @Test fun splitIsRememberedPerNotebook() {
        val file = File.createTempFile("split", ".json").apply { delete() }
        val split = SplitStates.Split(open = true, other = "b", swapped = true, fraction = 0.7f, linked = false)
        SplitStates(file).apply { put("a", split); put("c", split.copy(other = "a")); save() }
        val again = SplitStates(file)
        assertEquals(split, again.get("a"))
        // A new notebook starts closed, with the side and width used last.
        val fresh = again.get("new")
        assertFalse(fresh.open)
        assertEquals(null, fresh.other)
        assertEquals(0.7f, fresh.fraction, 0.001f)
        assertTrue(fresh.swapped)
        // Deleting a notebook closes it where it was open beside another one.
        again.remove(listOf("a"))
        assertFalse(again.get("c").open)
        assertEquals(null, again.get("c").other)
        file.delete()
    }

    @Test fun aBrokenSplitFileIsIgnored() {
        val file = File.createTempFile("split", ".json").apply { writeText("{ not json") }
        assertEquals(SplitStates.Split(), SplitStates(file).get("a"))
        assertEquals(0.75f, SplitStates.clamp(0.9f), 0f)
        assertEquals(0.5f, SplitStates.clamp(Float.NaN), 0f)
        file.delete()
    }
}
