package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.model.*
import io.github.parthkinkar.openink.storage.ElementCodec
import org.junit.Assert.*
import org.junit.Test

/** A layer lock and the upstream object's own lock are separate, persistent choices. */
class LayerObjectLockTest {
    private val notes = LayerDefinition(NOTES_LAYER_ID, "Notes")
    private val corrections = LayerDefinition("corrections", "Corrections")
    private val other = LayerDefinition("answers", "Answers")
    private val registry = LayerRegistry(listOf(notes, corrections, other))

    private val elements = listOf(
        ImageElement("p", 50f, 50f, 40f, 40f, 0f, "a.png"),
        TextElement("x", 50f, 50f, 40f, 20f, 0f, "words", 12f, 0),
        ShapeElement("s", 50f, 50f, 40f, 40f, 0f, ShapeKind.RECTANGLE, 0, 1f, null),
        TapeElement("k", 50f, 50f, 40f, 10f, 0f, 0xFFFFD43B.toInt(), TapePattern.SOLID),
        StickyElement("n", 50f, 50f, 40f, 40f, 0f, "hi", 12f, 0, 0),
        TableElement("t", 100f, 100f, 100f, 60f, 0f, listOf(50f, 50f), listOf(30f, 30f), List(4) { TableCell("$it") }),
        PdfPageElement("f", 50f, 50f, 40f, 40f, 0f, "a.pdf", 0),
        TaskMarkElement("d", 50f, 50f, 20f, 20f, 0f, "task", 12f),
        LinkMarkElement("l", 50f, 50f, 20f, 20f, 0f, "nb", null, 15f),
    )

    @Test fun membershipEditsAndIndividualLocksAreIndependentForEveryElement() {
        for (original in elements) {
            val locked = original.withLock(true).withLayer(corrections.id)
            assertEquals(corrections.id, locked.layerId)
            assertTrue(locked.locked)
            assertEquals(locked, original.withLayer(corrections.id).withLock(true))
            val moved = locked.withLayer(other.id)
            assertTrue(moved.locked)
            assertEquals(other.id, moved.layerId)
            assertEquals(locked, moved.withLayer(corrections.id))
            assertEquals(original.withLayer(other.id), moved.withLock(false))
            assertEquals(original, moved.withLock(false).withLayer(NOTES_LAYER_ID))
            assertFalse(original.locked)
        }
    }

    @Test fun changingRegistryLockDoesNotRewriteAnyIndividualLock() {
        val original = elements.mapIndexed { index, element ->
            element.withLayer(corrections.id).withLock(index % 2 == 0)
        }
        val policy = LayerPolicy(registry, corrections.id, LayerScope.ALL_VISIBLE_LAYERS)
        assertTrue(original.all { policy.allows(it.layerId) })
        val locked = policy.withRegistry(registry.setLayerLocked(corrections.id, true)!!)
        for (element in original) {
            assertTrue(locked.visible(element.layerId))
            assertFalse(locked.writable(element.layerId))
            assertFalse(locked.allows(element.layerId)) // Even All visible layers cannot select this layer.
        }
        assertEquals(NOTES_LAYER_ID, locked.activeWritable)
        assertEquals(original, ElementCodec.decode(ElementCodec.encode(original)))
        val unlocked = locked.withRegistry(locked.registry.setLayerLocked(corrections.id, false)!!)
        assertTrue(original.all { unlocked.allows(it.layerId) })
        assertEquals(elements.mapIndexed { index, _ -> index % 2 == 0 }, original.map { it.locked })
    }

    @Test fun objectLockUndoIsEligibleOnlyOnUnlockedLayers() {
        val e = elements.first().withLayer(corrections.id)
        val lockedObject = e.withLock(true)
        val affected = listOf(e.layerId, lockedObject.layerId)
        assertTrue(LayerHistory.allowed(registry, affected.asSequence()))
        // Hiding is independent of both locks, so explicit history may still restore the object.
        val hidden = registry.setLayerVisible(corrections.id, false)!!
        assertTrue(LayerHistory.allowed(hidden, affected.asSequence()))
        val layerLocked = registry.setLayerLocked(corrections.id, true)!!
        assertFalse(LayerHistory.allowed(layerLocked, affected.asSequence()))
        assertFalse(LayerHistory.allowed(layerLocked, sequenceOf(other.id, e.layerId)))
        assertTrue(LayerHistory.allowed(layerLocked, sequenceOf(other.id)))
    }

    @Test fun layerDeletionUndoUsesSavedDefinitionWithoutChangingUnrelatedObjectLock() {
        val objectBefore = elements.first().withLayer(corrections.id)
        val protectedObject = elements.last().withLayer(other.id).withLock(true)
        val deletion = LayerDeletion.capture(registry, corrections.id)!!
        val without = deletion.redo(registry)
        val objectMoved = objectBefore.withLayer(NOTES_LAYER_ID)
        assertFalse(objectMoved.locked)
        assertTrue(LayerHistory.allowed(without, sequenceOf(objectBefore.layerId, objectMoved.layerId), deletion))
        val notesLocked = without.setLayerLocked(NOTES_LAYER_ID, true)!!
        assertFalse(LayerHistory.allowed(notesLocked, sequenceOf(objectBefore.layerId, objectMoved.layerId), deletion))
        val restored = deletion.undo(without)
        assertEquals(registry, restored)
        assertEquals(objectBefore, objectMoved.withLayer(corrections.id))
        assertTrue(protectedObject.locked)
        assertEquals(other.id, protectedObject.layerId)
    }
}
