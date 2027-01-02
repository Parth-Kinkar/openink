package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.canvas.PictureGrid
import io.github.parthkinkar.openink.canvas.PictureGrid.Size
import io.github.parthkinkar.openink.model.LinkBox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PictureGridTest {
    private val area = LinkBox(20f, 100f, 575f, 700f)
    private val LinkBox.w get() = right - left
    private val LinkBox.h get() = bottom - top

    private fun check(sizes: List<Size>, area: LinkBox) {
        val places = PictureGrid.places(sizes, area)
        assertEquals(sizes.size, places.size)
        places.forEachIndexed { i, p ->
            assertTrue("$p outside $area", p.left >= area.left - 0.1f && p.top >= area.top - 0.1f && p.right <= area.right + 0.1f && p.bottom <= area.bottom + 0.1f)
            assertTrue(p.w > 0f && p.h > 0f)
            assertEquals("keeps its shape", sizes[i].aspect, p.w / p.h, sizes[i].aspect * 0.01f)
            for (j in 0 until i) assertTrue("$i on $j", !p.meets(places[j]))
            if (i > 0) assertTrue("reading order", p.top > places[i - 1].top || p.left > places[i - 1].left)
        }
    }

    @Test fun everyNumberOfPicturesFitsWithoutOverlapping() {
        val shapes = listOf(Size(1200f, 900f), Size(900f, 1200f), Size(1200f, 300f), Size(540f, 1200f), Size(100f, 100f))
        for (n in 1..20) {
            check(List(n) { shapes[0] }, area)
            check(List(n) { shapes[it % shapes.size] }, area)
            check(List(n) { shapes[it % shapes.size] }, LinkBox(-900f, -50f, 900f, 300f)) // a canvas, wide
            check(List(n) { shapes[it % shapes.size] }, LinkBox(0f, 0f, 40f, 25f)) // zoomed in
        }
    }

    @Test fun fourPhotosAreTwoByTwo() {
        val p = PictureGrid.places(List(4) { Size(1200f, 900f) }, area)
        assertEquals(p[0].top, p[1].top, 0.01f)
        assertEquals(p[0].left, p[2].left, 0.01f)
        assertTrue(p[2].top > p[0].bottom)
        assertEquals((area.left + area.right) / 2, (p[0].left + p[1].right) / 2, 0.1f)
        assertEquals((area.top + area.bottom) / 2, (p[0].top + p[2].bottom) / 2, 0.1f)
    }

    @Test fun smallPicturesAreNotBlownUp() {
        PictureGrid.places(List(3) { Size(40f, 30f) }, area).forEach { assertEquals(30f, it.h, 0.01f) }
    }

    @Test fun aPageOfItsOwn() {
        val wide = PictureGrid.onPage(Size(1200f, 900f), 595f, 842f)
        assertEquals(595f - 48f, wide.w, 0.01f)
        assertEquals(24f, wide.top, 0.01f)
        assertEquals(wide.w * 0.75f, wide.h, 0.1f)
        val tall = PictureGrid.onPage(Size(500f, 1200f), 595f, 842f)
        assertEquals(842f - 48f, tall.h, 0.1f)
        assertEquals(595f / 2, (tall.left + tall.right) / 2, 0.01f)
    }
}
