package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.ui.hoverPreviewWidth
import io.github.parthkinkar.openink.ui.previewPlacement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StylusPreviewPlacementTest {
    @Test fun landscapeUsesOppositeSide() {
        val leftPen = previewPlacement(1280f, 800f, 100f, 50f)
        val rightPen = previewPlacement(1280f, 800f, 1200f, 700f)
        assertTrue(leftPen.x > 640f)
        assertTrue(rightPen.x + rightPen.width < 640f)
    }

    @Test fun portraitUsesOppositeHalf() {
        val topPen = previewPlacement(640f, 1000f, 100f, 20f)
        val bottomPen = previewPlacement(640f, 1000f, 620f, 980f)
        assertTrue(topPen.y > 500f)
        assertTrue(bottomPen.y + bottomPen.height < 500f)
    }

    @Test fun previewAlwaysFits() {
        for ((w, h) in listOf(1280f to 800f, 360f to 720f, 320f to 320f, 10f to 10f)) {
            for (x in listOf(0f, w / 2, w)) for (y in listOf(0f, h / 2, h)) {
                val p = previewPlacement(w, h, x, y)
                assertTrue(p.x >= 0 && p.y >= 0)
                assertTrue(p.x + p.width <= w)
                assertTrue(p.y + p.height <= h)
            }
        }
    }

    @Test fun bitmapSizeIsBounded() {
        assertEquals(1000, hoverPreviewWidth(1000f, 500f))
        assertEquals(700, hoverPreviewWidth(500f, 1000f))
        assertEquals(989, hoverPreviewWidth(595f, 842f)) // normal portrait
        assertTrue(hoverPreviewWidth(500f, 1000f) * 2 <= 1400)
        assertEquals(0, hoverPreviewWidth(1f, 100000f))
        assertEquals(0, hoverPreviewWidth(Float.NaN, 100f))
    }
}
