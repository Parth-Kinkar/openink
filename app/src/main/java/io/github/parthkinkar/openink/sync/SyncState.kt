package io.github.parthkinkar.openink.sync

import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * What sync remembers between runs (saved as `files/sync.json`). Only exists while Drive sync is
 * switched on; disconnecting deletes it (deletes not sent yet live on in [DeletedWhileOff]).
 */
class SyncState(
    /** Google account the notes go to. */
    var account: String,
    /** Drive folders: "Openink", its hidden-ish data folder, and the assets folder inside that. */
    var rootId: String? = null,
    var dataId: String? = null,
    var assetsId: String? = null,
    /** Last successful sync (ms), and the last problem, if the latest run failed. */
    var lastSync: Long = 0,
    var lastError: String? = null,
    /** The library's [LibraryRepository.State.rev] last uploaded, and the checksum of Drive's copy last seen. */
    var pushedRev: Long = -1,
    var libraryMd5: String? = null,
    /** The task store's rev last uploaded, and the checksum of Drive's `tasks.json` last seen. */
    var pushedTasksRev: Long = -1,
    var tasksMd5: String? = null,
    /** The same for the graph choices (`graph.json`). */
    var pushedGraphRev: Long = -1,
    var graphMd5: String? = null,
    /** The same for the user's own page templates (`templates.json`). */
    var pushedTemplatesRev: Long = -1,
    var templatesMd5: String? = null,
    /** The same for the user's own fonts (`fonts.json`). */
    var pushedFontsRev: Long = -1,
    var fontsMd5: String? = null,
    /** The same for the focus sessions (`focus_history.json`). */
    var pushedFocusRev: Long = -1,
    var focusMd5: String? = null,
    /** Notebooks deleted here that still have to be moved to Drive's bin (added from the main thread during a run). */
    val pendingDeletes: MutableSet<String> = ConcurrentHashMap.newKeySet(),
    /** Ids deleted on any device, kept in Drive's library copy so other devices delete them too. */
    val tombstones: MutableSet<String> = ConcurrentHashMap.newKeySet(),
    val notebooks: MutableMap<String, Synced> = ConcurrentHashMap(),
    /** Library folder id → Drive folder id, for the folders of PDF copies. */
    val pdfFolders: MutableMap<String, String> = ConcurrentHashMap(),
    /**
     * Folder and tag ids in the library as last synced, so a folder or tag missing here at the next
     * run is known to be deleted here (not new on another device). Null until the first run that
     * records it (older versions didn't).
     */
    var syncedItems: Set<String>? = null,
    /** Folders and tags the user deleted here that Drive's library copy doesn't know about yet. */
    val deletedItems: MutableSet<String> = ConcurrentHashMap.newKeySet(),
    /** The upload under way when the last run stopped, so the next run carries on from there. */
    var upload: PendingUpload? = null,
) {
    /**
     * An upload that may have been cut off: [key] says what it is (e.g. "pdf:<notebookId>"),
     * [session] is Drive's upload address, [file] the local file being sent (kept until done),
     * [version] which version of it (a notebook's modifiedAt, or an asset's size and date).
     */
    class PendingUpload(val key: String, val session: String, val file: String, val size: Long, val version: String)

    /** One notebook as last synced. */
    class Synced(
        var zipId: String?,
        var pdfId: String?,
        /** The notebook's modifiedAt here when it was last uploaded or downloaded. */
        var localModifiedAt: Long,
        /** The version stamp of Drive's copy at that time. */
        var remoteStamp: String?,
        /** Asset files already in Drive. */
        val assets: MutableSet<String> = ConcurrentHashMap.newKeySet(),
        /** How Drive's PDF copy was drawn: with the page template, or plain (older records: template). */
        var pdfPlain: Boolean = false,
        /** The [localModifiedAt] Drive's PDF copy shows (behind it = the PDF copy still has to go up). */
        var pdfOf: Long = localModifiedAt,
        /** [io.github.parthkinkar.openink.settings.DrivePdfQuality] of the PDF copy (older records: FULL). */
        var pdfQuality: String = "FULL",
        /** Sound files of recordings that are both in Drive and on this device. */
        val recordings: MutableSet<String> = ConcurrentHashMap.newKeySet(),
        /** Layers known to be omitted in the generated PDF (empty in older releases). */
        var pdfHiddenLayers: Set<String> = emptySet(),
    )

    fun toJson(): JSONObject = JSONObject()
        .put("account", account)
        .put("rootId", rootId).put("dataId", dataId).put("assetsId", assetsId)
        .put("lastSync", lastSync).put("lastError", lastError)
        .put("pushedRev", pushedRev).put("libraryMd5", libraryMd5)
        .put("pushedTasksRev", pushedTasksRev).put("tasksMd5", tasksMd5)
        .put("pushedGraphRev", pushedGraphRev).put("graphMd5", graphMd5)
        .put("pushedTemplatesRev", pushedTemplatesRev).put("templatesMd5", templatesMd5)
        .put("pushedFontsRev", pushedFontsRev).put("fontsMd5", fontsMd5)
        .put("pushedFocusRev", pushedFocusRev).put("focusMd5", focusMd5)
        .put("pendingDeletes", JSONArray(pendingDeletes.toList()))
        .put("tombstones", JSONArray(tombstones.toList()))
        .put("pdfFolders", JSONObject(pdfFolders as Map<*, *>))
        .put("syncedItems", syncedItems?.let { JSONArray(it.toList()) })
        .put("deletedItems", JSONArray(deletedItems.toList()))
        .put("upload", upload?.let { JSONObject().put("key", it.key).put("session", it.session).put("file", it.file).put("size", it.size).put("version", it.version) })
        .put("notebooks", JSONObject().apply {
            for ((id, n) in notebooks) put(id, JSONObject()
                .put("zipId", n.zipId).put("pdfId", n.pdfId)
                .put("localModifiedAt", n.localModifiedAt).put("remoteStamp", n.remoteStamp)
                .put("assets", JSONArray(n.assets.toList())).put("pdfPlain", n.pdfPlain).put("pdfOf", n.pdfOf).put("pdfQuality", n.pdfQuality)
                .put("recordings", JSONArray(n.recordings.toList()))
                .apply { if (n.pdfHiddenLayers.isNotEmpty()) put("pdfHiddenLayers", JSONArray(n.pdfHiddenLayers.sorted())) })
        })

    companion object {
        fun parse(o: JSONObject) = SyncState(
            account = o.getString("account"),
            rootId = o.str("rootId"), dataId = o.str("dataId"), assetsId = o.str("assetsId"),
            lastSync = o.optLong("lastSync"), lastError = o.str("lastError"),
            pushedRev = o.optLong("pushedRev", -1), libraryMd5 = o.str("libraryMd5"),
            pushedTasksRev = o.optLong("pushedTasksRev", -1), tasksMd5 = o.str("tasksMd5"),
            pushedGraphRev = o.optLong("pushedGraphRev", -1), graphMd5 = o.str("graphMd5"),
            pushedTemplatesRev = o.optLong("pushedTemplatesRev", -1), templatesMd5 = o.str("templatesMd5"),
            pushedFontsRev = o.optLong("pushedFontsRev", -1), fontsMd5 = o.str("fontsMd5"),
            pushedFocusRev = o.optLong("pushedFocusRev", -1), focusMd5 = o.str("focusMd5"),
            pendingDeletes = ConcurrentHashMap.newKeySet<String>().apply { addAll(o.strings("pendingDeletes")) },
            tombstones = ConcurrentHashMap.newKeySet<String>().apply { addAll(o.strings("tombstones")) },
            notebooks = o.optJSONObject("notebooks")?.let { all ->
                all.keys().asSequence().associateWith { id ->
                    val n = all.getJSONObject(id)
                    val modified = n.optLong("localModifiedAt")
                    Synced(n.str("zipId"), n.str("pdfId"), modified, n.str("remoteStamp"),
                        ConcurrentHashMap.newKeySet<String>().apply { addAll(n.strings("assets")) }, n.optBoolean("pdfPlain"),
                        // Older records only finished a notebook once its PDF copy was up too.
                        n.optLong("pdfOf", modified), n.optString("pdfQuality", "FULL"),
                        ConcurrentHashMap.newKeySet<String>().apply { addAll(n.strings("recordings")) }, n.strings("pdfHiddenLayers").toSet())
                }.let { ConcurrentHashMap(it) }
            } ?: ConcurrentHashMap(),
            pdfFolders = o.optJSONObject("pdfFolders")?.let { m -> ConcurrentHashMap(m.keys().asSequence().associateWith { m.getString(it) }) }
                ?: ConcurrentHashMap(),
            deletedItems = ConcurrentHashMap.newKeySet<String>().apply { addAll(o.strings("deletedItems")) },
            upload = o.optJSONObject("upload")?.let { u ->
                PendingUpload(u.getString("key"), u.getString("session"), u.getString("file"), u.getLong("size"), u.getString("version"))
            },
            syncedItems = if (o.has("syncedItems") && !o.isNull("syncedItems")) o.strings("syncedItems").toSet() else null,
        )

        private fun JSONObject.str(key: String): String? = if (isNull(key)) null else optString(key).ifEmpty { null }
        private fun JSONObject.strings(key: String): List<String> =
            optJSONArray(key)?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
    }
}
