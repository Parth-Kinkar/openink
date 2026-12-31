package io.github.parthkinkar.openink.folder

import io.github.parthkinkar.openink.storage.LibraryRepository
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * What this tablet knows about its notes folder (`notes_folder.json`, never backed up or synced).
 * Read and saved while a run changes it, so its collections stand several threads.
 */
class NotesFolderState(
    /** The picked folder, as Android's address for it. */
    val tree: String,
    val label: String,
    var pdfCopies: Boolean = true,
    var lastSaved: Long = 0,
    var error: String? = null,
    /** Just connected: the folder's library may still be another tablet's; it becomes ours. */
    var takeOver: Boolean = true,
    val notebooks: MutableMap<String, Saved> = ConcurrentHashMap(),
    /** Folders made for PDF copies ("Uni/Maths"): removed again when they're empty and not needed. */
    val pdfFolders: MutableSet<String> = ConcurrentHashMap.newKeySet(),
    /** What `library.json`, `tasks.json`, `graph.json` in the folder were last written as. */
    val written: MutableMap<String, String> = ConcurrentHashMap(),
    /**
     * Everything has to be written once more. Before 2.17.2 a notebook saved into one of the
     * [NotesFolderEngine.oldCopies] counted as saved, and the folder in use kept an older version.
     */
    var refresh: Boolean = false,
    /** How many old copies there are; -1: not looked yet. */
    var copies: Int = -1,
) {
    /** One notebook as it is in the folder. */
    data class Saved(
        val title: String,
        /** The version ([io.github.parthkinkar.openink.model.NotebookMeta.modifiedAt]) in the folder. */
        val modifiedAt: Long,
        /** "assets/x.pdf", "recordings/y.m4a". */
        val files: Set<String> = emptySet(),
        /** Where the PDF copy is, and where it would be if nothing else had that name. */
        val pdf: String? = null,
        val pdfWanted: String? = null,
        /** The version the PDF copy shows. */
        val pdfOf: Long = -1,
        /** Layers known to be omitted in the generated PDF (empty in older releases). */
        val pdfHiddenLayers: Set<String> = emptySet(),
        /** Fingerprint of the last generated PDF. A tracked pathname alone cannot authorize
         * deletion after the user replaces the file. Older records have no fingerprint. */
        val pdfFingerprint: String? = null,
    )

    fun toJson(): JSONObject = JSONObject()
        .put("tree", tree).put("label", label).put("pdfCopies", pdfCopies)
        .put("lastSaved", lastSaved).put("error", error ?: JSONObject.NULL).put("takeOver", takeOver)
        .put("notebooks", savedToJson(notebooks)).put("pdfFolders", JSONArray(pdfFolders.sorted()))
        .put("written", JSONObject(written as Map<*, *>)).put("refresh", refresh).put("copies", copies)

    companion object {
        fun parse(o: JSONObject) = NotesFolderState(
            tree = o.getString("tree"), label = o.optString("label"), pdfCopies = o.optBoolean("pdfCopies", true),
            lastSaved = o.optLong("lastSaved"), error = o.text("error"), takeOver = o.optBoolean("takeOver"),
            notebooks = savedFromJson(o.optJSONObject("notebooks")),
            pdfFolders = o.optJSONArray("pdfFolders").texts().toCollection(ConcurrentHashMap.newKeySet()),
            written = o.optJSONObject("written")?.let { w -> w.keys().asSequence().associateWith { w.getString(it) } }.orEmpty().toMap(ConcurrentHashMap()),
            refresh = o.optBoolean("refresh", true), copies = o.optInt("copies", -1),
        )

        fun savedToJson(all: Map<String, Saved>) = JSONObject().apply {
            for ((id, s) in all.toSortedMap()) put(
                id,
                JSONObject().put("title", s.title).put("modifiedAt", s.modifiedAt).put("files", JSONArray(s.files.sorted()))
                    .put("pdf", s.pdf ?: JSONObject.NULL).put("pdfWanted", s.pdfWanted ?: JSONObject.NULL).put("pdfOf", s.pdfOf)
                    .apply { if (s.pdfHiddenLayers.isNotEmpty()) put("pdfHiddenLayers", JSONArray(s.pdfHiddenLayers.sorted())) }
                    .apply { s.pdfFingerprint?.let { put("pdfFingerprint", it) } },
            )
        }

        fun savedFromJson(o: JSONObject?): MutableMap<String, Saved> = ConcurrentHashMap<String, Saved>().apply {
            o?.keys()?.forEach { id ->
                val s = o.getJSONObject(id)
                put(id, Saved(s.optString("title"), s.optLong("modifiedAt"), s.optJSONArray("files").texts().toSet(), s.text("pdf"), s.text("pdfWanted"), s.optLong("pdfOf", -1), s.optJSONArray("pdfHiddenLayers").texts().toSet(), s.text("pdfFingerprint")))
            }
        }

        private fun JSONObject.text(key: String): String? = if (isNull(key)) null else optString(key).ifEmpty { null }
        internal fun JSONArray?.texts(): List<String> = if (this == null) emptyList() else (0 until length()).map { getString(it) }
    }
}

/** Where every PDF copy goes: the library's folders as real folders, with names every system accepts. */
object NotesFolderNames {
    const val DATA = "Openink data (don't edit)"
    const val DELETED = "Deleted"

    /** Without the characters Android, Windows or a NAS refuse, and not too long. */
    fun clean(name: String, fallback: String): String = name
        .map { if (it in "\\/:*?\"<>|" || it.code < 32 || it.code == 127) '_' else it }.joinToString("")
        .trim().take(80).let { if (it.lastOrNull()?.isHighSurrogate() == true) it.dropLast(1) else it }.trimEnd('.', ' ').trimStart('.', ' ').ifEmpty { fallback }

    /** Notebook id → its folders and file name. Same names in one folder get " (2)", oldest first. */
    fun plan(lib: LibraryRepository.State): Map<String, List<String>> {
        val out = HashMap<String, List<String>>()
        val seen = HashSet<String?>()
        fun visit(folderId: String?, path: List<String>) {
            if (!seen.add(folderId) || path.size > 32) return
            val taken = HashSet<String>()
            if (path.isEmpty()) { taken += DATA.lowercase(); taken += DELETED.lowercase() }
            fun free(base: String, ending: String): String {
                var name = base + ending
                var n = 2
                while (!taken.add(name.lowercase())) name = "$base (${n++})$ending"
                return name
            }
            val folders = lib.folders.filter { it.parentId == folderId }.sortedWith(compareBy({ it.createdAt }, { it.id }))
                .map { it.id to free(clean(it.name, "Folder"), "") }
            lib.notebooks.filter { it.folderId == folderId }.sortedWith(compareBy({ it.createdAt }, { it.id }))
                .forEach { out[it.id] = path + free(clean(it.title, "Notebook"), ".pdf") }
            folders.forEach { (id, name) -> visit(id, path + name) }
        }
        visit(null, emptyList())
        // A notebook in a folder that no longer exists: at the top, under a name that can't clash.
        lib.notebooks.filter { it.id !in out }.forEach { out[it.id] = listOf("${clean(it.title, "Notebook")} ${it.id.take(8)}.pdf") }
        return out
    }
}
