package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.model.*
import org.junit.Assert.*
import org.junit.Test

class LayerPolicyTest {
    private val notes = LayerDefinition(NOTES_LAYER_ID, "Notes")
    private val answers = LayerDefinition("answers", "Answers")
    private val corrections = LayerDefinition("corrections", "Corrections")
    private val hidden = LayerDefinition("hidden", "Hidden", visible = false)
    private val locked = LayerDefinition("locked", "Locked", locked = true)
    private val registry = LayerRegistry(listOf(notes, answers, hidden, locked, corrections))

    @Test fun legacyNotebookUsesUnchangedNotesPath() {
        val policy = LayerPolicy(LayerRegistry())
        assertTrue(policy.notesOnly)
        assertEquals(NOTES_LAYER_ID, policy.activeWritable)
        for (id in listOf(null, NOTES_LAYER_ID, "missing")) {
            assertEquals(NOTES_LAYER_ID, policy.resolve(id))
            assertTrue(policy.visible(id))
            assertTrue(policy.writable(id))
            assertTrue(policy.allows(id))
            assertEquals(0, policy.orderOf(id))
            assertEquals(0, policy.visibleOrderOf(id))
        }
        // Unknown content can be read/edited as Notes, but is not a valid UI destination.
        assertFalse(policy.isDestination(null))
        assertFalse(policy.isDestination("missing"))
    }

    @Test fun singleNotesHiddenOrLockedNeverTakesFastPath() {
        val hiddenNotes = LayerPolicy(LayerRegistry(listOf(notes.copy(visible = false))))
        val lockedNotes = LayerPolicy(LayerRegistry(listOf(notes.copy(locked = true))))
        assertFalse(hiddenNotes.notesOnly)
        assertFalse(hiddenNotes.visible(null))
        assertFalse(lockedNotes.notesOnly)
        assertTrue(lockedNotes.visible("legacy"))
        for (policy in listOf(hiddenNotes, lockedNotes)) {
            assertNull(policy.activeWritable)
            assertFalse(policy.writable(NOTES_LAYER_ID))
            assertFalse(policy.allows(null))
            assertFalse(policy.withScope(LayerScope.ALL_VISIBLE_LAYERS).allows("legacy"))
        }
    }

    @Test fun scopeIsIndependentOfVisibilityAndTypeFilter() {
        val policy = LayerPolicy(registry, "answers")
        assertEquals(LayerScope.THIS_LAYER, policy.scope)
        assertTrue(policy.visible("locked"))
        assertFalse(policy.writable("locked"))
        assertFalse(policy.visible("hidden"))
        assertFalse(policy.writable("hidden"))
        assertTrue(policy.writable("corrections")) // Direct mutation policy does not use lasso scope.
        assertTrue(policy.allows("answers"))
        assertFalse(policy.allows("corrections"))
        assertFalse(policy.allows("hidden"))
        assertFalse(policy.allows("locked"))
        assertFalse(policy.allows("missing"))
        val all = policy.withScope(LayerScope.ALL_VISIBLE_LAYERS)
        assertEquals("answers", all.activeLayerId)
        for (id in listOf("answers", NOTES_LAYER_ID, "corrections", "missing", null)) {
            assertTrue(all.allows(id))
            assertTrue(all.allows(id, typeMatches = true))
            assertFalse(all.allows(id, typeMatches = false))
        }
        assertFalse(all.allows("hidden", typeMatches = true))
        assertFalse(all.allows("locked", typeMatches = true))
        assertEquals(policy, all.withScope(LayerScope.THIS_LAYER))
    }

