package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.canvas.NightMode
import io.github.parthkinkar.openink.model.PageStyle
import io.github.parthkinkar.openink.ui.InksOnDark
import org.junit.Assert.assertEquals
import org.junit.Test

/** Ink picked in night mode is shown as picked, and stays visible on white paper when it's a grey. */
class NightInkTest {
    private fun argb(hex: Long) = (0xFF000000 or hex).toInt()

    @Test fun readableColoursKeepTheirExactColour() {
        for (hex in listOf(0xFFE897L, 0xFFFF00L, 0xFF0000L, 0x00FF00L, 0xF59F00L, 0x2F9E44L)) assertEquals(argb(hex), NightMode.ink(argb(hex)))
    }

    @Test fun highlighterAlphaDoesNotMatter() {
        assertEquals(0x60FFE897, NightMode.ink(0x60FFE897))
    }

    /** Pure black night mode looks like a notebook with black paper. */
    @Test fun blackNightLooksLikeBlackPaper() {
        val light = listOf(0x1B1B1FL, 0x3B5BDBL, 0xE03131L, 0x2F9E44L, 0xF59F00L, 0x9C36B5L)
        val dark = listOf(0xF1F3F5L, 0x74C0FCL, 0xFF8787L, 0x69DB7CL, 0xFFD43BL, 0xDA77F2L)
        NightMode.blackInks = InksOnDark
        for (hex in listOf(0xF59F00L, 0x2F9E44L)) assertEquals("only in black", argb(hex), NightMode.ink(argb(hex)))
        val note = NightMode.fill(argb(0xFFE08AL))
        NightMode.blackPaper = true
        try {
            for ((a, b) in light.zip(dark)) assertEquals(argb(b), NightMode.ink(argb(a)))
            assertEquals("a highlighter's", 0x60FFD43B, NightMode.ink(0x60F59F00))
            assertEquals("another readable colour", argb(0xFFE897), NightMode.ink(argb(0xFFE897)))
            assertEquals("black ink", argb(0xF1F3F5), NightMode.ink(argb(0)))
            assertEquals("fills stay dimmed", note, NightMode.fill(argb(0xFFE08AL)))
            val paper = NightMode.onBlack(PageStyle())
            assertEquals(argb(0), paper.paperArgb); assertEquals("its own dots", 0, paper.lineArgb)
        } finally { NightMode.blackPaper = false; NightMode.blackInks = emptyMap() }
    }

    @Test fun coloursAreStoredAsPicked() {
        for (hex in listOf(0xFFE897L, 0x3B5BDBL, 0x000000L, 0x777777L)) assertEquals(argb(hex), NightMode.pickedInk(argb(hex)))
    }
}
