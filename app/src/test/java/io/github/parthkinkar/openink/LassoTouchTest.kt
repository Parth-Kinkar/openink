package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.canvas.LassoTouch
import io.github.parthkinkar.openink.model.Element
import io.github.parthkinkar.openink.model.ImageElement
import io.github.parthkinkar.openink.model.LinkMarkElement
import io.github.parthkinkar.openink.model.ShapeElement
import io.github.parthkinkar.openink.model.ShapeKind
import io.github.parthkinkar.openink.model.TableCell
import io.github.parthkinkar.openink.model.TableElement
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The lasso's "Select on touch". */
class LassoTouchTest {
    /** A loop with corners [left], [top], [right], [bottom]. */
    private fun touches(e: Element, left: Float, top: Float, right: Float, bottom: Float) =
        LassoTouch.touches(e, floatArrayOf(left, right, right, left), floatArrayOf(top, top, bottom, bottom), 4)

    // 80 × 40, from 60, 180 to 140, 220.
    private fun shape(kind: ShapeKind = ShapeKind.RECTANGLE, fill: Int? = null, turn: Float = 0f) = ShapeElement("s", 100f, 200f, 80f, 40f, turn, kind, 0, 2f, fill)
    private val picture = ImageElement("i", 100f, 200f, 80f, 40f, 0f, "a.png")

    @Test fun aCornerIsEnough() {
        for (e in listOf(shape(), picture)) {
            assertTrue(touches(e, 135f, 215f, 200f, 300f))
            assertTrue("all of it", touches(e, 0f, 100f, 200f, 300f))
            assertFalse("beside it", touches(e, 145f, 180f, 200f, 220f))
        }
        assertFalse("too few points", LassoTouch.touches(picture, floatArrayOf(100f, 101f), floatArrayOf(200f, 201f), 2))
    }

    @Test fun ofAShapeItsLinesCount() {
        assertFalse("inside, touching no line", touches(shape(), 90f, 195f, 110f, 205f))
        assertTrue("it's filled", touches(shape(fill = 1), 90f, 195f, 110f, 205f))
        assertFalse("in the corner of an ellipse's box", touches(shape(ShapeKind.ELLIPSE), 55f, 175f, 64f, 184f))
        assertTrue(touches(shape(ShapeKind.ELLIPSE), 55f, 195f, 65f, 205f))
        assertTrue("turned", touches(shape(turn = 90f), 95f, 235f, 105f, 260f))
        assertFalse(touches(shape(turn = 90f), 130f, 195f, 150f, 205f))
    }

    @Test fun everyKindOfShapeHasLinesToTouch() {
        for (kind in ShapeKind.entries) {
            assertTrue("around $kind", touches(shape(kind), 0f, 100f, 200f, 300f))
            assertTrue("the left half of $kind", touches(shape(kind), 0f, 100f, 100f, 300f))
            assertFalse("beside $kind", touches(shape(kind), 300f, 100f, 400f, 300f))
        }
        assertTrue("inside a filled triangle", touches(shape(ShapeKind.TRIANGLE, fill = 1), 98f, 205f, 102f, 210f))
        assertFalse("inside an empty one", touches(shape(ShapeKind.TRIANGLE), 98f, 205f, 102f, 210f))
        assertTrue("inside a filled semicircle", touches(shape(ShapeKind.SEMICIRCLE, fill = 1), 98f, 205f, 102f, 210f))
        assertFalse("in the corner of its box", touches(shape(ShapeKind.SEMICIRCLE, fill = 1), 55f, 175f, 64f, 184f))
    }

    @Test fun aLoopInsideATableIsAboutWhatIsWrittenThere() {
        val table = TableElement("t", 150f, 60f, 300f, 120f, 0f, List(3) { 1f / 3 }, List(3) { 1f / 3 }, List(9) { TableCell() })
        assertFalse(touches(table, 110f, 50f, 180f, 70f))
        assertTrue(touches(table, 280f, 50f, 320f, 70f))
        assertTrue(touches(picture, 95f, 195f, 105f, 205f))
    }

    @Test fun badgesGoWithWhatIsLinked() = assertFalse(touches(LinkMarkElement("l", 100f, 200f, 80f, 40f, 0f, "n", null, 10f), 0f, 100f, 200f, 300f))

    @Test fun inkIsTouchedWhereALineCrossesIt() {
        val xs = floatArrayOf(0f, 50f, 100f); val ys = floatArrayOf(0f, 0f, 0f)
        assertTrue(LassoTouch.crosses(xs, ys, 1f, 70f, -5f, 70f, 5f))
        assertTrue("within its width", LassoTouch.crosses(xs, ys, 2f, 70f, -5f, 70f, -1.5f))
        assertFalse(LassoTouch.crosses(xs, ys, 1f, 70f, -9f, 70f, -5f))
        assertTrue("a dot", LassoTouch.crosses(floatArrayOf(5f), floatArrayOf(5f), 1f, 0f, 5f, 10f, 5f))
    }
}