    @Test fun intersectOriginalTypeFiltersIncludingProtectedAndPenHeldShapes() {
        val eraserPolicy = LayerPolicy(registry, "answers", LayerScope.ALL_VISIBLE_LAYERS)
        val penLine = ShapeElement("ink-shape", 2f, 2f, 4f, 1f, 0f, ShapeKind.LINE, 0, 1f, null, byPen = true, layerId = "answers")
        for (id in registry.layers.map { it.id }) {
            val element = penLine.withLayer(id)
            assertEquals(eraserPolicy.writable(id), eraserPolicy.allows(element.layerId, TargetFilter.INK_ONLY.erases(element)))
            assertFalse(eraserPolicy.allows(element.layerId, TargetFilter.HIGHLIGHTER_ONLY.erases(element)))
            val usualShape = penLine.copy(byPen = false, layerId = id)
            assertFalse(eraserPolicy.allows(usualShape.layerId, TargetFilter.INK_ONLY.erases(usualShape)))
        }
        val page = PdfPageElement("page", 2f, 2f, 4f, 4f, 0f, "a.pdf", 0, layerId = "answers")
        assertFalse(eraserPolicy.allows(page.layerId, TargetFilter.ALL.erases(page)))
        assertTrue(eraserPolicy.allows(page.layerId, TargetFilter.LASSO_DEFAULT.allows(page)))
        assertFalse(eraserPolicy.allows("locked", TargetFilter.INK_ONLY.allowsInk(false)))
        assertFalse(eraserPolicy.allows("hidden", TargetFilter.HIGHLIGHTER_ONLY.allowsInk(true)))
    }

    @Test fun historyCanAccessHiddenButNotLockedLayers() {
        val p = LayerPolicy(registry)
        assertTrue(p.isUnlocked("hidden"))
        assertFalse(p.writable("hidden"))
        assertFalse(p.isUnlocked("locked"))
        assertTrue(p.isUnlocked("answers"))
        assertTrue(p.isUnlocked("legacy"))
        val notesLocked = p.withRegistry(registry.setLayerLocked(NOTES_LAYER_ID, true)!!)
        assertFalse(notesLocked.isUnlocked("legacy"))
        assertFalse(notesLocked.isUnlocked(null))
    }

    @Test fun invalidExplicitDestinationsDoNotBecomeNotes() {
        val policy = LayerPolicy(registry, "answers")
        for (id in listOf("missing", "hidden", "locked", "", null)) {
            assertFalse(policy.isDestination(id))
        }
        for (id in listOf(NOTES_LAYER_ID, "answers", "corrections")) assertTrue(policy.isDestination(id))
    }

    @Test fun activeLayerFallsBackWithoutChangingVisibilityOrLockState() {
        val policy = LayerPolicy(registry, "answers")
        assertEquals("answers", policy.activeWritable)
        val afterHide = policy.withRegistry(registry.setLayerVisible("answers", false)!!)
        assertEquals(NOTES_LAYER_ID, afterHide.activeWritable)
        assertFalse(afterHide.registry.layers.first { it.id == "answers" }.visible)
        val afterLock = afterHide.withRegistry(afterHide.registry.setLayerLocked(NOTES_LAYER_ID, true)!!)
        assertEquals("corrections", afterLock.activeWritable)
        val blocked = afterLock.withRegistry(afterLock.registry.setLayerLocked("corrections", true)!!)
        assertNull(blocked.activeWritable)
        assertTrue(blocked.registry.layers.all { it.locked || !it.visible })
        for (id in blocked.registry.layers.map { it.id }) {
            assertFalse(blocked.writable(id))
            assertFalse(blocked.withScope(LayerScope.ALL_VISIBLE_LAYERS).allows(id))
        }
        val unlocked = blocked.withRegistry(blocked.registry.setLayerLocked("corrections", false)!!)
        assertEquals("corrections", unlocked.activeWritable)
        val afterRemove = unlocked.withRegistry(unlocked.registry.removeLayer("corrections")!!)
        assertNull(afterRemove.activeWritable)
        assertEquals("answers", policy.activeWritable) // original policy immutable
        assertEquals(registry, policy.registry)
    }

    @Test fun registryOrderAndUnknownFallbackAreStableAcrossReorder() {
        val policy = LayerPolicy(registry, "answers")
        assertEquals(0, policy.orderOf("missing"))
        assertEquals(1, policy.orderOf("answers"))
        assertEquals(1, policy.visibleOrderOf("answers"))
        assertEquals(-1, policy.visibleOrderOf("hidden"))
        assertEquals(3, policy.visibleOrderOf("locked"))
        val reordered = registry.moveLayer("answers", 4)!!
        assertEquals(listOf(NOTES_LAYER_ID, "hidden", "locked", "corrections", "answers"), reordered.layers.map { it.id })
        val reorderedPolicy = policy.withRegistry(reordered)
        assertEquals(4, reorderedPolicy.orderOf("answers"))
        assertEquals("answers", reorderedPolicy.activeWritable)
        assertEquals(1, policy.orderOf("answers"))
        val notesMoved = reordered.moveLayer(NOTES_LAYER_ID, 3)!!
        assertEquals(3, policy.withRegistry(notesMoved).orderOf(null))
        assertEquals(3, policy.withRegistry(notesMoved).orderOf("missing"))
    }

