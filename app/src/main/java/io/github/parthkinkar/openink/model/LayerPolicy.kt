package io.github.parthkinkar.openink.model

/** A single layer scope shared by the eraser and lasso, independent of their type filters. */
enum class LayerScope { THIS_LAYER, ALL_VISIBLE_LAYERS }

/**
 * Read-only policy for one notebook's current layer state. Resolve missing legacy membership to
 * Notes, but never treat an unknown id as an explicit edit destination. Lookups are constant-time;
 * the policy is rebuilt on a layer change, not during a pen gesture.
 */
class LayerPolicy(
    val registry: LayerRegistry,
    requestedActiveId: String? = NOTES_LAYER_ID,
    val scope: LayerScope = LayerScope.THIS_LAYER,
) {
    private data class Entry(val layer: LayerDefinition, val index: Int) {
        val writable get() = layer.visible && !layer.locked
    }

    private val entries = registry.layers.withIndex().associate { it.value.id to Entry(it.value, it.index) }
    private val notes = entries.getValue(NOTES_LAYER_ID)
    private fun entry(id: String?): Entry = id?.let { entries[it] } ?: notes

    /** The ordinary Notes-only editing/rendering path needs no per-item lookup or reordering. */
    val notesOnly = registry.layers.singleOrNull()?.let { it.visible && !it.locked } == true

    /** Explicitly selected layer if still usable, otherwise the first visible unlocked layer. */
    val activeLayerId: String? = requestedActiveId?.takeIf(::isDestination)
        ?: registry.layers.firstOrNull { it.visible && !it.locked }?.id

    val activeWritable: String? get() = activeLayerId

    fun resolve(id: String?): String = if (notesOnly) NOTES_LAYER_ID else entry(id).layer.id

    /** Visibility of content, not editability: locked visible content is still shown. */
    fun visible(id: String?): Boolean = notesOnly || entry(id).layer.visible

    /** Mutation permission for content; independent of the eraser/lasso scope. */
    fun writable(id: String?): Boolean = notesOnly || entry(id).writable

    /** History may restore/edit hidden content, but may not edit a currently locked layer. */
    fun isUnlocked(id: String?): Boolean = notesOnly || !entry(id).layer.locked

    /** Scope permission for eraser/lasso content. A locked or hidden layer never matches. */
    fun allows(id: String?): Boolean {
        if (notesOnly) return true
        val entry = entry(id)
        return entry.writable && (scope == LayerScope.ALL_VISIBLE_LAYERS || entry.layer.id == activeWritable)
    }

    /** Intersect layer scope with an existing eraser or lasso type decision. */
    fun allows(id: String?, typeMatches: Boolean): Boolean = typeMatches && allows(id)

    // Readable aliases for consumers that aren't tool/filter implementations.
    fun isVisible(id: String?): Boolean = visible(id)
    fun isWritable(id: String?): Boolean = writable(id)
    fun canTarget(id: String?): Boolean = allows(id)
    fun canTarget(id: String?, typeMatches: Boolean): Boolean = allows(id, typeMatches)

    /** Position in the stable registry order, with the same fallback as rendering membership. */
    fun orderOf(id: String?): Int = if (notesOnly) 0 else entry(id).index

    /** The draw rank of visible content, or -1 if hidden; locked visible content still draws. */
    fun visibleOrderOf(id: String?): Int = if (notesOnly) 0 else entry(id).let { if (it.layer.visible) it.index else -1 }

    /** A deliberate selection/move/paste destination must exist, be visible and be unlocked. */
    fun isDestination(id: String?): Boolean = id != null && entries[id]?.writable == true

    /** Offer only real changes, and never allow a move to override an individual or layer lock. */
    internal fun moveDestinations(picked: List<Pair<String?, Boolean>>): List<String> {
        if (picked.isEmpty() || picked.any { (id, locked) -> locked || !isWritable(id) }) return emptyList()
        val sources = picked.mapTo(HashSet()) { (id, _) -> resolve(id) }
        return registry.layers.mapNotNull { layer ->
            layer.id.takeIf { isDestination(it) && (sources.size > 1 || it !in sources) }
        }
    }

    /** An automatic table edit must not move or remove protected or other-layer handwriting. */
    internal fun canCarryCellInk(tableLayer: String?, inkLayer: String?, individuallyLocked: Boolean): Boolean =
        !individuallyLocked && isWritable(tableLayer) && isWritable(inkLayer) && resolve(tableLayer) == resolve(inkLayer)

    /**
     * Deliberate layer deletion is separate from the eraser scope. Never remove Notes, move to the
     * same layer, silently unlock a layer, or interpret an invalid destination as Notes.
     * A null destination means an explicitly confirmed destructive deletion.
     */
    fun canDeleteLayer(id: String, destination: String?): Boolean =
        id != NOTES_LAYER_ID && entries[id]?.layer?.locked == false &&
            (destination == null || destination != id && isDestination(destination))

    fun withRegistry(registry: LayerRegistry) = LayerPolicy(registry, activeWritable, scope)
    fun withActive(id: String?) = LayerPolicy(registry, id, scope)
    fun withScope(scope: LayerScope) = LayerPolicy(registry, activeWritable, scope)

    override fun equals(other: Any?): Boolean =
        other is LayerPolicy && registry == other.registry && activeWritable == other.activeWritable && scope == other.scope

    override fun hashCode(): Int = (31 * registry.hashCode() + (activeWritable?.hashCode() ?: 0)) * 31 + scope.hashCode()
}

/** Registry edits only change definitions, never content memberships or unrelated view state. */
fun LayerRegistry.addLayer(layer: LayerDefinition, index: Int = layers.size): LayerRegistry? {
    if (!isLayerId(layer.id) || layer.name.isBlank() || index !in 0..layers.size ||
        layers.any { it.id == layer.id }) return null
    return LayerRegistry(layers.toMutableList().apply { add(index, layer) })
}

private inline fun LayerRegistry.editLayer(id: String, edit: (LayerDefinition) -> LayerDefinition): LayerRegistry? {
    val index = layers.indexOfFirst { it.id == id }
    if (index == -1) return null
    val updated = edit(layers[index])
    if (updated == layers[index]) return this
    return LayerRegistry(layers.toMutableList().apply { set(index, updated) })
}

fun LayerRegistry.renameLayer(id: String, name: String): LayerRegistry? {
    val trimmed = name.trim()
    if (trimmed.isBlank()) return null
    return editLayer(id) { it.copy(name = trimmed) }
}

fun LayerRegistry.setLayerVisible(id: String, visible: Boolean): LayerRegistry? =
    editLayer(id) { it.copy(visible = visible) }

fun LayerRegistry.setLayerLocked(id: String, locked: Boolean): LayerRegistry? =
    editLayer(id) { it.copy(locked = locked) }

/** Move a layer to an absolute index in the resulting registry. No existing id is rewritten. */
fun LayerRegistry.moveLayer(id: String, toIndex: Int): LayerRegistry? {
    val fromIndex = layers.indexOfFirst { it.id == id }
    if (fromIndex == -1 || toIndex !in layers.indices) return null
    if (fromIndex == toIndex) return this
    return LayerRegistry(layers.toMutableList().apply { val layer = removeAt(fromIndex); add(toIndex, layer) })
}

/**
 * Delete only the definition; caller must first handle all notebook content in one transaction.
 * The source must be known and permanent Notes cannot be removed.
 */
fun LayerRegistry.removeLayer(id: String): LayerRegistry? {
    if (id == NOTES_LAYER_ID || layers.none { it.id == id }) return null
    return LayerRegistry(layers.filterNot { it.id == id })
}
