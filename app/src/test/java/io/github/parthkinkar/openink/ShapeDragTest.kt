package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.canvas.Aim
import io.github.parthkinkar.openink.canvas.ShapeDrag
import io.github.parthkinkar.openink.canvas.ShapeHandles
import io.github.parthkinkar.openink.canvas.ShapePoint
import io.github.parthkinkar.openink.canvas.SnapEngine
import io.github.parthkinkar.openink.model.ShapeElement
import io.github.parthkinkar.openink.model.ShapeKind
import org.junit.Assert.*
import org.junit.Test

class ShapeDragTest {
    private val grab = 8f
    private fun shape(kind: ShapeKind, w: Float = 100f, h: Float = 60f) = ShapeElement("s", 200f, 200f, w, h, 0f, kind, 0xFF000000.toInt(), 2f, null)
    private fun dot(e: ShapeElement, id: Int) = (ShapeHandles.of(e, grab) + ShapeHandles.box(e)).first { it.id == id }
    private fun pull(e: ShapeElement, id: Int, dx: Float, dy: Float, vararg targets: ShapePoint) = ShapeDrag(e, dot(e, id), targets.toList(), grab).by(dx, dy, 4f)

    @Test fun movingLinesUpWithOthers() {
        // Another box's left side is at 160; this one's left side comes to 162.
        val now = ShapeDrag(shape(ShapeKind.ELLIPSE), null, SnapEngine.ofBox(160f, 400f, 300f, 500f), grab).by(12f, 40f, 4f)
        assertEquals(210f, now.shape.cx, 0.01f); assertEquals(240f, now.shape.cy, 0.01f)
        assertEquals(1, now.aimed.guides.size)
        val far = ShapeDrag(shape(ShapeKind.ELLIPSE), null, SnapEngine.ofBox(160f, 400f, 300f, 500f), grab).by(20f, 40f, 4f)
        assertEquals(220f, far.shape.cx, 0.01f); assertTrue(far.aimed.guides.isEmpty())
    }

    @Test fun cornersBecomeSquareOrLineUp() {
        val r = shape(ShapeKind.RECTANGLE) // from 150,170 to 250,230
        val square = pull(r, ShapeHandles.TOP_LEFT + cornerIndex(r, 250f, 230f), 0f, 38f)
        assertTrue(square.aimed.square); assertEquals(square.shape.width, square.shape.height, 0.01f)
        assertFalse(pull(r, ShapeHandles.TOP_LEFT + cornerIndex(r, 250f, 230f), 0f, 20f).aimed.square)
        val aligned = pull(r, ShapeHandles.TOP_LEFT + cornerIndex(r, 250f, 230f), 0f, 20f, ShapePoint(400f, 252f))
        assertEquals(252f, aligned.shape.cy + aligned.shape.height / 2, 0.01f); assertEquals(1, aligned.aimed.guides.size)
        assertEquals("the other corner stays", 170f, aligned.shape.cy - aligned.shape.height / 2, 0.01f)
    }

    private fun cornerIndex(e: ShapeElement, x: Float, y: Float) = ShapeHandles.box(e).minBy { kotlin.math.hypot(it.x - x, it.y - y) }.id - ShapeHandles.TOP_LEFT

    @Test fun oneSideCanBecomeAsLongAsTheOther() {
        val r = shape(ShapeKind.ELLIPSE)
        val bottom = ShapeHandles.box(r).minBy { kotlin.math.hypot(it.x - 200f, it.y - 230f) }
        val now = ShapeDrag(r, bottom, emptyList(), grab).by(3f, 38f, 4f)
        assertTrue(now.aimed.square); assertEquals(100f, now.shape.height, 0.01f); assertEquals(100f, now.shape.width, 0.01f)
        assertEquals(170f, now.shape.cy - now.shape.height / 2, 0.01f)
    }

    @Test fun linesLockToAnAngle() = ShapeHandles.STRAIGHT.forEach { kind ->
        val e = shape(kind, 100f, 2f)
        val end = ShapeHandles.of(e, grab).maxBy { it.x }
        val now = ShapeDrag(e, end, emptyList(), grab).by(0f, -97f, 4f) // up to nearly 45°
        assertTrue(now.aimed.angle!!.locked); assertEquals("45.0°", now.aimed.angle!!.label)
        assertEquals(-45f, now.shape.rotation, 0.01f)
        val near = ShapeDrag(e, end, emptyList(), grab).by(0f, -87f, 4f)
        assertFalse(near.aimed.angle!!.locked); assertEquals(45f, near.aimed.angle!!.near!!, 0f)
        val free = ShapeDrag(e, end, emptyList(), grab).by(0f, -50f, 4f)
        assertNull(free.aimed.angle!!.near)
    }

    @Test fun aLockedAngleStaysExactWhileLiningUp() {
        val aim = Aim(listOf(ShapePoint(102f, 300f), ShapePoint(300f, 3f)))
        val level = aim.line(0f, 0f, 100f, 1f, 4f)
        assertEquals(102f, level.x, 0.01f); assertEquals("not pulled off the level", 0f, level.y, 0.001f); assertEquals("0.0°", level.angle!!.label)
    }

    @Test fun raysOfAxesOnlyGrowAndLineUp() {
        val e = shape(ShapeKind.AXES_2D, 100f, 100f)
        val right = ShapeHandles.of(e, grab).maxBy { it.x }
        val now = ShapeDrag(e, right, listOf(ShapePoint(282f, 500f)), grab).by(30f, 25f, 4f)
        val moved = ShapeHandles.of(now.shape, grab).first { it.id == right.id }
        assertEquals(282f, moved.x, 0.1f); assertEquals(right.y, moved.y, 0.1f)
        assertEquals(ShapeHandles.origin(e).x, ShapeHandles.origin(now.shape).x, 0.1f); assertEquals("0.0°", now.aimed.angle!!.label)
    }

    @Test fun waveEndsIgnoreUpAndDown() {
        val e = shape(ShapeKind.SINE, 128f, 40f)
        val now = pull(e, ShapeHandles.WAVE_END, 64f, 30f).shape
        assertEquals(e.cy, now.cy, 0.01f); assertEquals(e.height, now.height, 0.01f); assertEquals(192f, now.width, 0.1f)
    }
}
