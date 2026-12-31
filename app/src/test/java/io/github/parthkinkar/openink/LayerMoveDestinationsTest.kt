package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.model.*
import org.junit.Assert.*
import org.junit.Test

/** The production picker and the runtime commit share the same destination policy. */
class LayerMoveDestinationsTest {
    private val registry = LayerRegistry(listOf(
        LayerDefinition("notes", "Notes"),
        LayerDefinition("answers", "Answers"),
        LayerDefinition("hidden", "Hidden", visible = false),
        LayerDefinition("locked", "Locked", locked = true),
        LayerDefinition("review", "Review"),
    ))
    private val policy = LayerPolicy(registry, "answers")

    @Test fun onlyPresentWritableNonNoOpDestinationsInRegistryOrder() {
        assertEquals(listOf("notes", "review"), policy.moveDestinations(listOf("answers" to false)))
        assertEquals(listOf("answers", "review"), policy.moveDestinations(listOf(null to false, "legacy-missing" to false)))
        assertEquals(listOf("notes", "answers", "review"), policy.moveDestinations(listOf("notes" to false, "answers" to false)))
        assertEquals(emptyList<String>(), policy.moveDestinations(emptyList()))
        assertEquals(emptyList<String>(), LayerPolicy(LayerRegistry()).moveDestinations(listOf("notes" to false)))
    }

    @Test fun indivisiblyRejectLockedOrHiddenSelectedData() {
        for (other in listOf("hidden" to false, "locked" to false, "notes" to true)) {
            assertTrue(policy.moveDestinations(listOf("answers" to false, other)).isEmpty())
        }
        val nowLocked = policy.withRegistry(registry.setLayerLocked("answers", true)!!)
        assertTrue(nowLocked.moveDestinations(listOf("answers" to false)).isEmpty())
        val nowHidden = policy.withRegistry(registry.setLayerVisible("review", false)!!)
        assertEquals(listOf("notes"), nowHidden.moveDestinations(listOf("answers" to false)))
        // Direct reassignment is independent of eraser/lasso scope.
        assertEquals(policy.moveDestinations(listOf("notes" to false)),
            policy.withScope(LayerScope.ALL_VISIBLE_LAYERS).moveDestinations(listOf("notes" to false)))
    }

    @Test fun onlySameLayerUnprotectedHandwritingCanAutomaticallyFollowTable() {
        assertTrue(policy.canCarryCellInk("answers", "answers", false))
        assertTrue(policy.canCarryCellInk("notes", "legacy-missing", false))
        assertFalse(policy.canCarryCellInk("answers", "answers", true))
        assertFalse(policy.canCarryCellInk("answers", "review", false))
        assertFalse(policy.canCarryCellInk("answers", "locked", false))
        assertFalse(policy.canCarryCellInk("locked", "locked", false))
        assertFalse(policy.canCarryCellInk("hidden", "hidden", false))
        assertFalse(policy.canCarryCellInk("hidden", "answers", false))
        assertFalse(policy.withRegistry(registry.setLayerLocked("notes", true)!!)
            .canCarryCellInk(null, "legacy-missing", false))
    }
}
