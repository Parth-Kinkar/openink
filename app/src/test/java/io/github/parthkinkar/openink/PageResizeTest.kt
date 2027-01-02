package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.canvas.PageResize
import io.github.parthkinkar.openink.canvas.PageResizeContent
import io.github.parthkinkar.openink.model.*
import org.junit.Assert.*
import org.junit.Test

class PageResizeTest {
    @Test fun eligibilityOnlyBasicOrdinaryPages() {
        val basic = setOf(PageTemplate.BLANK,PageTemplate.RULED,PageTemplate.GRID,PageTemplate.DOTTED)
        PageTemplate.entries.forEach { template ->
            val page = Page("p",PageStyle(template=template))
            assertEquals(template in basic, PageResize.eligible(page))
            assertFalse(PageResize.eligible(page.copy(pdf=PdfBackground("a.pdf",0))))
            assertFalse(PageResize.eligible(page.copy(style=page.style.copy(own="template"))))
            assertFalse(PageResize.eligible(page.copy(source=PageSource("other","p",1))))
        }
    }
    @Test fun snapOriginsButNotTrailingEdges() {
        for (template in listOf(PageTemplate.RULED,PageTemplate.GRID,PageTemplate.DOTTED)) for (density in 1..10) {
            val style = PageStyle(template=template,density=density)
            val step = PageResize.patternStep(style,false)!!
            val plan = PageResize.plan(style,step*1.1f,step*1.1f,7f,3f)
            assertTrue(plan.valid)
            assertEquals(step*2f,plan.top,0.001f)
            assertEquals(if(template==PageTemplate.RULED) step*1.1f else step*2f,plan.left,0.001f)
            assertEquals(7f,plan.right,0f)
            assertEquals(3f,plan.bottom,0f)
            val shrink = PageResize.plan(style,0f,-step*1.1f,0f,0f)
            assertEquals(-step,shrink.top,0.001f)
        }
    }
    @Test fun exactFloatWholeStepsNeverGainAnExtraLineAtAnyDensity() {
        for (template in listOf(PageTemplate.RULED,PageTemplate.GRID,PageTemplate.DOTTED)) for (density in 1..10) {
            val style = PageStyle(template=template,density=density)
            for (horizontal in listOf(false,true)) {
                val step = PageResize.patternStep(style,horizontal) ?: continue
                val cap = kotlin.math.ceil(PageResize.MAX_SIDE.toDouble()/step).toInt()
                for (count in -cap..cap) {
                    val delta = count * step
                    val plan = PageResize.plan(style,if (horizontal) delta else 0f,if(horizontal) 0f else delta,0f,0f)
                    assertEquals("$template density $density count $count",delta,if(horizontal) plan.left else plan.top,0f)
                }
                // The next representable Float above a genuine multiple is NOT that multiple.
                val exact = 7 * step
                val slightlyMore = Math.nextUp(exact)
                val growth = PageResize.plan(style,0f,slightlyMore,0f,0f)
                if (!horizontal) assertEquals(8 * step,growth.top,0f)
            }
        }
    }
    @Test fun sizeAndAppearanceRemainInExistingCustomFormat() {
        val initial=PageStyle(template=PageTemplate.GRID,density=8,lineWidth=9,paperArgb=123,lineArgb=321)
        val plan=PageResize.plan(initial,0f,0f,PageResize.MAX_SIDE-initial.width,PageResize.MAX_SIDE-initial.height)
        assertTrue(plan.valid)
        val style=plan.styleOf(initial)
        assertEquals(PaperSize.CUSTOM,style.size)
        assertEquals(PageResize.MAX_SIDE,style.width,0.001f)
        assertEquals(PageResize.MAX_SIDE,style.height,0.001f)
        assertEquals(initial,style.onSizeOf(initial))
        assertFalse(PageResize.plan(style,0f,0f,1f,0f).valid)
        assertFalse(PageResize.plan(initial,0f,0f,-initial.width,0f).valid)
        assertFalse(PageResize.plan(initial,0f,Float.NaN,0f,0f).valid)
        assertFalse(PageResize.plan(initial,0f,0f,Float.POSITIVE_INFINITY,0f).valid)
    }
    @Test fun shrinkBlocksContentOnAnyCutEdgeButExpansionNeverScales() {
        val style=PageStyle()
        val b=PageResize.Bounds(20f,40f,550f,800f)
        assertTrue(PageResize.plan(style,-20f,-40f,-45f,-42f,b).valid)
        assertFalse(PageResize.plan(style,-21f,0f,0f,0f,b).valid)
        assertFalse(PageResize.plan(style,0f,-41f,0f,0f,b).valid)
        assertFalse(PageResize.plan(style,0f,0f,-46f,0f,b).valid)
        assertFalse(PageResize.plan(style,0f,0f,0f,-43f,b).valid)
        assertTrue(PageResize.plan(style,50f,60f,0f,0f,PageResize.Bounds(-5f,0f,550f,800f)).valid)
        assertFalse(PageResize.plan(style,-1f,0f,0f,0f,PageResize.Bounds(-5f,0f,550f,800f)).valid)
        assertFalse(PageResize.plan(style,-1f,0f,0f,0f,PageResize.Bounds(Float.NaN,0f,1f,1f)).valid)
    }
    @Test fun resizeUndoPreservesUnrelatedBookmarkFieldsWithoutAcceptingChangedGeometry() {
        val initial = Page("page",PageStyle())
        val enlarged = initial.copy(style=PageResize.plan(initial.style,0f,24f,40f,0f).styleOf(initial.style),topOffset=24f)
        val bookmarked = enlarged.copy(bookmarked=true,bookmarkName="Keep this",bookmarkedAt=42L)
        assertTrue(PageResize.sameGeometry(bookmarked,enlarged))
        val undone = PageResize.restoreStyle(bookmarked,initial)
        assertEquals(initial.style,undone.style)
        assertEquals(0f,undone.topOffset,0f)
        assertTrue(undone.bookmarked)
        assertEquals("Keep this",undone.bookmarkName)
        assertEquals(42L,undone.bookmarkedAt)
        val redone = PageResize.restoreStyle(undone,enlarged)
        assertEquals(bookmarked,redone)
        assertEquals(24f,redone.topOffset,0f)
        assertFalse(PageResize.sameGeometry(bookmarked,enlarged.copy(topOffset=12f)))
        assertFalse(PageResize.sameGeometry(bookmarked,enlarged.copy(id="other")))
        assertFalse(PageResize.sameGeometry(bookmarked,enlarged.copy(style=initial.style)))
        assertFalse(PageResize.sameGeometry(bookmarked,enlarged.copy(pdf=PdfBackground("a.pdf",0))))
        assertFalse(PageResize.sameGeometry(bookmarked,enlarged.copy(source=PageSource("notebook","other",1))))
    }

