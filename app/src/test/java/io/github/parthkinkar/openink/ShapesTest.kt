package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.canvas.ObjectErasing
import io.github.parthkinkar.openink.canvas.ShapeColours
import io.github.parthkinkar.openink.canvas.Flip
import io.github.parthkinkar.openink.canvas.ObjectEraser
import io.github.parthkinkar.openink.canvas.ShapeHandles
import io.github.parthkinkar.openink.canvas.ShapeOutlines
import io.github.parthkinkar.openink.canvas.ShapePoint
import io.github.parthkinkar.openink.model.ShapeElement
import io.github.parthkinkar.openink.model.ShapeKind
import io.github.parthkinkar.openink.audio.InkMark
import io.github.parthkinkar.openink.storage.ElementCodec
import io.github.parthkinkar.openink.canvas.ShapePages
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The shape tool's shapes: their lines, saving, flipping and erasing. */
class ShapesTest {
    private fun shape(kind: ShapeKind, w: Float = 80f, h: Float = 60f, points: List<Float> = emptyList()) =
        ShapeElement("s", 100f, 200f, w, h, 0f, kind, 0, 1f, null, points = points)

    private fun all(e: ShapeElement) = ShapeOutlines.of(e).flatMap { it.parts.flatten() }

    @Test fun everyShapeFillsItsBoxAndStaysInside() {
        for (kind in ShapeKind.entries) for ((w, h) in listOf(80f to 60f, 300f to 40f, 30f to 200f, 60f to 60f)) {
            val p = all(shape(kind, w, h))
            val name = "$kind $w x $h"
            assertTrue(name, p.all { it.x.isFinite() && it.y.isFinite() })
            // The example curve bends a little past its points; heads of arrows may stand out from flat boxes.
            val room = if (kind in ShapeOutlines.POINT_KINDS || kind == ShapeKind.AXES || kind in ShapeHandles.STRAIGHT) 6f else 0.1f
            assertEquals(name, -w / 2, p.minOf { it.x }, room); assertEquals(name, w / 2, p.maxOf { it.x }, room)
            if (kind in ShapeHandles.STRAIGHT) continue
            assertEquals(name, -h / 2, p.minOf { it.y }, room); assertEquals(name, h / 2, p.maxOf { it.y }, room)
        }
    }

    @Test fun partsFollowOnFromEachOther() {
        for (kind in ShapeKind.entries) for (o in ShapeOutlines.of(shape(kind))) {
            for ((a, b) in o.parts.zipWithNext()) { assertEquals("$kind", a.last().x, b.first().x, 0.01f); assertEquals("$kind", a.last().y, b.first().y, 0.01f) }
            if (o.closed) { assertEquals("$kind", o.parts.first().first().x, o.parts.last().last().x, 0.01f); assertEquals("$kind", o.parts.first().first().y, o.parts.last().last().y, 0.01f) }
        }
    }

    @Test fun graphsAreRight() {
        fun y(kind: ShapeKind, x: Float) = ShapeOutlines.of(kind, 32f, 10f, 1f).single().parts.single().minBy { kotlin.math.abs(it.x - x) }.y
        assertEquals(0f, y(ShapeKind.SINE, -32f), 0.01f); assertEquals(-10f, y(ShapeKind.SINE, -16f), 0.01f); assertEquals(10f, y(ShapeKind.SINE, 16f), 0.01f)
        assertEquals(-10f, y(ShapeKind.COSINE, -32f), 0.01f); assertEquals(10f, y(ShapeKind.COSINE, 0f), 0.01f)
        assertEquals(10f, y(ShapeKind.PARABOLA, 0f), 0.01f); assertEquals(-10f, y(ShapeKind.PARABOLA, 32f), 0.01f)
        assertEquals(10f, y(ShapeKind.CUBIC, -32f), 0.01f); assertEquals(-10f, y(ShapeKind.CUBIC, 32f), 0.01f)
    }

    @Test fun aDoubleArrowHasAHeadAtBothEnds() {
        val (shaft, right, left) = ShapeOutlines.of(shape(ShapeKind.DOUBLE_ARROW))
        assertEquals(ShapeOutlines.of(shape(ShapeKind.ARROW)).map { it.parts }, listOf(shaft.parts, right.parts))
        assertEquals("the same head, turned round", right.parts.flatten().map { ShapePoint(0f - it.x, 0f - it.y) }, left.parts.flatten())
        val short = ShapeOutlines.of(shape(ShapeKind.DOUBLE_ARROW, w = 5f)).drop(1).map { it.parts.flatten() }
        assertTrue("heads of a short one don't cross", short[0].all { it.x >= -0.01f } && short[1].all { it.x <= 0.01f })
        assertFalse(ShapeOutlines.fillable(ShapeKind.DOUBLE_ARROW))
    }

