package io.github.parthkinkar.openink.settings

/** How one sync run treats the saved settings in Drive: each device writes only its own file. */
object SettingsSync {

    data class RemoteFile(val id: String, val deviceId: String, val md5: String?, val size: Long)

    /** The settings files in Drive. */
    interface Remote {
        val files: List<RemoteFile>
        fun text(id: String): String
        fun upload(text: String, name: String, existingId: String?): RemoteFile
        /** Moves a file to Drive's bin (fine if it's gone already). */
        fun trash(id: String)
    }

    /** A file in Drive and what's in it; [set] is null when it can't be read. */
    data class Entry(val id: String, val deviceId: String, val md5: String?, val set: SettingsSet?)

    /** [pushed] = the signature of this device's set as it's in Drive now. */
    data class Result(val entries: List<Entry>, val pushed: String?)

    /**
     * [mine] = this device's settings now, or null while saving is off. They go up when they
     * differ from [pushed]; a set that was deleted on another device therefore stays away until
     * something changes here.
     */
    fun run(remote: Remote, deviceId: String, known: List<Entry>, deleted: Set<String>, pushed: String?, mine: SettingsSet?): Result {
        remote.files.filter { it.id in deleted }.forEach { remote.trash(it.id) }
        val files = remote.files.filter { it.id !in deleted }
        val own = files.firstOrNull { it.deviceId == deviceId }
        val signature = mine?.signature()
        val uploading = mine != null && signature != pushed
        val entries = files.filter { !(uploading && it.id == own?.id) }.map { f ->
            known.firstOrNull { it.id == f.id && it.md5 != null && it.md5 == f.md5 }
                ?: Entry(f.id, f.deviceId, f.md5, if (f.size > SettingsSet.MAX_BYTES) null else SettingsSet.read(remote.text(f.id)))
        }
        if (mine == null || !uploading) return Result(entries, pushed)
        val sent = remote.upload(mine.toJson().toString(1), "settings (${mine.name.replace('/', '-')}).json", own?.id)
        return Result(entries + Entry(sent.id, deviceId, sent.md5, mine), signature)
    }
}
