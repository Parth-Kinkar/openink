package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.canvas.OwnFonts
import io.github.parthkinkar.openink.canvas.TextFit
import io.github.parthkinkar.openink.canvas.TextGuide
import io.github.parthkinkar.openink.canvas.TextSnap
import io.github.parthkinkar.openink.model.TextElement
import io.github.parthkinkar.openink.storage.ElementCodec
import io.github.parthkinkar.openink.storage.FontName
import io.github.parthkinkar.openink.storage.FontStore
import io.github.parthkinkar.openink.storage.FontStore.State
import io.github.parthkinkar.openink.storage.OwnFont
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

class TextBoxesTest {
    private val lines = TextGuide(first = 72f, spacing = 24f, last = 72f + 30 * 24f)
    private val grid = TextGuide(18f, 18f, 18f * 40, columnStart = 100f, columnStep = 18f)
    private val box = TextElement("t", 200f, 100f, 240f, 40f, 0f, "Hello there", 14f, 0)

    @Test fun textTakesAsManyLinesAsItNeeds() {
        assertEquals(1, TextSnap.rows(16.4f, 24f)) // 14 pt
        assertEquals(1, TextSnap.rows(28f, 24f)) // 24 pt: its accents may reach into the line above
        assertEquals(2, TextSnap.rows(33f, 24f))
        assertEquals(1, TextSnap.rows(3f, 24f))
    }

    @Test fun nearestLineStaysOnThePaper() {
        assertEquals(96f, TextSnap.line(lines, 100f), 0f)
        assertEquals(120f, TextSnap.line(lines, 109f), 0f)
        assertEquals(72f, TextSnap.line(lines, 5f), 0f)
        assertEquals(lines.last, TextSnap.line(lines, 5000f), 0f)
    }

    @Test fun columnsOnlyOnGridAndDots() {
        assertEquals(118f, TextSnap.column(grid, 115f), 0f)
        assertEquals(115f, TextSnap.column(lines, 115f), 0f)
    }

    @Test fun onlyUprightTextSnaps() {
        assertTrue(TextSnap.upright(0f))
        assertTrue(TextSnap.upright(360f))
        assertTrue(TextSnap.upright(-0.2f))
        assertFalse(TextSnap.upright(180f))
        assertFalse(TextSnap.upright(12f))
    }

    @Test fun pulledLeftSideStopsAtAColumn() {
        // Right side at 320: the text (4 pt inside) starts at 118 or 136, not between.
        assertEquals(320f - 114f, TextFit.onColumn(box.copy(snap = true), -1, 320f - 116f, grid), 0.001f)
        assertEquals(204f, TextFit.onColumn(box, -1, 204f, grid), 0f)
        assertEquals(204f, TextFit.onColumn(box.copy(snap = true), 1, 204f, grid), 0f)
    }

    @Test fun boxWithoutSnapIsLeftAlone() = assertEquals(box, TextFit.snapped(box, lines))

    @Test fun spacingIsSavedAndMissingMeansTheFontsOwn() {
        val e = box.copy(font = OwnFonts.key("ab"), lineSpacing = 1.5f, wordSpacing = 0.25f, letterSpacing = -0.05f, snap = true, lineHeight = 48f)
        assertEquals(e, back(e))
        val plain = ElementCodec.encode(listOf(box))
        for (key in listOf("lineSpacing", "wordSpacing", "letterSpacing", "snap", "lineHeight")) assertFalse(key in plain)
        assertEquals(box, back(box))
    }

    private fun back(e: TextElement) = ElementCodec.decode(ElementCodec.encode(listOf(e))).single()

    @Test fun scalingTheBoxScalesItsLines() {
        val e = box.copy(lineHeight = 24f).placed(0f, 0f, 480f, 80f, 0f) as TextElement
        assertEquals(48f, e.lineHeight, 0f)
        assertEquals(28f, e.fontSize, 0f)
    }

    // ---- Own fonts ----

    private fun id(c: Char) = c.toString().repeat(32)
    private val lora = OwnFont(id('a'), "Lora", 10)
    private val karla = OwnFont(id('b'), "Karla", 20)

    @Test fun fontListSurvivesSaving() {
        val s = State(listOf(lora, karla), mapOf(id('c') to 5L))
        assertEquals(s, FontStore.parse(JSONObject(FontStore.toJson(s).toString())))
        val bad = FontStore.toJson(s).also { it.getJSONArray("fonts").getJSONObject(0).put("id", "../../library") }
        assertEquals(listOf(karla), FontStore.parse(bad).fonts)
    }

    @Test fun fontListsMergeBothWays() {
        val here = State(listOf(lora), rev = 3)
        val there = State(listOf(karla, lora.copy(addedAt = 15)))
        for ((x, y) in listOf(here to there, there to here)) assertEquals(listOf(lora.copy(addedAt = 15), karla), FontStore.merged(x, y).fonts)
        assertEquals(3, FontStore.merged(here, there).rev)
    }

    @Test fun deletedFontComesBackOnlyWhenAddedAgain() {
        val deleted = State(emptyList(), mapOf(lora.id to 50L))
        assertTrue(FontStore.merged(deleted, State(listOf(lora))).fonts.isEmpty())
        val again = FontStore.merged(deleted, State(listOf(lora.copy(addedAt = 60))))
        assertEquals(1, again.fonts.size)
        assertTrue(again.deleted.isEmpty())
        assertEquals(again, FontStore.merged(again, again))
    }

    /** A file with just a name table: (platform, language, name id, text). */
    private fun font(vararg names: List<Any>): ByteArray {
        val strings = ByteArrayOutputStream()
        val table = ByteArrayOutputStream()
        DataOutputStream(table).apply {
            writeShort(0); writeShort(names.size); writeShort(6 + 12 * names.size)
            for ((platform, language, nameId, text) in names) {
                val b = (text as String).toByteArray(if (platform == 1) Charsets.ISO_8859_1 else Charsets.UTF_16BE)
                writeShort(platform as Int); writeShort(1); writeShort(language as Int); writeShort(nameId as Int); writeShort(b.size); writeShort(strings.size())
                strings.write(b)
            }
            write(strings.toByteArray())
        }
        return ByteArrayOutputStream().also { out ->
            DataOutputStream(out).apply {
                writeInt(0x00010000); writeShort(1); writeShort(0); writeShort(0); writeShort(0)
                writeBytes("name"); writeInt(0); writeInt(28); writeInt(table.size())
                write(table.toByteArray())
            }
        }.toByteArray()
    }

    @Test fun fontNameIsReadInEnglish() {
        assertEquals("Lora Bold", FontName.of(font(listOf(1, 0, 4, "Old"), listOf(3, 0x407, 4, "Lora Fett"), listOf(3, 0x409, 1, "Lora"), listOf(3, 0x409, 4, "Lora Bold"))))
        assertEquals("Lora", FontName.of(font(listOf(3, 0x409, 1, "Lora"))))
        assertEquals("Mac", FontName.of(font(listOf(1, 0, 4, "Mac"))))
        assertNull(FontName.of(font()))
        assertNull(FontName.of("not a font at all".toByteArray()))
        assertNull(FontName.of(ByteArray(0)))
    }

    @Test fun onlyFontFilesAreFonts() {
        assertTrue(FontName.isFont(font()))
        assertTrue(FontName.isFont("OTTO....".toByteArray()))
        assertFalse(FontName.isFont("%PDF-1.7".toByteArray()))
        assertFalse(FontName.isFont("wOFF".toByteArray()))
        assertFalse(FontName.isFont(ByteArray(0)))
    }
}
