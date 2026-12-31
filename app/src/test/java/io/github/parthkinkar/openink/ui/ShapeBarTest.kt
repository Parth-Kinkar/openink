package io.github.parthkinkar.openink.ui

import androidx.compose.ui.unit.dp
import io.github.parthkinkar.openink.model.ShapeKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which shapes and how many colours are in the shape tool's bar. */
class ShapeBarTest {
    @Test fun aPortraitTabletDropsJustEnoughColours() {
        assertEquals(6, coloursInShapeBar(605.dp, shapes = 4))
        assertEquals(5, coloursInShapeBar(605.dp, shapes = 5))
    }

    @Test fun aWideBarShowsTheWholePalette() {
        assertTrue(coloursInShapeBar(702.dp, shapes = 5) >= 6)
    }

    @Test fun aPhoneKeepsAFewColours() {
        assertEquals(3, coloursInShapeBar(216.dp, shapes = 5))
    }

    @Test fun theLastOtherShapeStaysWhenAUsualOneIsPicked() {
        val star = recentShape(ShapeKind.STAR, before = null)
        assertEquals(ShapeKind.STAR, star)
        assertEquals(ShapeKind.STAR, recentShape(ShapeKind.LINE, before = star))
        assertEquals(ShapeKind.HEART, recentShape(ShapeKind.HEART, before = star))
        assertEquals(QuickShapes + ShapeKind.STAR, shapesInBar(star))
    }

    @Test fun onlyTheUsualShapesShowUntilAnotherIsPicked() {
        assertNull(recentShape(ShapeKind.ARROW, before = null))
        assertEquals(QuickShapes, shapesInBar(null))
    }
}
