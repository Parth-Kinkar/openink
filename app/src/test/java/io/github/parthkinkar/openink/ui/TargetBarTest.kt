package io.github.parthkinkar.openink.ui

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.parthkinkar.openink.model.TargetType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TargetBarTest {
    private val all = TargetType.entries.size

    // The labels' widths at the usual font size.
    private val lasso = barLength(buttons = 4, dividers = 4, listOf(56.dp + 58.dp + 61.dp, 44.dp + 34.dp))
    private val eraser = barLength(buttons = 6, dividers = 4, listOf(56.dp + 39.dp + 81.dp))
    private val uprightLasso = barLength(buttons = 4, dividers = 4, listOf(60.dp, 32.dp))
    private val uprightEraser = barLength(buttons = 6, dividers = 4, listOf(60.dp))

    /** What the toolbar's place at the top leaves on a narrow screen, between the two folded clusters. */
    private fun roomAtTop(screen: Dp) = screen - 12.dp - 103.dp - 56.dp - 24.dp

    private fun icons(room: Dp, taken: Dp) = kindsInBar(placesInBar(room, taken))

    /** With the kinds' icons and, if some are left over, the button for those. */
    private fun withKinds(taken: Dp, icons: Int) = taken + 36.dp * (if (icons < all) icons + 1 else icons)

    @Test fun lengthCountsEveryPiece() {
        assertEquals(12.dp, barLength(buttons = 0, dividers = 0, emptyList()))
        assertEquals((8 + 32 + 4 + 3 + 4 + 50 + 8).dp, barLength(buttons = 1, dividers = 1, listOf(50.dp)))
    }

    @Test fun portraitTabletShowsTheCommonKinds() {
        assertEquals(3, icons(roomAtTop(800.dp), lasso))
        assertEquals(3, icons(roomAtTop(800.dp), eraser))
        // A toolbar at the bottom has the whole width.
        assertEquals(all, icons(788.dp, lasso))
        assertEquals(all, icons(788.dp, eraser))
    }

    @Test fun narrowScreensShowOnlyTheButton() {
        for (screen in listOf(400.dp, 411.dp, 640.dp)) for (bar in listOf(lasso, eraser)) assertEquals(0, icons(roomAtTop(screen), bar))
    }

    @Test fun uprightBarShowsThemAllOnATablet() {
        assertEquals(all, icons(690.dp, uprightLasso))
        assertEquals(all, icons(690.dp, uprightEraser))
        assertEquals(0, icons(320.dp, uprightLasso))
        assertEquals(0, icons(320.dp, uprightEraser))
    }

    @Test fun lastPlaceIsForTheButtonUnlessAllFit() {
        assertEquals(0, kindsInBar(0))
        assertEquals(0, kindsInBar(1))
        assertEquals(1, kindsInBar(2))
        assertEquals(all - 2, kindsInBar(all - 1))
        assertEquals(all, kindsInBar(all))
        assertEquals(all, kindsInBar(all + 5))
    }

    @Test fun labelsStayFullWhileTheButtonFits() {
        val exact = lasso + 36.dp + 4.dp
        assertEquals(1, placesInBar(exact, lasso))
        assertEquals(0, placesInBar(exact - 1.dp, lasso))
        // Half of a landscape tablet: both bars need the short ones.
        assertEquals(0, placesInBar(roomAtTop(640.dp), lasso))
        assertEquals(0, placesInBar(roomAtTop(640.dp), eraser))
    }

    @Test fun iconsNeverMakeTheBarTooLong() {
        for (bar in listOf(lasso, eraser, uprightLasso, uprightEraser)) {
            var before = 0
            for (room in 0..1400) {
                val icons = icons(room.dp, bar)
                assertTrue("$room", placesInBar(room.dp, bar) == 0 || withKinds(bar, icons) <= room.dp)
                assertTrue("$room", icons in before..all)
                before = icons
            }
            assertEquals(all, before)
        }
    }

    @Test fun menuHoldsItsButtonsInOneRowOnAnyScreen() {
        // Screens from 160 to 640 dpi; at 420 every gap is rounded up.
        for (dpi in 160..640 step 20) with(Density(dpi / 160f)) {
            for (buttons in 1..all) {
                val row = 32.dp.roundToPx() * buttons + 4.dp.roundToPx() * (buttons - 1)
                assertTrue("$buttons at $dpi dpi", row <= menuWidth(buttons).roundToPx() - 2 * 8.dp.roundToPx())
            }
        }
        assertTrue(menuWidth(all) < 400.dp)
    }

    @Test fun shortLabelsMakeUpForTheButton() {
        val shortLasso = barLength(buttons = 4, dividers = 4, listOf(56.dp + 28.dp + 28.dp, 44.dp + 34.dp))
        val shortEraser = barLength(buttons = 6, dividers = 4, listOf(56.dp + 25.dp + 39.dp))
        // Without the kinds there is one divider less.
        assertTrue(withKinds(shortLasso, 0) < lasso - 7.dp)
        assertTrue(withKinds(shortEraser, 0) < eraser - 7.dp)
        assertTrue(withKinds(shortLasso, 0) <= roomAtTop(640.dp))
        assertTrue(withKinds(shortEraser, 0) <= roomAtTop(640.dp))
    }
}
