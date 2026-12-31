package io.github.parthkinkar.openink.model

/**
 * Undo is notebook-wide, but locking a layer also protects events already in history. If any
 * affected layer is now locked, the entire history step must wait (the stack is not shortened).
 * Visibility alone does not prevent deliberate Undo/Redo. For an undo of layer deletion, the
 * layer's missing definition is known from the history entry, not guessed as Notes.
 */
internal object LayerHistory {
    fun allowed(registry: LayerRegistry, affectedIds: Sequence<String>, deletion: LayerDeletion? = null): Boolean {
        val definitions = registry.layers.associateBy { it.id }
        fun unlocked(id: String): Boolean {
            val definition = definitions[id]
                ?: deletion?.definition?.takeIf { it.id == id }
                ?: definitions.getValue(NOTES_LAYER_ID)
            return !definition.locked
        }
        return (deletion == null || unlocked(deletion.definition.id)) && affectedIds.all(::unlocked)
    }

    /** Restore original stack positions in an already-filtered mutable content list. */
    fun <T> restore(list: MutableList<T>, add: List<T>, position: (T) -> Int?) {
        for (item in add.sortedBy { position(it) ?: Int.MAX_VALUE }) {
            list.add((position(item) ?: list.size).coerceIn(0, list.size), item)
        }
    }
}
