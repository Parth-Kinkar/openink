package io.github.parthkinkar.openink.model

/**
 * The registry part of one undoable notebook-wide layer deletion. History restores only
 * the deleted definition, not a stale full registry: renaming, reordering, hiding, or
 * locking another layer is not an undo step and must never be overwritten.
 */
class LayerDeletion private constructor(
    val definition: LayerDefinition,
    private val originalIndex: Int,
    private val before: List<String>,
    private val after: List<String>,
) {
    /** Reinsert the original definition while retaining the current relative order of all others. */
    fun undo(currentRegistry: LayerRegistry): LayerRegistry {
        val layers = currentRegistry.layers
        if (layers.any { it.id == definition.id }) return currentRegistry

        val indexes = layers.withIndex().associate { it.value.id to it.index }
        // Prefer the closest surviving predecessor. If none remains, use the closest
        // surviving successor; both lists are nearest-first. A user may have explicitly
        // reordered them since deletion, so never reorder existing layers to fit old history.
        val left = before.firstNotNullOfOrNull(indexes::get)
        val right = after.firstNotNullOfOrNull(indexes::get)
        val index = left?.plus(1) ?: right ?: originalIndex.coerceIn(0, layers.size)
        return LayerRegistry(layers.toMutableList().apply { add(index, definition) })
    }

    /** Repeat the original deletion alone, leaving any unrelated definitions untouched. */
    fun redo(currentRegistry: LayerRegistry): LayerRegistry {
        val layers = currentRegistry.layers
        if (layers.none { it.id == definition.id }) return currentRegistry
        return LayerRegistry(layers.filterNot { it.id == definition.id })
    }

    companion object {
        /** A permanent or unknown layer cannot produce a deletion history entry. */
        fun capture(registry: LayerRegistry, id: String): LayerDeletion? {
            if (id == NOTES_LAYER_ID) return null
            val index = registry.layers.indexOfFirst { it.id == id }
            if (index < 0) return null
            val ids = registry.layers.map { it.id }
            return LayerDeletion(registry.layers[index], index,
                ids.subList(0, index).asReversed().toList(),
                ids.subList(index + 1, ids.size).toList())
        }
    }
}
