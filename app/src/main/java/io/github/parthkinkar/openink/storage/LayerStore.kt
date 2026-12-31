package io.github.parthkinkar.openink.storage

import io.github.parthkinkar.openink.model.LayerDefinition
import io.github.parthkinkar.openink.model.LayerRegistry
import io.github.parthkinkar.openink.model.NOTES_LAYER_ID
import io.github.parthkinkar.openink.model.isLayerId
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The notebook-wide layer list, separate from notebook.json because older editors rewrite that
 * file. The native notebook ZIP includes this file; it contains no ink or objects. A notebook
 * without this file is the usual single, visible, unlocked Notes layer.
 *
 * Like the other notebook stores, writes belong on [DiskDispatcher].
 */
object LayerStore {
    const val FILE_NAME = "layers.json"
    private const val VERSION = 1
    private const val MAX_BYTES = 8L * 1024 * 1024
    private val default = LayerRegistry()

    fun read(notebookDir: File): LayerRegistry {
        val file = File(notebookDir, FILE_NAME)
        if (!file.isFile || file.length() > MAX_BYTES) return default
        return runCatching { decode(file.readText()) }.getOrDefault(default)
    }

    /** Used by generated-PDF sync so an older, unfiltered copy isn't mistaken for a current one. */
    fun hiddenLayerIds(notebookDir: File): Set<String> =
        read(notebookDir).layers.filterNot { it.visible }.mapTo(HashSet()) { it.id }

    /** Omit metadata entirely for an ordinary Notes-only notebook (including new/legacy notes). */
    fun write(notebookDir: File, registry: LayerRegistry) {
        val file = File(notebookDir, FILE_NAME)
        if (registry == default) {
            check(!file.exists() || file.delete()) { "Could not remove ${file.name}" }
            return
        }
        val bytes = encode(registry).toByteArray(Charsets.UTF_8)
        check(bytes.size.toLong() <= MAX_BYTES) { "Layer definitions too large" }
        writeAtomically(file) { it.write(bytes) }
    }

    private fun encode(registry: LayerRegistry): String = JSONObject()
        .put("version", VERSION)
        .put("layers", JSONArray(registry.layers.map { layer ->
            JSONObject()
                .put("id", layer.id)
                .put("name", layer.name)
                .apply {
                    if (!layer.visible) put("visible", false)
                    if (layer.locked) put("locked", true)
                }
        }))
        .toString()

    private fun decode(text: String): LayerRegistry {
        val entries = JSONObject(text).optJSONArray("layers") ?: return default
        val definitions = ArrayList<LayerDefinition>()
        val seen = HashSet<String>()
        for (i in 0 until entries.length()) {
            val o = entries.optJSONObject(i) ?: continue
            val id = o.opt("id") as? String ?: continue
            if (!isLayerId(id) || !seen.add(id)) continue
            // Keep the id even if its name is damaged; losing it would strand otherwise valid ink.
            val name = (o.opt("name") as? String)?.takeIf { it.isNotBlank() }
                ?: if (id == NOTES_LAYER_ID) "Notes" else id
            definitions += LayerDefinition(
                id = id, name = name,
                visible = o.opt("visible") as? Boolean ?: true,
                locked = o.opt("locked") as? Boolean ?: false,
            )
        }
        if (NOTES_LAYER_ID !in seen) definitions.add(0, LayerDefinition(NOTES_LAYER_ID, "Notes"))
        return LayerRegistry(definitions)
    }
}
