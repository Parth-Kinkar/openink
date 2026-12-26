package io.github.parthkinkar.openink.storage

import org.json.JSONObject
import java.io.File

/**
 * Side by side: what was open beside each notebook, on which side and how wide. Kept on this tablet
 * only (`files/split_states.json`), like [ViewStates]. A notebook that never had anything beside it
 * starts with the side, width and page link used last.
 *
 * The small file is read once, on first use; [save] writes it, so call that on [DiskDispatcher].
 */
class SplitStates(private val file: File) {

    data class Split(
        val open: Boolean = false,
        /** The notebook beside it; null = its side notes. */
        val other: String? = null,
        /** The first notebook is on the right (in portrait: at the bottom). */
        val swapped: Boolean = false,
        /** How much of the screen the first notebook takes. */
        val fraction: Float = 0.5f,
        /** The side notes follow the page. */
        val linked: Boolean = true,
    )

    private val map: MutableMap<String, Split> by lazy { read() }

    @Synchronized
    fun get(notebookId: String): Split = map[notebookId] ?: (map[LAST] ?: Split()).copy(open = false, other = null)

    @Synchronized
    fun put(notebookId: String, split: Split) {
        map[notebookId] = split
        map[LAST] = split
    }

    /** Forgets deleted notebooks, also where they were open beside another one. */
    @Synchronized
    fun remove(notebookIds: Collection<String>) {
        val gone = notebookIds.toSet()
        map.keys.removeAll(gone)
        map.filter { it.value.other in gone }.forEach { (id, s) -> map[id] = s.copy(open = false, other = null) }
    }

    fun save() {
        val json = JSONObject()
        val now = synchronized(this) { map.toMap() }
        for ((id, s) in now) json.put(id, JSONObject().put("open", s.open).put("swapped", s.swapped)
            .put("fraction", s.fraction.toDouble()).put("linked", s.linked).apply { s.other?.let { put("other", it) } })
        runCatching { writeAtomically(file) { it.write(json.toString().toByteArray()) } }
    }

    private fun read(): MutableMap<String, Split> {
        val map = mutableMapOf<String, Split>()
        if (file.exists()) runCatching {
            val json = JSONObject(file.readText())
            for (id in json.keys()) {
                val o = json.getJSONObject(id)
                map[id] = Split(
                    o.optBoolean("open"), o.optString("other").ifEmpty { null }, o.optBoolean("swapped"),
                    clamp(o.optDouble("fraction", 0.5).toFloat()), o.optBoolean("linked", true),
                )
            }
        }
        return map
    }

    companion object {
        /** The narrowest a side gets. */
        const val MIN = 0.25f
        private const val LAST = "last"

        fun clamp(fraction: Float) = if (fraction.isNaN()) 0.5f else fraction.coerceIn(MIN, 1 - MIN)
    }
}
