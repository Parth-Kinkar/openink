package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.canvas.LayerDrawing
import io.github.parthkinkar.openink.model.*
import org.junit.Assert.*
import org.junit.Test

/** An item's own lock and its layer lock protect editing, not visibility or paint order. */
class LayerLockDrawingTest {
    @Test fun itemAndLayerLocksRemainIndependentOfVisualProjection() {
        val notes = LayerDefinition(NOTES_LAYER_ID, "Notes")
        val upper = LayerDefinition("upper", "Upper", locked = true)
        val lower = LayerDefinition("lower", "Lower", visible = false)
        fun shape(id: String, layer: String, locked: Boolean): Element =
            ShapeElement(id, 50f, 50f, 40f, 40f, 0f, ShapeKind.RECTANGLE, 0, 1f, null)
                .withLayer(layer).withLock(locked)

        val itemLocked = shape("first", NOTES_LAYER_ID, true)
        val layerLocked = shape("second", upper.id, false)
        val bothLocked = shape("third", upper.id, true)
        val hidden = shape("fourth", lower.id, true)
        val input = listOf(layerLocked, hidden, itemLocked, bothLocked)
        val registry = LayerRegistry(listOf(notes, lower, upper))
        val shown = LayerDrawing.elements(LayerPolicy(registry), input)
        assertEquals(listOf(itemLocked, layerLocked, bothLocked), shown)
        assertSame(itemLocked, shown[0])
        assertSame(layerLocked, shown[1])
        assertSame(bothLocked, shown[2])

        val allShown = LayerDrawing.elements(
            LayerPolicy(LayerRegistry(listOf(notes, upper, lower.copy(visible = true)))),
            input,
        )
        assertEquals(listOf(itemLocked, layerLocked, bothLocked, hidden), allShown)
        assertEquals(listOf(true, false, true, true), allShown.map { it.locked })
        assertSame(hidden, allShown.last())
    }
}
