package io.github.parthkinkar.openink.graph

import io.github.parthkinkar.openink.model.NotebookMeta
import io.github.parthkinkar.openink.model.PageTemplate
import io.github.parthkinkar.openink.model.Tag
import io.github.parthkinkar.openink.storage.LibraryRepository
import io.github.parthkinkar.openink.ui.GraphFilterState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class GraphTest {
    private fun note(vararg pages: String) = KeyTerms.read(pages.map { it.lines() })
    private fun terms(vararg notes: NoteTerms) = KeyTerms.shared(notes.withIndex().associate { "n${it.index}" to it.value })
    private fun notebook(id: String, tags: List<String> = emptyList(), folder: String? = null) = NotebookMeta(id, "Note $id", folder, 0, 0, PageTemplate.BLANK, tags = tags)

    @Test fun plainWordsAreNoTerms() {
        assertNull(KeyTerms.normalise("there"))
        assertNull(KeyTerms.normalise("Examples"))
        assertEquals("eigenvalue", KeyTerms.normalise("Eigenvalues"))
        assertEquals("SVD", KeyTerms.normalise("SVD"))
        assertEquals("analysis", KeyTerms.normalise("analysis"))
        assertEquals("entropy", KeyTerms.normalise("entropies"))
    }

    @Test fun sharedTermsKnowTheirPages() {
        val found = terms(note("nothing", "the eigenvalue of A", "an eigenvalue"), note("Eigenvalues again"), note("thermal physics"))
        val t = found.single { it.term == "eigenvalue" }
        assertEquals(setOf("n0", "n1"), t.uses.keys)
        assertEquals(listOf(1, 2), t.uses.getValue("n0").pages)
        assertFalse(found.any { it.term == "thermal" })
    }

    @Test fun phraseReplacesItsWords() {
        val n = "gradient descent\nuse gradient descent here\ngradient descent"
        val found = terms(note(n), note(n)).map { it.term }
        assertTrue("gradient descent" in found)
        assertFalse("gradient" in found)
    }

    @Test fun headersAndWordsInMostNotesAreLeftOut() {
        val header = Array(6) { "Pilani Campus $it\nsubject$it" }
        assertTrue(note(*header).uses.keys.none { it.startsWith("pilani") || it.startsWith("campus") })
        val many = Array(20) { note("vector stuff" + if (it < 3) "\neigenvalue" else "") }
        val found = terms(*many).map { it.term }
        assertTrue("eigenvalue" in found)
        assertFalse("vector" in found)
    }

    @Test fun sliderShowsMoreTerms() {
        assertEquals(3, KeyTerms.shownCount(1f, 3))
        assertTrue(KeyTerms.shownCount(0f, 500) < KeyTerms.shownCount(0.5f, 500))
        assertEquals(120, KeyTerms.shownCount(1f, 500))
    }

    private val lib = LibraryRepository.State(
        folders = emptyList(),
        notebooks = listOf(notebook("a", listOf("t")), notebook("b", listOf("t")), notebook("c"), notebook("d"), notebook("e")),
        tags = listOf(Tag("t", "Maths", null)),
    )
    private val snapshot = GraphManager.Snapshot(
        links = listOf(NoteLink("m", "b", "b2", "c", "c1"), NoteLink("m2", "a", "a1", "gone", null)),
        pages = mapOf("b" to listOf("b1", "b2"), "c" to listOf("c1")),
        terms = listOf(SharedTerm("basis", mapOf("c" to TermUse(2, listOf(0)), "d" to TermUse(1, listOf(4))), 2f), SharedTerm("maths", mapOf("a" to TermUse(1, emptyList()), "c" to TermUse(1, emptyList())), 1f)),
    )

    @Test fun graphHasLinksTagsAndTerms() {
        val g = GraphBuilder.build(lib, snapshot, emptySet(), GraphFilterState())
        assertEquals(setOf("n:a", "n:b", "n:c", "n:d", "t:t", "k:basis"), g.dots.map { it.id }.toSet())
        assertEquals(listOf("e"), g.unconnected.map { it.id })
        val link = g.lines.single { it.from == "n:b" && it.to == "n:c" }
        assertEquals(1, link.fromPage)
        assertEquals(0, link.toPage)
    }

    @Test fun filtersAndHiddenTerms() {
        val g = GraphBuilder.build(lib, snapshot, setOf("basis"), GraphFilterState(showTags = false))
        assertEquals(setOf("n:b", "n:c"), g.dots.map { it.id }.toSet())
        assertEquals(setOf("d", "e"), g.unconnected.map { it.id }.toSet())
    }

    @Test fun focusCountsNotebooksAsSteps() {
        fun ids(steps: Int) = GraphBuilder.build(lib, snapshot, emptySet(), GraphFilterState(), "a", steps).dots.map { it.id }.toSet()
        assertEquals(setOf("n:a", "t:t", "n:b"), ids(1))
        assertEquals(setOf("n:a", "t:t", "n:b", "n:c"), ids(2))
    }

    @Test fun relatedGivesReasons() {
        val r = GraphBuilder.related(lib, snapshot, emptySet(), "c")
        assertEquals("d", r.first().notebookId)
        assertEquals(listOf("basis"), r.first().terms)
        assertEquals(4, r.first().page)
        assertTrue(GraphBuilder.related(lib, snapshot, emptySet(), "b").none { it.notebookId == "c" })
    }

    @Test fun layoutKeepsDotsApartAndIsStable() {
        val ids = List(60) { "d$it" }
        val lines = List(59) { "d${it + 1}" to "d${(it + 1) / 3}" }
        val a = GraphLayout.place(ids, lines)
        val b = GraphLayout.place(ids, lines)
        assertTrue(ids.all { a.getValue(it).x == b.getValue(it).x && a.getValue(it).x.isFinite() })
        val nearest = ids.minOf { i -> ids.filter { it != i }.minOf { j -> hypot(a.getValue(i).x - a.getValue(j).x, a.getValue(i).y - a.getValue(j).y) } }
        assertTrue("nearest $nearest", nearest > 40f)
    }

    @Test fun newerChoiceWins() {
        val a = GraphStore.State(mapOf("x" to GraphStore.Choice(true, 5), "y" to GraphStore.Choice(true, 5)))
        val b = GraphStore.State(mapOf("x" to GraphStore.Choice(false, 9), "y" to GraphStore.Choice(false, 1)))
        val m = GraphStore.merged(a, b)
        assertFalse(m.getValue("x").hidden)
        assertTrue(m.getValue("y").hidden)
    }
}
