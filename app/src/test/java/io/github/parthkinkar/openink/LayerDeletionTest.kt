package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.model.LayerDefinition
import io.github.parthkinkar.openink.model.LayerDeletion
import io.github.parthkinkar.openink.model.LayerRegistry
import io.github.parthkinkar.openink.model.NOTES_LAYER_ID
import org.junit.Assert.*
import org.junit.Test

class LayerDeletionTest {
    private val notes = LayerDefinition(NOTES_LAYER_ID, "Notes")
    private val left = LayerDefinition("left", "Before")
    private val delete = LayerDefinition("removed", "Revision", visible = false)
    private val right = LayerDefinition("right", "After")
    private val tail = LayerDefinition("tail", "Tail")
    private val inserted = LayerDefinition("new", "New")

    private fun registry(vararg list: LayerDefinition) = LayerRegistry(list.toList())

    @Test fun exactDefinitionAndOrderingAreRestoredAfterOrdinaryDeleteUndoRedo() {
        val original = registry(notes, left, delete, right, tail)
        val edit = LayerDeletion.capture(original, delete.id)!!
        assertEquals(delete, edit.definition)
        val without = edit.redo(original)
        assertEquals(registry(notes, left, right, tail), without)
        val restored = edit.undo(without)
        assertEquals(original, restored)
        assertEquals(without, edit.redo(restored))
    }

    @Test fun nonHistoryChangesToOtherLayersAndNewLayersRemainAfterDeleteUndoRedo() {
        val original = registry(notes, left, delete, right, tail)
        val edit = LayerDeletion.capture(original, delete.id)!!
        val renamed = left.copy(name = "Renamed", locked = true)
        val hidden = right.copy(visible = false)
        // Other definitions are intentionally reordered; undoing a content step must not
        // revert those non-history settings or remove a newly created layer.
        val current = registry(tail, hidden, notes, inserted, renamed)
        val restored = edit.undo(current)
        assertEquals(registry(tail, hidden, notes, inserted, renamed, delete), restored)
        assertEquals(current, edit.redo(restored))
    }

    @Test fun nearestSurvivingOriginalNeighboursAnchorInsertion() {
        val original = registry(left, delete, right, notes, tail)
        val edit = LayerDeletion.capture(original, delete.id)!!
        assertEquals(registry(inserted, delete, right, notes, tail),
            edit.undo(registry(inserted, right, notes, tail)))

        // Immediate neighbours may both be absent. Surviving rightward Notes is the
        // next original neighbour, independent of the newly inserted definition.
        assertEquals(registry(inserted, delete, notes, tail),
            edit.undo(registry(inserted, notes, tail)))

        val atStart = LayerDeletion.capture(registry(delete, notes, tail), delete.id)!!
        assertEquals(registry(inserted, delete, notes, tail),
            atStart.undo(registry(inserted, notes, tail)))
    }

    @Test fun repeatedUndoRedoAndInvalidDeleteAreSafe() {
        val original = registry(notes, left, delete, right)
        val edit = LayerDeletion.capture(original, delete.id)!!
        assertNull(LayerDeletion.capture(original, NOTES_LAYER_ID))
        assertNull(LayerDeletion.capture(original, "unknown"))
        assertSame(original, edit.undo(original))
        val without = edit.redo(original)
        assertSame(without, edit.redo(without))
        assertEquals(original, edit.undo(without))

        // A duplicate id cannot enter the registry even if the caller retries an undo.
        val alreadyRestored = registry(notes, left, delete.copy(name = "New name"), right)
        assertSame(alreadyRestored, edit.undo(alreadyRestored))
        assertEquals(without, edit.redo(alreadyRestored))
    }
}
