package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.model.LayerDefinition
import io.github.parthkinkar.openink.model.LayerDeletion
import io.github.parthkinkar.openink.model.LayerHistory
import io.github.parthkinkar.openink.model.LayerRegistry
import io.github.parthkinkar.openink.model.NOTES_LAYER_ID
import org.junit.Assert.*
import org.junit.Test

class LayerHistoryTest {
    private fun registry(vararg layers: LayerDefinition) =
        LayerRegistry(listOf(LayerDefinition(NOTES_LAYER_ID, "Notes")) + layers.toList())

    @Test fun historyIsNotebookWideButAnyLockedMemberBlocksTheWholeStep() {
        val r = registry(LayerDefinition("visible", "Visible"), LayerDefinition("hidden", "Hidden", visible = false),
            LayerDefinition("locked", "Locked", locked = true))
        assertTrue(LayerHistory.allowed(r, sequenceOf("visible", "hidden")))
        assertFalse(LayerHistory.allowed(r, sequenceOf("visible", "locked", "hidden")))
    }

    @Test fun deletingLayerHistoryUsesSavedSourceUntilDefinitionRestoredAndDoesNotUnlockNotes() {
        val source = LayerDefinition("source", "Source", visible = false)
        val r = LayerRegistry(listOf(LayerDefinition(NOTES_LAYER_ID, "Notes", locked = true), source))
        val deletion = LayerDeletion.capture(r, source.id)!!
        val after = deletion.redo(r)
        // Destructive deletion undo can restore the hidden, unlocked source even if Notes is locked.
        assertTrue(LayerHistory.allowed(after, sequenceOf(source.id), deletion))
        // Moving everything to Notes cannot be undone if Notes has since been locked.
        assertFalse(LayerHistory.allowed(after, sequenceOf(source.id, NOTES_LAYER_ID), deletion))
        val restoredAndLocked = LayerRegistry(listOf(LayerDefinition(NOTES_LAYER_ID, "Notes"), source.copy(locked = true)))
        // Redo is an explicit destructive action but cannot remove a source locked since undo.
        assertFalse(LayerHistory.allowed(restoredAndLocked, emptySequence(), deletion))
    }

    @Test fun indexedRestoreIsStableForReverseOrderedEntriesAndUntouchedItems() {
        val remaining = mutableListOf("B", "E")
        val positions = mapOf("A" to 0, "C" to 2, "D" to 3, "F" to 5)
        LayerHistory.restore(remaining, listOf("F", "D", "C", "A"), positions::get)
        assertEquals(listOf("A", "B", "C", "D", "E", "F"), remaining)
    }
}
