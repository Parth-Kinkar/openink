package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.help.FeatureSearch
import io.github.parthkinkar.openink.help.Features
import io.github.parthkinkar.openink.help.Feedback
import io.github.parthkinkar.openink.help.Place
import io.github.parthkinkar.openink.help.Topic
import io.github.parthkinkar.openink.settings.ToolId
import io.github.parthkinkar.openink.ui.LibraryPage
import io.github.parthkinkar.openink.ui.settingsSearchIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FeatureSearchTest {
    private fun top(query: String, n: Int = 3, strict: Boolean = false) = FeatureSearch.find(query, strict).found.take(n).map { it.title }
    private fun finds(query: String, title: String, n: Int = 3, strict: Boolean = false) =
        assertTrue("$query -> ${top(query, 6, strict)}", title in top(query, n, strict))

    @Test fun everydayWords() {
        finds("black paper", "Paper colour", 1)
        finds("black background", "Paper colour")
        finds("export page", "Export as PDF", 1)
        finds("palm rejection", "Stylus only", 1)
        finds("stop finger writing", "Stylus only", 1)
        finds("split screen", "PDF and notes side by side", 1)
        finds("pomodoro", "Focus timer", 1)
        finds("backup", "Google Drive backup")
        finds("backup", "Notes folder")
        finds("lined paper", "Page templates", 1)
        finds("how do I convert my handwriting to text", "Handwriting to text", 1)
        finds("change color of ink", "Change the colour or pen of writing", 4)
        finds("s pen button", "Pen button", 1)
        finds("dark mode", "Dark theme")
        finds("filled shape", "Shapes")
    }

    @Test fun titleFirst() {
        for (f in Features.all) finds(f.title, f.title, 1)
    }

    @Test fun typosAndHalfWords() {
        finds("laso", "Lasso", 1)
        finds("higlighter", "Highlighter")
        finds("templats", "Page templates")
        finds("tabel", "Tables", 1)
        finds("eras", "Eraser")
        finds("pomo", "Focus timer", 1)
        finds("Zóom", "Zoom", 1)
    }

    @Test fun anotherWordIsNoTypo() {
        finds("tape", "Tape", 1)
        assertTrue(top("test").isEmpty())
        assertFalse("Shapes" in top("share", 9))
        finds("gird", "Tables")
    }

    @Test fun nothingFound() {
        val r = FeatureSearch.find("blockchain")
        assertTrue(r.found.isEmpty() && r.closest.isEmpty())
        // Only part of it fits: offered as closest, not as found.
        val p = FeatureSearch.find("eraser blockchain")
        assertTrue(p.found.isEmpty())
        assertTrue(p.closest.any { it.title == "Eraser" })
        for (q in listOf("", " ", "?", "a")) assertTrue(FeatureSearch.find(q).found.isEmpty())
    }

    @Test fun strictKeepsOutOfTheWay() {
        finds("black paper", "Paper colour", 1, strict = true)
        // Words that only stand in an explanation.
        for (q in listOf("letting", "changes nothing", "ph", "photosynthesis", "newton")) assertTrue(q + top(q, 3, true), top(q, 3, true).isEmpty())
    }

    @Test fun listIsSound() {
        assertEquals(Features.all.size, Features.all.map { it.id }.toSet().size)
        val settings = settingsSearchIndex().map { it.id }.toSet()
        val pages = LibraryPage.entries.map { it.name }.toSet()
        for (f in Features.all) when (val p = f.place) {
            is Place.InSettings -> assertTrue(f.title, p.entry in settings)
            is Place.InLibrary -> assertTrue(f.title, p.page in pages)
            else -> {}
        }
        for (t in Topic.entries) assertTrue(t.label, Features.all.any { it.topic == t })
        for (t in ToolId.entries) assertTrue(t.label, Features.all.any { it.place == Place.InToolbar(t) })
    }

    @Test fun typos() {
        assertEquals(0, FeatureSearch.typos("tape", "tape"))
        assertEquals(1, FeatureSearch.typos("gird", "grid"))
        assertEquals(1, FeatureSearch.typos("laso", "lasso"))
        assertEquals(3, FeatureSearch.typos("a", "abcd"))
    }

    @Test fun feedbackAddresses() {
        val d = Feedback.Details("2.23.0", "motorola Pad & pen", "16", " black paper ")
        assertEquals(
            "https://tally.so/r/dblWNN?kind=Bug&version=2.23.0&tablet=motorola%20Pad%20%26%20pen&android=16",
            Feedback.form(Feedback.Kind.BUG, d),
        )
        // A suggestion says nothing about the tablet, and a bug report not what was searched.
        assertEquals("https://tally.so/r/dblWNN?kind=Feature&version=2.23.0&words=black%20paper", Feedback.form(Feedback.Kind.FEATURE, d))
        for (text in listOf(Feedback.gitHub(Feedback.Kind.FEATURE, d), Feedback.filledIn(Feedback.Kind.FEATURE, d))) assertFalse(text, "motorola" in text)
        assertTrue("title=black%20paper&" in Feedback.gitHub(Feedback.Kind.FEATURE, d))
        assertFalse("black" in Feedback.gitHub(Feedback.Kind.BUG, d))
        assertFalse("words" in Feedback.form(Feedback.Kind.FEATURE, d.copy(words = " ")))
    }
}