    @Test fun ruledShrinkCannotRemoveTheFirstOrLastGuideNearWriting() {
        val ruled = PageStyle(template=PageTemplate.RULED)
        val first = PageResize.Bounds(30f,65f,100f,75f) // first rule = 72
        assertFalse(PageResize.plan(ruled,0f,-24f,0f,0f,first).valid)
        val second = PageResize.Bounds(30f,89f,100f,99f) // second rule = 96
        assertTrue(PageResize.plan(ruled,0f,-24f,0f,0f,second).valid)
        val last = PageResize.Bounds(30f,810f,100f,818f) // last rule = 816
        assertFalse(PageResize.plan(ruled,0f,0f,0f,-24f,last).valid)
        val earlier = PageResize.Bounds(30f,786f,100f,794f) // previous rule = 792
        assertTrue(PageResize.plan(ruled,0f,0f,0f,-24f,earlier).valid)
        assertTrue(PageResize.plan(ruled,0f,-24f,0f,-24f).valid) // empty page
        assertTrue(PageResize.plan(ruled,0f,24f,0f,0f,first).valid)
    }

    @Test fun gridAndDotsCannotRemoveFirstGuideOrLastGuideAtThePageBoundary() {
        for(template in listOf(PageTemplate.GRID,PageTemplate.DOTTED)) {
            val style = PageStyle(template=template)
            // An exact edge stroke/object can move to 0 geometrically, but the first
            // guide of the new page starts one step in, not at the origin.
            val atFirst = PageResize.Bounds(18f,18f,22f,22f)
            assertFalse(PageResize.plan(style,-18f,0f,0f,0f,atFirst).valid)
            assertFalse(PageResize.plan(style,0f,-18f,0f,0f,atFirst).valid)
            val atSecond = PageResize.Bounds(36f,36f,40f,40f)
            assertTrue(PageResize.plan(style,-18f,-18f,0f,0f,atSecond).valid)
            val atLast = PageResize.Bounds(594f,810f,594f,810f) // last horizontal column = 594
            // Grid lines omit a guide exactly on the ending edge; dots include that point.
            assertEquals(template == PageTemplate.DOTTED, PageResize.plan(style,0f,0f,-1f,0f,atLast).valid)
        }
    }
    @Test fun removedMarginViewportClampsOnTheSamePageButExistingOutsidePaperPositionsDoNot() {
        assertEquals(0f,PageResize.shiftedViewCoordinate(10f,-24f,842f,818f),0f)
        assertEquals(818f,PageResize.shiftedViewCoordinate(837f,0f,842f,818f),0f)
        assertEquals(150f,PageResize.shiftedViewCoordinate(126f,24f,842f,866f),0f)
        assertEquals(-34f,PageResize.shiftedViewCoordinate(-10f,-24f,595f,571f),0f)
        assertEquals(828f,PageResize.shiftedViewCoordinate(852f,-24f,842f,818f),0f)
        // Stored raw offset can still reverse exactly even when the live presented view clamps.
        val signed = 10f - 24f
        assertEquals(10f,signed + 24f,0f)
    }

