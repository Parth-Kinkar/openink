package io.github.parthkinkar.openink.canvas

import io.github.parthkinkar.openink.model.Element

/**
 * Where the objects of each region lay before an eraser swipe, so undo puts what was erased back in
 * its place among the others (under or over them). [note] must be called before the first change.
 */
internal class EraseOrder {
    private val before = HashMap<String, Map<String, Int>>()

    fun note(key: String, elements: List<Element>) {
        if (key !in before) before[key] = elements.withIndex().associate { (i, e) -> e.id to i }
    }

    /** What went, from the bottom up: put back in this order at [positions], each lands where it was. */
    fun sorted(key: String, removed: List<Element>): List<Element> {
        val at = before[key] ?: return removed
        return removed.sortedBy { at[it.id] ?: Int.MAX_VALUE }
    }

    fun positions(key: String, removed: List<Element>): Map<String, Int> {
        val at = before[key] ?: return emptyMap()
        return removed.mapNotNull { e -> at[e.id]?.let { e.id to it } }.toMap()
    }

    fun clear() = before.clear()

    companion object {
        /** Where [added] lie in [now], with the lowest first. */
        fun after(now: List<Element>, added: List<Element>): Pair<List<Element>, Map<String, Int>> {
            val at = now.withIndex().associate { (i, e) -> e.id to i }
            return added.sortedBy { at[it.id] ?: Int.MAX_VALUE } to added.mapNotNull { e -> at[e.id]?.let { e.id to it } }.toMap()
        }
    }
}

/**
 * The stroke equivalent of [EraseOrder]. Capture each region once, before its first stroke
 * removal or insertion; record only the positions of originals removed and final pieces added.
 * Stroke instances are identities and are not mutated by an eraser swipe.
 */
internal class EraseStrokeOrder<T> {
    private val before = HashMap<String, Map<T, Int>>()

    fun note(key: String, strokes: List<T>) {
        if (key !in before) before[key] = strokes.withIndex().associate { (i, stroke) -> stroke to i }
    }

    fun positions(key: String, removed: List<T>): Map<T, Int> {
        val at = before[key] ?: return emptyMap()
        return removed.mapNotNull { stroke -> at[stroke]?.let { stroke to it } }.toMap()
    }

    fun clear() = before.clear()

    companion object {
        /** Positions of the final pieces that survived the whole swipe, not intermediate pieces. */
        fun <T> after(now: List<T>, added: List<T>): Map<T, Int> {
            if (added.isEmpty()) return emptyMap()
            val additions = added.toHashSet()
            return now.withIndex().mapNotNull { (index, stroke) ->
                if (stroke in additions) stroke to index else null
            }.toMap()
        }
    }
}
