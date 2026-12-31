package io.github.parthkinkar.openink.storage

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.File
import java.io.OutputStream
import java.util.concurrent.Executors

/**
 * Every disk write runs on this one background thread, in order. That means two saves of the same
 * file can never overlap, and the main (UI) thread never waits on storage.
 */
val DiskDispatcher: CoroutineDispatcher =
    Executors.newSingleThreadExecutor { r -> Thread(r, "openink-disk") }.asCoroutineDispatcher()

/**
 * Runs long work that only reads notebooks (exports) on a background thread, once the saves asked
 * for so far are written. Never run it on [DiskDispatcher] itself: that blocks opening and saving
 * notes until it's done.
 */
suspend fun <T> afterSaves(block: suspend CoroutineScope.() -> T): T {
    withContext(DiskDispatcher) {}
    // Save jobs hand their successful/failed layer fences and metadata back to Main
    // after writing files. On a background caller the disk barrier can complete
    // before that earlier Main callback. Settle it before export/derived read guards.
    withContext(Dispatchers.Main) {}
    return withContext(Dispatchers.IO, block)
}

/**
 * Writes [file] safely: data goes to a temporary file first, which then replaces the real one.
 * A crash or power loss mid-save leaves the previous version intact instead of a half-written file.
 */
fun writeAtomically(file: File, write: (OutputStream) -> Unit) {
    file.parentFile?.mkdirs()
    val tmp = File(file.parentFile, file.name + ".tmp")
    tmp.outputStream().use { out ->
        write(out)
        out.flush()
        out.fd.sync()
    }
    if (!tmp.renameTo(file)) {
        file.delete()
        check(tmp.renameTo(file)) { "Could not save ${file.name}" }
    }
}