    @Test fun aSemicircleIsHalfAnEllipse() {
        val outline = ShapeOutlines.of(shape(ShapeKind.SEMICIRCLE)).single()
        val (round, flat) = outline.parts
        for (q in round) assertEquals("on the ellipse", 1f, (q.x / 40) * (q.x / 40) + ((q.y - 30) / 60) * ((q.y - 30) / 60), 0.001f)
        assertEquals("the top", -30f, round.minOf { it.y }, 0.01f)
        assertEquals(2, flat.size); assertTrue("the flat side is level", flat.all { kotlin.math.abs(it.y - 30f) < 0.01f })
        assertTrue(outline.closed && ShapeOutlines.fillable(ShapeKind.SEMICIRCLE))
    }

    @Test fun solidsHaveHiddenEdges() {
        val solids = setOf(ShapeKind.SPHERE, ShapeKind.CONE, ShapeKind.CYLINDER, ShapeKind.CUBOID, ShapeKind.PYRAMID, ShapeKind.PRISM, ShapeKind.HEMISPHERES)
        assertEquals(solids, ShapeKind.entries.filter { k -> ShapeOutlines.of(shape(k)).any { it.hidden } }.toSet())
    }

    @Test fun aShapeGrowsPointByPoint() {
        for (kind in ShapeOutlines.POINT_KINDS) {
            var points = listOf(ShapePoint(10f, 10f), ShapePoint(110f, 10f))
            for (next in listOf(ShapePoint(60f, 90f), ShapePoint(-30f, 40f))) {
                points = points + next
                val box = ShapeOutlines.fit(kind, points)
                val e = ShapeElement("s", box.cx, box.cy, box.width, box.height, 0f, kind, 0, 1f, null, points = box.points)
                val back = ShapeOutlines.pointsOf(e).map { ShapePoint(it.x + e.cx, it.y + e.cy) }
                assertEquals(points.size, back.size)
                for ((a, b) in points.zip(back)) { assertEquals(a.x, b.x, 0.01f); assertEquals(a.y, b.y, 0.01f) }
                assertTrue("$kind stays in its box", all(e).all { it.x in -e.width / 2 - 0.01f..e.width / 2 + 0.01f && it.y in -e.height / 2 - 0.01f..e.height / 2 + 0.01f })
                points = back
            }
        }
    }

    @Test fun aFlatLineOfPointsWorks() {
        val box = ShapeOutlines.fit(ShapeKind.POLYLINE, listOf(ShapePoint(0f, 5f), ShapePoint(50f, 5f)))
        assertEquals(50f, box.width, 0f); assertEquals(1f, box.height, 0f); assertEquals(5f, box.cy, 0f)
        assertEquals("two points of a polygon are a line", 1, ShapeOutlines.of(ShapeKind.POLYGON, 25f, 1f, 1f, box.points).single().parts.size)
    }

    @Test fun onlyClosedShapesStartWithTheFill() {
        val yellow = 0xFFFFF3BF.toInt()
        for (kind in ShapeKind.entries) {
            val closed = ShapeOutlines.of(shape(kind)).any { it.closed }
            assertEquals("$kind", if (closed) yellow else null, ShapeOutlines.fillFor(kind, yellow))
            assertNull("$kind", ShapeOutlines.fillFor(kind, null))
        }
    }

    @Test fun savedAndReadBack() {
        for (kind in ShapeKind.entries) {
            val e = shape(kind, points = if (kind in ShapeOutlines.POINT_KINDS) listOf(-0.5f, 0.5f, 0f, -0.5f, 0.5f, 0.25f) else emptyList()).copy(mirrored = kind == ShapeKind.BRACE)
            assertEquals(listOf(e), ElementCodec.decode(ElementCodec.encode(listOf(e))))
        }
        val held = shape(ShapeKind.LINE).copy(byPen = true)
        assertEquals("drawn with the pen", listOf(held), ElementCodec.decode(ElementCodec.encode(listOf(held))))
        assertFalse("no recording, nothing about one", "record" in ElementCodec.encode(listOf(held)))
        val spoken = held.copy(moment = InkMark("rec-1", 12_345L))
        assertEquals("drawn during a recording", listOf(spoken), ElementCodec.decode(ElementCodec.encode(listOf(spoken))))
        assertFalse("files of the old shapes stay as they were", ElementCodec.encode(listOf(shape(ShapeKind.RECTANGLE))).let { "points" in it || "mirrored" in it || "byPen" in it })
    }

    @Test fun aKindThisVersionDoesNotKnowIsReadAsARectangle() {
        for (kind in listOf(ShapeKind.DOUBLE_ARROW, ShapeKind.SEMICIRCLE)) {
            val e = shape(kind).copy(fillArgb = 5, lineStyle = "DASHED")
            val newer = ElementCodec.encode(listOf(e)).replace(kind.name, "NOT_YET_KNOWN")
            assertEquals(listOf(e.copy(shape = ShapeKind.RECTANGLE)), ElementCodec.decode(newer))
        }
    }

