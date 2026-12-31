package io.github.parthkinkar.openink.ui

import io.github.parthkinkar.openink.model.LayerDefinition
import io.github.parthkinkar.openink.model.LayerPolicy
import io.github.parthkinkar.openink.model.LayerRegistry
import io.github.parthkinkar.openink.model.NOTES_LAYER_ID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class LayersUiTest {
    private val notes = LayerDefinition(NOTES_LAYER_ID, "Notes")
    private val corrections = LayerDefinition("corrections", "Corrections")
    private val sketch = LayerDefinition("sketch", "Sketch")

    @Test fun panelOrderMatchesDrawStackAndArrowsMoveAsShown() {
        val registry = LayerRegistry(listOf(notes, corrections, sketch))
        assertEquals(listOf(sketch, corrections, notes), layerPanelOrder(registry))
        val up = layerPanelMove(registry, "corrections", up = true)!!
        assertEquals(listOf(corrections, sketch, notes), layerPanelOrder(up))
        assertEquals(registry, layerPanelMove(up, "corrections", up = false))
        assertNull(layerPanelMove(registry, "sketch", up = true))
        assertNull(layerPanelMove(registry, NOTES_LAYER_ID, up = false))
        assertNull(layerPanelMove(registry, "missing", up = true))
    }

    @Test fun deletionDefaultsToNotesRegardlessOfOrder() {
        val policy = LayerPolicy(LayerRegistry(listOf(sketch, notes, corrections)))
        val destinations = layerDeleteDestinations(policy, corrections.id)
        assertEquals(listOf(sketch, notes), destinations)
        assertEquals(NOTES_LAYER_ID, layerDeleteDefault(destinations))
        assertEquals(emptyList<LayerDefinition>(), layerDeleteDestinations(policy, NOTES_LAYER_ID))
    }

    @Test fun deletingDoesNotOfferOrUnlockHiddenOrLockedDestinations() {
        val lockedNotes = notes.copy(locked = true)
        val hiddenSketch = sketch.copy(visible = false)
        val editable = LayerDefinition("editable", "Editable")
        val registry = LayerRegistry(listOf(lockedNotes, hiddenSketch, corrections, editable))
        val policy = LayerPolicy(registry)
        val destinations = layerDeleteDestinations(policy, corrections.id)
        assertEquals(listOf(editable), destinations)
        assertEquals(editable.id, layerDeleteDefault(destinations))
        assertEquals(lockedNotes, registry.layers.first())
        assertEquals(hiddenSketch, registry.layers[1])
        val none = layerDeleteDestinations(LayerPolicy(LayerRegistry(registry.layers.dropLast(1))), corrections.id)
        assertEquals(emptyList<LayerDefinition>(), none)
        assertNull(layerDeleteDefault(none))
    }

    @Test fun layerSummaryPreservesOrdinaryNotesAndExplainsFallback() {
        assertEquals("Organize your writing", layerSummary(LayerPolicy(LayerRegistry())))
        val registry = LayerRegistry(listOf(notes.copy(visible = false), corrections))
        assertEquals("Corrections · 2 layers", layerSummary(LayerPolicy(registry, NOTES_LAYER_ID)))
        val unavailable = LayerRegistry(listOf(notes.copy(visible = false), corrections.copy(locked = true)))
        assertEquals("No editable layer", layerSummary(LayerPolicy(unavailable)))
        assertEquals("My notes", layerSummary(LayerPolicy(LayerRegistry(listOf(notes.copy(name = "My notes"))))))
    }

    @Test fun movingTheVisibleSelectionInvalidatesItsOpenDialog() {
        val request = LayerMoveRequest(1, 2, 3, 4)
        assertEquals(request, request.copy())
        assertFalse(request == request.copy(layerRevision = 2))
        assertFalse(request == request.copy(selection = 3))
        assertFalse(request == request.copy(shape = 4))
        assertFalse(request == request.copy(table = 5))
    }
}
