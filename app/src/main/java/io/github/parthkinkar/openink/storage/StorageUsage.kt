package io.github.parthkinkar.openink.storage

import android.content.Context
import android.os.StatFs
import java.io.File

/**
 * What Openink keeps on this tablet, for Settings → Storage & privacy. Every file in the app's
 * data folder is counted once, in the first kind its path matches; whatever matches none is
 * "Other app data" (settings, the clipboard history, sync's temporary files…).
 */
data class StorageUsage(
    val notebooks: Long = 0,
    val pdfsAndPictures: Long = 0,
    val aiModels: Long = 0,
    val handwriting: Long = 0,
    val focusSounds: Long = 0,
    val cache: Long = 0,
    val other: Long = 0,
    val free: Long = 0,
) {
    val total get() = notebooks + pdfsAndPictures + aiModels + handwriting + focusSounds + cache + other
}

object StorageScanner {
    /** Cache folders that something else manages: sync's resumable upload, the AI model's compiled cache. */
    private val keptCacheDirs = setOf("sync", "litertlm")

    /** Walks the whole data folder (call on a background thread; a few hundred ms for a big library). */
    fun scan(context: Context): StorageUsage {
        val data = context.filesDir.parentFile ?: return StorageUsage()
        val files = context.filesDir.canonicalPath
        val noBackup = context.noBackupFilesDir.canonicalPath
        val cache = context.cacheDir.canonicalPath
        val library = "$files/library"
        var u = StorageUsage()
        fun add(path: String, size: Long) {
            val lower = path.lowercase()
            u = when {
                path.startsWith("$library/") && "/assets/" in path -> u.copy(pdfsAndPictures = u.pdfsAndPictures + size)
                path.startsWith("$files/elements/") -> u.copy(pdfsAndPictures = u.pdfsAndPictures + size)
                path.startsWith("$library/") -> u.copy(notebooks = u.notebooks + size)
                path.startsWith("$noBackup/models/") || path.startsWith("$cache/litertlm/") -> u.copy(aiModels = u.aiModels + size)
                path.startsWith("$noBackup/focus_sounds/") || path.startsWith("$files/focus_sounds/") -> u.copy(focusSounds = u.focusSounds + size)
                path.startsWith("$files/search/") || "mlkit" in lower || "digitalink" in lower || "digital_ink" in lower ->
                    u.copy(handwriting = u.handwriting + size)
                path.startsWith("$cache/") && path.removePrefix("$cache/").substringBefore('/') !in keptCacheDirs ->
                    u.copy(cache = u.cache + size)
                else -> u.copy(other = u.other + size)
            }
        }
        data.listFiles()?.forEach { top ->
            if (top.name == "lib" || top.name == "code_cache") return@forEach
            top.walkTopDown().onFail { _, _ -> }.forEach { f -> if (f.isFile) add(f.canonicalPath, f.length()) }
        }
        val free = runCatching { StatFs(context.filesDir.path).availableBytes }.getOrDefault(0L)
        return u.copy(free = free)
    }

    /**
     * Deletes the cache Openink can rebuild: shared-file copies, thumbnails, a finished or stale
     * update download. Keeps sync's resumable upload and the AI model's compiled cache, and the
     * update folder while [keepUpdates] (a download running or waiting to install).
     */
    fun clearCache(context: Context, keepUpdates: Boolean) {
        context.cacheDir.listFiles()?.forEach { f ->
            if (f.name in keptCacheDirs || (keepUpdates && f.name == "updates")) return@forEach
            f.deleteRecursively()
        }
    }
}
