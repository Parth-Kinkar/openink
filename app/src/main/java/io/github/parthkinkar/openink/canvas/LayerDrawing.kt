package io.github.parthkinkar.openink.canvas

import androidx.ink.strokes.Stroke
import io.github.parthkinkar.openink.model.Element
import io.github.parthkinkar.openink.model.LayerPolicy

/** A visible, paint-ordered projection of a single drawing band, bottom to top.
 * Stable within each layer: the original stroke instances and ordering are preserved for InkCache.
 * Layer ordering never changes the existing bands (objects, all highlights, all pen ink, tapes).
 */
internal object LayerDrawing {
    /** Linear stable bucket ordering, retaining no content or per-layer bitmaps between frames. */
    fun indices(policy: LayerPolicy, size: Int, membership: (Int) -> String?): IntArray {
        if (policy.notesOnly) return IntArray(size) { it }
        val ends = IntArray(policy.registry.layers.size)
        val ranks = IntArray(size)
        var count = 0
        for (i in 0 until size) {
            val id = membership(i)
            val rank = policy.visibleOrderOf(id)
            ranks[i] = rank
            if (rank >= 0) { ends[rank]++; count++ }
        }
        var offset = 0
        for (rank in ends.indices) {
            val n = ends[rank]
            ends[rank] = offset
            offset += n
        }
        val result = IntArray(count)
        for (i in ranks.indices) {
            val rank = ranks[i]
            if (rank >= 0) result[ends[rank]++] = i
        }
        return result
    }

    /** Default Notes returns the original list, with no membership lookup, allocation or sort. */
    fun <T> ordered(policy: LayerPolicy, input: List<T>, membership: (T) -> String?): List<T> {
        if (policy.notesOnly || input.isEmpty()) return input
        val order = indices(policy, input.size) { membership(input[it]) }
        if (order.size == input.size && order.indices.all { order[it] == it }) return input
        return List(order.size) { input[order[it]] }
    }

    fun elements(policy: LayerPolicy, input: List<Element>): List<Element> =
        ordered(policy, input, Element::layerId)

    fun strokes(policy: LayerPolicy, input: List<Stroke>): List<Stroke> =
        ordered(policy, input, InkMarks::layerOf)
}

/** A saved link can retain an earlier box even when some of its members are now hidden.
 * For this runtime rollout omit that visual badge until all its members are shown: this
 * neither leaks their geometry, nor changes its saved membership or link destination.
 */
internal class HiddenLinkMembers(private val strokeLinks: Set<String>, private val objects: Set<String>) {
    fun hides(id: String, members: List<String>): Boolean = id in strokeLinks || members.any { it in objects }
}

/** Cache a projection by a short ordered list of immutable input identities. A changed tile or
 * viewport order must rebuild it; equal-but-different instances are intentionally not a hit. */
internal class IdentityInputsMemo<T : Any, R : Any> {
    private var inputs = emptyList<T>()
    private var result: R? = null

    fun get(now: List<T>, make: () -> R): R {
        val cached = result
        if (cached != null && inputs.size == now.size && inputs.indices.all { inputs[it] === now[it] }) return cached
        return make().also {
            inputs = now.toList()
            result = it
        }
    }
}