    @Test fun registryEditsPreserveIdentityAndOtherFlags() {
        val renamed = registry.renameLayer("hidden", " New name ")!!
        val updated = renamed.layers[2]
        assertEquals(hidden.copy(name = "New name"), updated)
        assertEquals(hidden, registry.layers[2])
        val reveal = renamed.setLayerVisible("hidden", true)!!
        assertEquals(updated.copy(visible = true), reveal.layers[2])
        val lock = reveal.setLayerLocked("hidden", true)!!
        assertEquals(updated.copy(visible = true, locked = true), lock.layers[2])
        assertEquals(registry.layers.filterNot { it.id == "hidden" }, lock.layers.filterNot { it.id == "hidden" })
        assertSame(registry, registry.renameLayer("answers", "Answers"))
        assertSame(registry, registry.setLayerVisible("answers", true))
        assertSame(registry, registry.setLayerLocked("answers", false))
        assertSame(registry, registry.moveLayer("notes", 0))
        // Duplicate names are allowed: identity is the id.
        val sameName = registry.renameLayer("answers", "Notes")!!
        assertEquals(2, sameName.layers.count { it.name == "Notes" })
    }

    @Test fun invalidRegistryEditsDoNotChangeAnything() {
        assertNull(registry.renameLayer("answers", " \t"))
        assertNull(registry.renameLayer("missing", "New name"))
        assertNull(registry.setLayerVisible("missing", true))
        assertNull(registry.setLayerLocked("missing", true))
        assertNull(registry.moveLayer("missing", 1))
        assertNull(registry.moveLayer("answers", -1))
        assertNull(registry.moveLayer("answers", registry.layers.size))
        assertNull(registry.addLayer(LayerDefinition("answers", "Already used")))
        assertNull(registry.addLayer(LayerDefinition("bad id", "Bad")))
        assertNull(registry.addLayer(LayerDefinition("new", "")))
        assertNull(registry.addLayer(LayerDefinition("new", "New"), -1))
        assertNull(registry.removeLayer(NOTES_LAYER_ID))
        assertNull(registry.removeLayer("missing"))
        assertEquals(listOf(notes, answers, hidden, locked, corrections), registry.layers)
    }

    @Test fun removeAndRestoreDefinitionPreservesOrderAndMetadata() {
        val removed = registry.removeLayer("hidden")!!
        val reinserted = removed.addLayer(hidden, 2)!!
        assertEquals(registry, reinserted)
    }

    @Test fun explicitDeletionRejectsNotesLockedAndInvalidDestinations() {
        val p = LayerPolicy(registry, "answers")
        assertTrue(p.canDeleteLayer("answers", NOTES_LAYER_ID))
        assertTrue(p.canDeleteLayer("hidden", "corrections"))
        assertTrue(p.canDeleteLayer("hidden", null)) // deliberate delete is not a canvas tap
        for (source in listOf(NOTES_LAYER_ID, "locked", "missing")) {
            assertFalse(p.canDeleteLayer(source, NOTES_LAYER_ID))
            assertFalse(p.canDeleteLayer(source, null))
        }
        for (destination in listOf("hidden", "locked", "answers", "missing", "")) {
            assertFalse(p.canDeleteLayer("answers", destination))
        }
        val notesLocked = p.withRegistry(registry.setLayerLocked(NOTES_LAYER_ID, true)!!)
        assertFalse(notesLocked.canDeleteLayer("answers", NOTES_LAYER_ID))
        assertTrue(notesLocked.canDeleteLayer("answers", "corrections"))
        assertTrue(notesLocked.registry.layers.first { it.id == NOTES_LAYER_ID }.locked)
    }
}
