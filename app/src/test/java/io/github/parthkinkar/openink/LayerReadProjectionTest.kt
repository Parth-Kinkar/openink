package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.canvas.visibleReadOrder
import io.github.parthkinkar.openink.model.LayerDefinition
import io.github.parthkinkar.openink.model.LayerPolicy
import io.github.parthkinkar.openink.model.LayerRegistry
import io.github.parthkinkar.openink.model.NOTES_LAYER_ID
import org.junit.Assert.*
import org.junit.Test

class LayerReadProjectionTest {
    private data class Ink(val sample: Int, val layer: String)
    private val first = LayerDefinition(NOTES_LAYER_ID, "Notes")
    private val hidden = LayerDefinition("hidden", "Hidden", visible = false)
    private val locked = LayerDefinition("locked", "Locked", locked = true)
    private val second = LayerDefinition("revision", "Revision")

    @Test fun visibleRecognitionInkKeepsRecordedOrderEvenWhenLayersReorder() {
        val chronological = listOf(
            Ink(1, second.id), Ink(2, first.id), Ink(3, hidden.id),
            Ink(4, locked.id), Ink(5, second.id), Ink(6, first.id),
        )
        val expected = chronological.filterNot { it.layer == hidden.id }
        val original = LayerPolicy(LayerRegistry(listOf(first, hidden, locked, second)))
        val reordered = LayerPolicy(LayerRegistry(listOf(second, locked, hidden, first)))
        assertEquals(expected, visibleReadOrder(original, chronological, Ink::layer))
        assertEquals(expected, visibleReadOrder(reordered, chronological, Ink::layer))
    }

    @Test fun ordinaryNotesRecognitionNeedsNoMembershipLookup() {
        val input = listOf(Ink(1, first.id), Ink(2, first.id))
        assertSame(input, visibleReadOrder(LayerPolicy(LayerRegistry()), input) {
            error("Notes-only should not inspect membership")
        })
    }
}
