package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.ui.PictureLook
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Library pictures that need an edge to be seen on the panel. */
class PictureLookTest {
    private val darkPanel = 0xFF1A1B1F.toInt()
    private val lightPanel = 0xFFE9EAF0.toInt()
    private val black = 0xFF000000.toInt()
    private val white = 0xFFF1F3F5.toInt()
    private val yellow = 0xFFFFD43B.toInt()
    private val blue = 0xFF1F4FD0.toInt()

    /** A box of [side] pixels with an outline of [line], in the middle of 20 by 20. */
    private fun box(line: Int, fill: Int, side: Int = 12): IntArray {
        val from = (20 - side) / 2
        val inside = from until from + side
        return IntArray(400) { i ->
            val x = i % 20; val y = i / 20
            if (x !in inside || y !in inside) 0 else if (x == inside.first || x == inside.last || y == inside.first || y == inside.last) line else fill
        }
    }

    private fun lost(p: IntArray, back: Int) = PictureLook.isLost(p, 20, back)

    @Test fun inkLikeThePanel() {
        assertTrue(lost(box(black, 0), darkPanel)); assertFalse(lost(box(black, 0), lightPanel))
        assertTrue(lost(box(white, 0), lightPanel)); assertFalse(lost(box(white, 0), darkPanel))
        assertFalse("another colour, as bright", lost(box(yellow, 0), lightPanel))
    }

    @Test fun onlyTheOuterEdgeCounts() {
        assertFalse("a pale box with a blue line", lost(box(blue, white), lightPanel))
        assertTrue("without one", lost(box(white, white), lightPanel))
        assertFalse("dark inside a bright line", lost(box(yellow, black), darkPanel))
    }

    @Test fun darkWritingTurnsLight() {
        val p = box(black, 0)
        assertTrue(PictureLook.lighten(p)); assertEquals(0xFFF0F0F0.toInt(), p.first { it != 0 }); assertFalse(lost(p, darkPanel))
        for (other in listOf(box(blue, 0), box(black, yellow), box(black, black, 20), IntArray(400))) { val same = other.copyOf(); assertFalse(PictureLook.lighten(other)); assertArrayEquals(same, other) }
    }

    @Test fun aColouredSpotInDarkWritingStays() {
        val p = box(black, 0, 18).also { it[210] = blue; it[211] = white }
        assertTrue(PictureLook.lighten(p)); assertEquals(blue, p[210]); assertEquals(white, p[211]); assertEquals(0xFFF0F0F0.toInt(), p[21])
    }

    @Test fun photosAndEmptyPicturesNeedNothing() {
        assertFalse(lost(box(black, black, 20), darkPanel)); assertFalse(lost(IntArray(400), darkPanel)); assertFalse(PictureLook.isLost(IntArray(0), 0, darkPanel))
    }
}
