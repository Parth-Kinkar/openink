package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.canvas.LineStyle
import io.github.parthkinkar.openink.canvas.MAX_SHAPE_PINS
import io.github.parthkinkar.openink.canvas.ShapeColours
import io.github.parthkinkar.openink.canvas.ShapeLook
import io.github.parthkinkar.openink.canvas.ShapeLooks
import io.github.parthkinkar.openink.canvas.ShapeMemory
import io.github.parthkinkar.openink.canvas.WidthKind
import io.github.parthkinkar.openink.canvas.recentAfterPins
import io.github.parthkinkar.openink.canvas.togglePin
import io.github.parthkinkar.openink.model.ShapeKind
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShapeLooksTest {
    private val black = 0xFF1B1B1F.toInt()
    private val red = 0xFFE03131.toInt()
    private val blue = 0xFF1C7ED6.toInt()
    private val yellowFill = 0x66FFE066.toInt()

    @Test fun offModeSharesOneLookAcrossAllShapes() {
        var looks = ShapeLooks()
        assertEquals(ShapeMemory.OFF, looks.memory)
        assertFalse(looks.remembers(ShapeKind.RECTANGLE))

        looks = looks.withLook(ShapeKind.RECTANGLE) {
            it.withColor(ShapeKind.RECTANGLE, red)
                .copy(width = 4.5f, lineStyle = LineStyle.DASHED, fillArgb = yellowFill, border = true)
        }
        val expected = ShapeLook(red, 4.5f, LineStyle.DASHED, yellowFill, border = true)
        assertEquals(expected, looks.of(ShapeKind.RECTANGLE))
        assertEquals(expected, looks.of(ShapeKind.LINE))
        assertEquals(expected, looks.of(ShapeKind.STAR))
        assertEquals(expected, looks.usual)
        assertTrue(looks.own.isEmpty())
    }

    @Test fun borderOffKeepsOpaqueRgbAndPickingColourTurnsBorderBackOn() {
        var looks = ShapeLooks()
        looks = looks.withLook(ShapeKind.RECTANGLE) {
            it.withColours(ShapeColours(red, yellowFill).withStroke(null))
        }
        assertFalse(looks.of(ShapeKind.RECTANGLE).border)
        assertEquals(yellowFill, looks.of(ShapeKind.ELLIPSE).fillArgb)
        assertFalse(looks.of(ShapeKind.ELLIPSE).border)
        assertEquals(red, looks.of(ShapeKind.LINE).colorArgb)

        // Picking a colour for a closed shape without a border gives it a border again.
        val restored = looks.of(ShapeKind.RECTANGLE).withColor(ShapeKind.RECTANGLE, blue)
        assertTrue(restored.border)
        assertEquals(blue, restored.colorArgb)
        assertEquals(yellowFill, restored.fillArgb)
    }

    @Test fun pinnedModeKeepsOwnLookOnlyForPinnedShapes() {
        var looks = ShapeLooks(memory = ShapeMemory.PINNED)
        assertTrue(looks.remembers(ShapeKind.RECTANGLE))
        assertFalse(looks.remembers(ShapeKind.STAR))

        // Unpinned shapes start with and edit the usual look.
        looks = looks.withLook(ShapeKind.STAR) { it.copy(lineStyle = LineStyle.DOTTED) }
        assertEquals(LineStyle.DOTTED, looks.usual.lineStyle)
        assertEquals(LineStyle.DOTTED, looks.of(ShapeKind.HEXAGON).lineStyle)

        // Changing a pinned shape only changes that shape's own look (starting from usual).
        looks = looks.withLook(ShapeKind.RECTANGLE) {
            it.withColor(ShapeKind.RECTANGLE, red).copy(width = 6f, fillArgb = yellowFill, border = false)
        }
        val rect = looks.of(ShapeKind.RECTANGLE)
        assertEquals(red, rect.colorArgb)
        assertEquals(6f, rect.width, 0.001f)
        assertEquals(LineStyle.DOTTED, rect.lineStyle)
        assertEquals(yellowFill, rect.fillArgb)
        assertFalse(rect.border)

        // Other pinned and unpinned shapes stay untouched.
        assertEquals(black, looks.of(ShapeKind.ELLIPSE).colorArgb)
        assertEquals(LineStyle.DOTTED, looks.of(ShapeKind.ELLIPSE).lineStyle)
        assertNull(looks.of(ShapeKind.ELLIPSE).fillArgb)
        assertEquals(black, looks.of(ShapeKind.STAR).colorArgb)
    }

    @Test fun allModeGivesEveryShapeItsOwnLook() {
        var looks = ShapeLooks(memory = ShapeMemory.ALL)
        assertTrue(looks.remembers(ShapeKind.STAR))
        assertTrue(looks.remembers(ShapeKind.HEXAGON))

        looks = looks.withLook(ShapeKind.STAR) { it.withColor(ShapeKind.STAR, red).copy(width = 5f) }
        looks = looks.withLook(ShapeKind.HEXAGON) { it.withColor(ShapeKind.HEXAGON, blue).copy(lineStyle = LineStyle.LONG_DASH) }

        assertEquals(red, looks.of(ShapeKind.STAR).colorArgb)
        assertEquals(5f, looks.of(ShapeKind.STAR).width, 0.001f)
        assertEquals(blue, looks.of(ShapeKind.HEXAGON).colorArgb)
        assertEquals(LineStyle.LONG_DASH, looks.of(ShapeKind.HEXAGON).lineStyle)
        assertEquals(looks.usual, looks.of(ShapeKind.TRIANGLE))
    }

    @Test fun switchingOffAndBackRestoresKeptLooks() {
        var looks = ShapeLooks(memory = ShapeMemory.ALL)
            .withLook(ShapeKind.RECTANGLE) { it.withColor(ShapeKind.RECTANGLE, red).copy(fillArgb = yellowFill) }
            .withLook(ShapeKind.STAR) { it.withColor(ShapeKind.STAR, blue).copy(width = 7f) }

        looks = looks.withMemory(ShapeMemory.OFF)
        assertEquals(looks.usual, looks.of(ShapeKind.RECTANGLE))
        assertEquals(looks.usual, looks.of(ShapeKind.STAR))

        looks = looks.withMemory(ShapeMemory.PINNED)
        assertEquals(red, looks.of(ShapeKind.RECTANGLE).colorArgb)
        assertEquals(yellowFill, looks.of(ShapeKind.RECTANGLE).fillArgb)
        assertEquals(looks.usual, looks.of(ShapeKind.STAR))

        looks = looks.withMemory(ShapeMemory.ALL)
        assertEquals(blue, looks.of(ShapeKind.STAR).colorArgb)
        assertEquals(7f, looks.of(ShapeKind.STAR).width, 0.001f)
    }

    @Test fun unpinningInPinnedModeFallsBackToSharedLook() {
        var looks = ShapeLooks(memory = ShapeMemory.PINNED)
            .withLook(ShapeKind.RECTANGLE) { it.withColor(ShapeKind.RECTANGLE, red).copy(width = 4f) }
        assertEquals(red, looks.of(ShapeKind.RECTANGLE).colorArgb)

        looks = looks.togglePin(ShapeKind.RECTANGLE)
        assertFalse(ShapeKind.RECTANGLE in looks.pins)
        assertEquals(looks.usual, looks.of(ShapeKind.RECTANGLE))
    }

    @Test fun recentAfterPinsKeepsShapeInUseAndClearsPinnedRecent() {
        val defaultPins = ShapeLooks.DEFAULT_PINS
        val withoutRect = defaultPins - ShapeKind.RECTANGLE

        // Unpinning the shape in use keeps it as the last, unpinned one (even if recent was another or empty).
        assertEquals(ShapeKind.RECTANGLE, recentAfterPins(ShapeKind.RECTANGLE, ShapeKind.STAR, withoutRect))
        assertEquals(ShapeKind.RECTANGLE, recentAfterPins(ShapeKind.RECTANGLE, null, withoutRect))

        // Unpinning another shape leaves recent untouched.
        assertEquals(ShapeKind.STAR, recentAfterPins(ShapeKind.LINE, ShapeKind.STAR, withoutRect))
        assertNull(recentAfterPins(ShapeKind.LINE, null, withoutRect))

        // Pinning the recent shape clears recent.
        assertNull(recentAfterPins(ShapeKind.LINE, ShapeKind.STAR, defaultPins + ShapeKind.STAR))

        // On load: the shape in use is always on the bar.
        assertEquals(ShapeKind.HEART, recentAfterPins(ShapeKind.HEART, null, defaultPins))
        assertEquals(ShapeKind.HEART, recentAfterPins(ShapeKind.HEART, ShapeKind.STAR, defaultPins))
        assertNull(recentAfterPins(ShapeKind.ARROW, ShapeKind.LINE, defaultPins))
    }

    @Test fun fullBarCapsAtMaxPinsAndLastPinStays() {
        var looks = ShapeLooks()
        assertEquals(ShapeLooks.DEFAULT_PINS, looks.pins)
        val extras = listOf(
            ShapeKind.TRIANGLE, ShapeKind.DIAMOND, ShapeKind.STAR, ShapeKind.HEART,
            ShapeKind.HEXAGON, ShapeKind.POLYGON, ShapeKind.CONE, ShapeKind.SPHERE,
        )
        extras.forEach { looks = looks.togglePin(it) }
        assertEquals(MAX_SHAPE_PINS, looks.pins.size)
        assertFalse(ShapeKind.CONE in looks.pins)
        assertFalse(ShapeKind.SPHERE in looks.pins)
        assertEquals(looks.pins, togglePin(looks.pins, ShapeKind.CONE))

        // Removing down to the last pin keeps the last one.
        looks.pins.toList().forEach { looks = looks.togglePin(it) }
        assertEquals(1, looks.pins.size)
        val only = looks.pins.single()
        assertEquals(listOf(only), looks.togglePin(only).pins)
        assertEquals(listOf(only), togglePin(listOf(only), only))

        // withPins enforces dedupe, non-empty and max cap.
        assertEquals(listOf(only), looks.withPins(emptyList()).pins)
        assertEquals(listOf(ShapeKind.STAR, ShapeKind.LINE), looks.withPins(listOf(ShapeKind.STAR, ShapeKind.STAR, ShapeKind.LINE)).pins)
        assertEquals(MAX_SHAPE_PINS, looks.withPins(ShapeKind.entries).pins.size)
    }

    @Test fun mapColorsTransformsUsualAndOwnLooks() {
        val white = 0xFFF1F3F5.toInt()
        val looks = ShapeLooks(memory = ShapeMemory.ALL)
            .withLook(ShapeKind.LINE) { it.withColor(ShapeKind.LINE, black) }
            .withLook(ShapeKind.STAR) { it.withColor(ShapeKind.STAR, black) }

        val mapped = looks.mapColors { if (it == black) white else it }
        assertEquals(white, mapped.of(ShapeKind.LINE).colorArgb)
        assertEquals(white, mapped.of(ShapeKind.STAR).colorArgb)
    }

    @Test fun saveAndReadBackRoundTripsPinsOrderMemoryAndLooks() {
        val saved = ShapeLooks(
            usual = ShapeLook(red, 3.3f, LineStyle.DASHED, yellowFill, border = false),
            own = mapOf(
                ShapeKind.STAR to ShapeLook(blue, 5.5f, LineStyle.DOTTED, null, border = true),
                ShapeKind.RECTANGLE to ShapeLook(black, 1.2f, LineStyle.LONG_DASH, yellowFill, border = false),
            ),
            memory = ShapeMemory.PINNED,
            pins = listOf(ShapeKind.STAR, ShapeKind.RECTANGLE, ShapeKind.LINE),
        )
        val back = ShapeLooks.read(JSONObject(saved.toJson().toString()))
        assertEquals(saved, back)
    }

    @Test fun readingLegacyDataUsesUsualFourShapesOffAndExistingLook() {
        val legacy = ShapeLook(blue, 2.8f, LineStyle.DASHED, yellowFill, border = false)
        val loaded = ShapeLooks.read(null, legacy)
        assertEquals(ShapeLooks.DEFAULT_PINS, loaded.pins)
        assertEquals(ShapeMemory.OFF, loaded.memory)
        assertEquals(legacy, loaded.usual)
        assertTrue(loaded.own.isEmpty())
    }

    @Test fun brokenValuesAndUnknownShapesAreSkipped() {
        val bad = JSONObject()
            .put("memory", "SOMETHING_ELSE")
            .put("pins", JSONArray().put("NOPE").put(42).put("STAR").put("STAR").put("HEART"))
            .put("usual", JSONObject()
                .put("color", "not-a-color")
                .put("width", 999.0)
                .put("line", "ZIGZAG")
                .put("fill", "nope")
                .put("border", false))
            .put("own", JSONObject()
                .put("UNKNOWN_SHAPE", JSONObject().put("color", red))
                .put("LINE", "not-an-object")
                .put("STAR", JSONObject()
                    .put("color", 0x00112233)
                    .put("width", -5.0)
                    .put("line", "DOTTED")
                    .put("border", true)))
        val loaded = ShapeLooks.read(bad, ShapeLook(blue, 2f, LineStyle.LONG_DASH, null, true))
        assertEquals(ShapeMemory.OFF, loaded.memory)
        assertEquals(listOf(ShapeKind.STAR, ShapeKind.HEART), loaded.pins)
        // Broken usual fields fall back; border can't be false without a fill; width is clamped.
        assertEquals(blue, loaded.usual.colorArgb)
        assertEquals(WidthKind.SHAPE.max, loaded.usual.width, 0.001f)
        assertEquals(LineStyle.LONG_DASH, loaded.usual.lineStyle)
        assertNull(loaded.usual.fillArgb)
        assertTrue(loaded.usual.border)
        // Unknown shape and non-object entry skipped; STAR loaded with clamped width and opaque colour.
        assertEquals(setOf(ShapeKind.STAR), loaded.own.keys)
        val star = loaded.own.getValue(ShapeKind.STAR)
        assertEquals(0xFF112233.toInt(), star.colorArgb)
        assertEquals(WidthKind.SHAPE.min, star.width, 0.001f)
        assertEquals(LineStyle.DOTTED, star.lineStyle)
        assertTrue(star.border)
    }

    @Test fun allInvalidPinsFallBackToDefaultPins() {
        val bad = JSONObject().put("pins", JSONArray().put("NOPE").put(true))
        assertEquals(ShapeLooks.DEFAULT_PINS, ShapeLooks.read(bad).pins)
    }
}
