package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.ui.ColorValues
import io.github.parthkinkar.openink.ui.Hsv
import org.junit.Assert.*
import org.junit.Test

/** The colour picker's sums. */
class ColorValuesTest {
    @Test fun hexAndRgbSayTheSame() {
        val sky = ColorValues.rgb(0, 205, 255)
        assertEquals("#00CDFF", ColorValues.hex(sky))
        assertEquals(sky, ColorValues.fromHex("#00cdff")); assertEquals(sky, ColorValues.fromHex(" 00CDFF "))
        assertEquals(listOf(0, 205, 255), ColorValues.parts(sky))
        assertEquals("how see-through it is isn't in the number", "#00CDFF", ColorValues.hex(ColorValues.faded(sky, 20)))
    }

    @Test fun halfTypedNumbersAreNoColourYet() {
        for (t in listOf("", "#", "#12", "#12345")) assertNull(t, ColorValues.fromHex(t))
        assertEquals("#12AB", ColorValues.typedHex("12 a-b!")); assertEquals("#ABCDEF", ColorValues.typedHex("#abcdef99"))
        assertEquals("", ColorValues.typedPart("x")); assertEquals("255", ColorValues.typedPart("999")); assertEquals("7", ColorValues.typedPart("007"))
    }

    @Test fun hueThereAndBack() {
        for (r in 0..255 step 51) for (g in 0..255 step 51) for (b in 0..255 step 51) {
            val c = ColorValues.rgb(r, g, b)
            assertEquals(ColorValues.hex(c), c, ColorValues.rgb(ColorValues.hsv(c)))
        }
        assertEquals("round the wheel", ColorValues.rgb(Hsv(10f, 1f, 1f)), ColorValues.rgb(Hsv(370f, 1f, 1f)))
    }

    @Test fun theGridHasManyDifferentColours() {
        assertTrue(ColorValues.grid.all { it.size == ColorValues.GRID_COLUMNS })
        assertEquals("only the greys may repeat a colour", ColorValues.grid.flatten().size, ColorValues.grid.flatten().toSet().size)
        assertEquals(0xFFFFFFFF.toInt(), ColorValues.grid[0].first()); assertEquals(0xFF000000.toInt(), ColorValues.grid[0].last())
    }

    @Test fun theLastTenColoursAreKept() {
        var list = emptyList<Int>()
        for (i in 1..14) list = ColorValues.used(list, ColorValues.rgb(i, 0, 0))
        assertEquals(10, list.size); assertEquals(ColorValues.rgb(14, 0, 0), list.first())
        list = ColorValues.used(list, ColorValues.faded(ColorValues.rgb(8, 0, 0), 30))
        assertEquals("used again: to the front, once and solid", ColorValues.rgb(8, 0, 0), list.first()); assertEquals(10, list.toSet().size)
    }

    @Test fun opacityInPercent() {
        val teal = 0xFF12B886.toInt()
        for (p in 0..100) assertEquals(p, ColorValues.percent(ColorValues.faded(teal, p)))
        assertEquals(teal and 0xFFFFFF, ColorValues.faded(teal, 20) and 0xFFFFFF)
        // Another colour is as see-through as the one before, unless that couldn't be seen at all.
        assertEquals(20, ColorValues.percent(ColorValues.fadedLike(0xFFFF0000.toInt(), ColorValues.faded(teal, 20))))
        assertEquals(100, ColorValues.percent(ColorValues.fadedLike(0xFFFF0000.toInt(), ColorValues.faded(teal, 0))))
        assertEquals(100, ColorValues.percent(ColorValues.fadedLike(0xFFFF0000.toInt(), null)))
    }
}
