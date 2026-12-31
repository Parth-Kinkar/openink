package io.github.parthkinkar.openink.ui

import io.github.parthkinkar.openink.model.LayerRegistry

/**
 * Called on the notebook's serial disk dispatcher. New layer ids must exist before a saved
 * region can refer to them. Removed definitions remain until their regions have been saved.
 * This also covers a save that combines both. Every individual file keeps its atomic-write
 * guarantee; this ordering avoids dangling membership on interruption, not a multi-file WAL.
 */
internal fun saveLayersAroundRegions(
    layers: LayerRegistry?,
    read: () -> LayerRegistry,
    write: (LayerRegistry) -> Unit,
    saveRegions: () -> Unit,
) {
    if (layers == null) { saveRegions(); return } // no additional disk work for ordinary ink saves
    val previous = read()
    val existing = previous.layers.mapTo(HashSet()) { it.id }
    val expanded = LayerRegistry(previous.layers + layers.layers.filterNot { it.id in existing })
    if (expanded != previous) write(expanded)
    saveRegions()
    if (layers != expanded) write(layers)
}

/** Main-thread revisions for registry changes, including saves in flight on the disk dispatcher.
 * An enqueued save is not a successful save; don't omit its registry from a newer queued save. */
internal class LayerSaveRevisions {
    private var wanted = 0L
    private var confirmed = 0L

    fun changed() { wanted++ }
    fun capture(): Long? = wanted.takeUnless { it == confirmed }
    fun persisted(revision: Long?) {
        if (revision != null) confirmed = maxOf(confirmed, revision)
    }
}

/** Region keys and other dirty bits captured on the main thread, never references to old content. */
internal data class LayerSaveFootprint(
    val regions: Set<String>,
    val structure: Boolean,
    val thumbnail: Boolean,
) {
    fun plus(other: LayerSaveFootprint) = LayerSaveFootprint(
        regions + other.regions, structure || other.structure, thumbnail || other.thumbnail,
    )
}

/** If a layer definition is going away, include all still-pending region writes in this new
 * snapshot. A preceding save can fail before its main-thread error handler has returned its
 * keys; without this union, the newer job might remove a definition while old region files
 * still reference it. Only remember keys, so the caller reads the newest data each time. */
internal class LayerSaveInFlight {
    private val outstanding = LinkedHashMap<Long, LayerSaveFootprint>()
    private var sequence = 0L

    fun current(current: LayerSaveFootprint, registryUnconfirmed: Boolean): LayerSaveFootprint =
        if (registryUnconfirmed) outstanding.values.fold(current, LayerSaveFootprint::plus) else current

    fun queued(footprint: LayerSaveFootprint): Long = (++sequence).also { outstanding[it] = footprint }
    fun done(id: Long) { outstanding.remove(id) }
}