    @Test fun theCardShowsEveryKindOnce() {
        val grouped = ShapePages.flatMap { it.second }
        assertEquals(grouped.size, grouped.toSet().size)
        assertEquals(ShapeKind.entries, grouped.sorted())
    }

    @Test fun flippedShapesAreMirrorImages() {
        for (kind in ShapeKind.entries - ShapeHandles.STRAIGHT - setOf(ShapeKind.RECTANGLE, ShapeKind.ELLIPSE)) for (horizontal in listOf(true, false)) {
            val e = shape(kind)
            val f = Flip.element(e, horizontal, e.cx, e.cy) as ShapeElement
            val a = Math.toRadians(f.rotation.toDouble())
            val flipped = all(f).map { ShapePoint((it.x * Math.cos(a) - it.y * Math.sin(a)).toFloat(), (it.x * Math.sin(a) + it.y * Math.cos(a)).toFloat()) }
            for ((p, q) in all(e).zip(flipped)) {
                assertEquals("$kind", if (horizontal) -p.x else p.x, q.x, 0.01f); assertEquals("$kind", if (horizontal) p.y else -p.y, q.y, 0.01f)
            }
        }
    }

    @Test fun theEraserHitsLinesNotTheInside() {
        val triangle = shape(ShapeKind.TRIANGLE)
        assertTrue(ObjectEraser.touches(triangle, 100f, 230f, 101f, 230f, 2f))
        assertFalse("inside", ObjectEraser.touches(triangle, 100f, 205f, 101f, 205f, 2f))
        assertFalse("the box's empty corner", ObjectEraser.touches(triangle, 62f, 172f, 63f, 172f, 2f))
        val semicircle = shape(ShapeKind.SEMICIRCLE)
        assertTrue("the top", ObjectEraser.touches(semicircle, 100f, 170f, 101f, 170f, 2f))
        assertTrue("the flat side", ObjectEraser.touches(semicircle, 100f, 230f, 101f, 230f, 2f))
        assertFalse("inside", ObjectEraser.touches(semicircle, 100f, 205f, 101f, 205f, 2f))
        assertFalse("the box's empty corner", ObjectEraser.touches(semicircle, 62f, 172f, 63f, 172f, 2f))
        val arrow = shape(ShapeKind.DOUBLE_ARROW).copy(strokeWidth = 5f) // heads 20 long, 12 to each side
        for (x in listOf(80f, 120f)) assertTrue("the head at $x", ObjectEraser.touches(arrow, x, 188f, x + 1f, 188f, 1f))
        assertFalse("beside the shaft", ObjectEraser.touches(arrow, 100f, 188f, 101f, 188f, 1f))
    }

    @Test fun borderOrFillAlwaysStays() {
        val red = 0xFFE03131.toInt()
        val yellow = 0xFFFFF3BF.toInt()
        val lines = ShapeColours(red, null)
        assertEquals("the fill takes the border's colour", ShapeColours(red and 0xFFFFFF, red), lines.withStroke(null))
        assertEquals("a fill that's there is kept", yellow, ShapeColours(red, yellow).withStroke(null).fill)
        val bare = ShapeColours(red, yellow).withStroke(null)
        assertFalse(bare.border)
        assertEquals("without the fill the border is back", lines, bare.withFill(null))
        assertTrue("also with one nobody can see", bare.withFill(yellow and 0xFFFFFF).border)
        assertFalse(bare.withFill(red).border)
        assertEquals(lines, lines.withFill(yellow).withFill(null))
    }

    @Test fun onlyClosedShapesGoWithoutABorder() {
        for (kind in ShapeKind.entries) {
            val e = shape(kind).copy(strokeArgb = ShapeOutlines.strokeFor(kind, 0xFFE03131.toInt(), border = false), fillArgb = 0xFFFFF3BF.toInt())
            assertEquals("$kind", ShapeOutlines.fillable(kind), ShapeOutlines.borderless(e))
            assertFalse("$kind", ShapeOutlines.borderless(e.copy(strokeArgb = 0xFFE03131.toInt())))
        }
    }

    @Test fun aShapeWithoutABorderIsTouchedAnywhereInside() {
        val e = shape(ShapeKind.ELLIPSE).copy(cx = 50f, cy = 50f, width = 80f, height = 40f, strokeArgb = 0x00E03131, fillArgb = 0xFFFFF3BF.toInt())
        fun touched(e: ShapeElement, x: Float, y: Float) = ObjectEraser.touches(e, x, y, x, y, 1f)
        assertTrue(touched(e, 50f, 50f))
        assertFalse("the corner of its box", touched(e, 12f, 32f))
        assertFalse("with a border only that counts", touched(e.copy(strokeArgb = 0xFFE03131.toInt()), 50f, 50f))
        assertTrue("nothing is left as ink", ObjectErasing.shapeAsInk(e).isEmpty())
    }
}
