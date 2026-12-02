package io.github.parthkinkar.openink.storage

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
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
