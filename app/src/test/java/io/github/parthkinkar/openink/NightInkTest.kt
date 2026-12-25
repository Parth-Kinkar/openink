package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.canvas.NightMode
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

    @Test fun coloursAreStoredAsPicked() {
        for (hex in listOf(0xFFE897L, 0x3B5BDBL, 0x000000L, 0x777777L)) assertEquals(argb(hex), NightMode.pickedInk(argb(hex)))
    }
}
