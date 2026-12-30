package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.storage.FontFace
import io.github.parthkinkar.openink.storage.FontKind
import io.github.parthkinkar.openink.storage.FontStore
import io.github.parthkinkar.openink.storage.GoogleFontList
import io.github.parthkinkar.openink.storage.OwnFont
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class GoogleFontsTest {
    private val shipped = GoogleFontList.parse(File("src/main/assets/google_fonts.txt").readText())

    @Test fun `the shipped list can be read`() {
        assertTrue(shipped.size > 1900)
        assertEquals(shipped.size, shipped.map { it.id }.toSet().size)
        assertEquals(FontKind.entries.toSet(), shipped.map { it.kind }.toSet())
        val lato = shipped.first { it.name == "Lato" }
        assertEquals(mapOf(FontFace.REGULAR to "400", FontFace.BOLD to "700", FontFace.ITALIC to "400i", FontFace.BOLD_ITALIC to "700i"), lato.styles)
        assertEquals(mapOf(FontFace.REGULAR to "400i"), shipped.first { it.name == "Molle" }.styles)
    }

    @Test fun `broken lines are left out`() {
        val list = GoogleFontList.parse("Caveat\tH\t400\t700\n\nNo kind\tX\t400\nNo style\tH\nOnly name\nBuda\tD\t300\n")
        assertEquals(listOf("Caveat", "Buda"), list.map { it.name })
    }

    @Test fun `search takes any words and puts names that start with it first`() {
        val list = GoogleFontList.parse("Open Sans\tN\t400\nSansita\tD\t400\nNoto Sans\tN\t400\nCaveat\tH\t400")
        assertEquals(listOf("Sansita", "Open Sans", "Noto Sans"), GoogleFontList.search(list, " sans ", null).map { it.name })
        assertEquals(listOf("Open Sans"), GoogleFontList.search(list, "sans op", null).map { it.name })
        assertEquals(listOf("Open Sans", "Noto Sans"), GoogleFontList.search(list, "sans", FontKind.SANS).map { it.name })
        assertEquals(4, GoogleFontList.search(list, "", null).size)
    }

    @Test fun `addresses`() {
        assertEquals("https://fonts.googleapis.com/css2?family=Open+Sans:wght@400;700", GoogleFontList.cssUrl("Open Sans", listOf("700", "400")))
        assertEquals("https://fonts.googleapis.com/css2?family=Lato:ital,wght@0,400;0,700;1,400;1,700", GoogleFontList.cssUrl("Lato", listOf("400", "700", "400i", "700i")))
        assertEquals("https://fonts.googleapis.com/css2?family=Molle:ital,wght@1,400&text=%26Mo", GoogleFontList.cssUrl("Molle", listOf("400i"), "&Mo"))
    }

    @Test fun `only the letters go out, not the words`() {
        assertEquals("ehlo", GoogleFontList.letters("hello\n hole"))
        assertEquals("aé😀", GoogleFontList.letters("😀éa a"))
        assertEquals("", GoogleFontList.letters("  "))
    }

    @Test fun `files of a CSS answer`() {
        fun face(style: String, weight: Int, url: String) = "@font-face {\n  font-family: 'X';\n  font-style: $style;\n  font-weight: $weight;\n  src: url($url) format('truetype');\n}\n"
        val css = face("normal", 400, "https://fonts.gstatic.com/s/x/a.ttf") + face("italic", 700, "https://fonts.gstatic.com/s/x/b.ttf") + face("normal", 700, "https://example.com/c.ttf")
        val files = GoogleFontList.files(css)
        assertEquals(2, files.size)
        assertEquals(
            mapOf(FontFace.REGULAR to "https://fonts.gstatic.com/s/x/a.ttf", FontFace.BOLD_ITALIC to "https://fonts.gstatic.com/s/x/b.ttf"),
            GoogleFontList.match(mapOf(FontFace.REGULAR to "400", FontFace.BOLD_ITALIC to "700i"), files),
        )
        assertNull(GoogleFontList.match(mapOf(FontFace.REGULAR to "400", FontFace.BOLD to "700"), files))
        assertTrue(GoogleFontList.files("<html>Sign in</html>").isEmpty())
    }

    @Test fun `a downloaded font keeps its faces in the list`() {
        val id = GoogleFontList.idOf("Lato")
        val lato = OwnFont(id, "Lato", 5, google = true, faces = setOf(FontFace.BOLD_ITALIC, FontFace.BOLD))
        val own = OwnFont("ab".repeat(16), "Mine", 7)
        assertEquals(listOf(id, "$id-b", "$id-bi"), lato.files)
        assertEquals(listOf(own.id), own.files)
        val state = FontStore.State(listOf(lato, own), rev = 2)
        assertEquals(state, FontStore.parse(JSONObject(FontStore.toJson(state).put("rev", 2).toString())))
        val odd = FontStore.toJson(state).also { it.getJSONArray("fonts").getJSONObject(0).getJSONArray("faces").put("../x").put("") }
        assertEquals(lato, FontStore.parse(odd).fonts.first())
    }
}