    @Test fun translationPreservesObjectIdGeometryStyleLayerAndLock() {
        val original = listOf(
            ImageElement("i",11f,17f,70f,60f,23f,"asset.png",borderWidth=3f,layerId="hidden",locked=true),
            TextElement("x",10f,20f,90f,85f,45f,"Hello",17f,123,lineHeight=24f,layerId="hidden",locked=true),
            ShapeElement("s",11f,17f,70f,60f,23f,ShapeKind.RECTANGLE,123,3f,null, points=listOf(0f,1f),layerId="hidden",locked=true),
            TapeElement("t",11f,17f,70f,60f,23f,123,TapePattern.STRIPES,layerId="hidden",locked=true),
            StickyElement("n",11f,17f,70f,60f,23f,"Text",12f,123,456, folded=true, openWidth=150f,openHeight=140f,layerId="hidden",locked=true),
            TableElement("tab",11f,17f,70f,60f,23f,listOf(1f),listOf(1f),listOf(TableCell(text="Cell",fontSize=18f)),layerId="hidden",locked=true),
            PdfPageElement("pdf",11f,17f,70f,60f,23f,"asset.pdf",0,layerId="hidden",locked=true),
            TaskMarkElement("task",11f,17f,70f,60f,23f,"task-id",12f,layerId="hidden",locked=true),
            LinkMarkElement("link",11f,17f,70f,60f,23f,"notebook","page",12f,targetY=99f,layerId="hidden",locked=true),
        )
        for(e in original) {
            val moved=PageResizeContent.translate(e,24f,48f)
            assertEquals(e.cx+24f,moved.cx,0f)
            assertEquals(e.cy+48f,moved.cy,0f)
            assertEquals(e,PageResizeContent.translate(moved,-24f,-48f))
        }
    }

    /** Equal but not the same, like two strokes drawn over each other. */
    private class Mark(val name: String) { override fun equals(other: Any?) = other is Mark; override fun hashCode() = 1 }

    @Test fun undoFindsTheVeryOnesFromBeforeInAnyOrder() {
        val old = listOf(Mark("a"), Mark("b"), Mark("c"))
        val new = listOf(Mark("A"), Mark("B"), Mark("C"))
        val pairs = io.github.parthkinkar.openink.canvas.ResizePairs(old.zip(new))
        // Deleting A and undoing that put it back at the end.
        val back = listOf(new[1], new[2], new[0]).map { pairs.other(it, back = true) }
        assertEquals(listOf("b", "c", "a"), back.map { it?.name })
        assertTrue(back[2] === old[0])
        assertTrue(pairs.other(old[0], back = false) === new[0])
        // What came later isn't known: it's moved instead.
        assertEquals(null, pairs.other(Mark("later"), back = true))
    }
}
