package io.github.parthkinkar.openink.ui

import io.github.parthkinkar.openink.model.LayerDefinition
import io.github.parthkinkar.openink.model.LayerPolicy
import io.github.parthkinkar.openink.model.LayerRegistry
import io.github.parthkinkar.openink.model.NOTES_LAYER_ID
import io.github.parthkinkar.openink.model.moveLayer

/** Show the topmost drawing layer first. Registry order itself is bottom to top. */
internal fun layerPanelOrder(registry: LayerRegistry): List<LayerDefinition> = registry.layers.asReversed()

/** Reordering follows what the user sees in the panel, not the underlying storage order. */
internal fun layerPanelMove(registry: LayerRegistry, id: String, up: Boolean): LayerRegistry? {
    val at = registry.layers.indexOfFirst { it.id == id }
    if (at < 0) return null
    return registry.moveLayer(id, at + if (up) 1 else -1)
}

/** A safe default, never an automatic unlock or a hidden target. */
internal fun layerDeleteDestinations(policy: LayerPolicy, id: String): List<LayerDefinition> =
    policy.registry.layers.filter { policy.canDeleteLayer(id, it.id) }

internal fun layerDeleteDefault(destinations: List<LayerDefinition>): String? =
    destinations.firstOrNull { it.id == NOTES_LAYER_ID }?.id ?: destinations.firstOrNull()?.id

internal fun layerSummary(policy: LayerPolicy): String =
    if (policy.notesOnly && policy.registry.layers.single().name == "Notes") "Organize your writing"
    else policy.registry.layers.firstOrNull { it.id == policy.activeWritable }?.name
        ?.let { if (policy.registry.layers.size == 1) it else "$it · ${policy.registry.layers.size} layers" } ?: "No editable layer"

/** The open move dialog belongs to this exact selection and layer state. */
internal data class LayerMoveRequest(val layerRevision: Int, val selection: Int, val shape: Int, val table: Int)

/** Tracks whether a registry edit actually changes the read projection. */
internal class LayerReadVisibilityRevision {
    var key: String = ""
        private set

    /** Establish the loaded registry as the baseline without raising a visibility event. */
    fun reset(key: String) { this.key = key }

    fun update(key: String): Boolean {
        if (this.key == key) return false
        this.key = key
        return true
    }
}
