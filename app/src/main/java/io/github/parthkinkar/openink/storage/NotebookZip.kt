package io.github.parthkinkar.openink.storage

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** A notebook's own files as one zip (`.openink`), for Google Drive and the notes folder. */
object NotebookZip {
    /** Optional entry about the notebook itself (title, folder…); never unpacked into the notebook. */
    const val ABOUT = "about.json"

    /** Pictures, PDFs and the sound of recordings are stored on their own, not in the zip.
     * The registry (layers.json), every region and its marks, and sticky ink are deliberately
     * kept as native editable files, irrespective of visibility or locking. */
    fun holds(path: String) = !path.startsWith("assets/") && !path.startsWith("${NotebookStore.RECORDINGS}/")

    /** Zips a notebook folder, leaving out assets and recordings. */
    fun zip(dir: File, to: File, about: String? = null) {
        ZipOutputStream(to.outputStream().buffered()).use { out ->
            if (about != null) {
                out.putNextEntry(ZipEntry(ABOUT))
                out.write(about.toByteArray())
                out.closeEntry()
            }
            dir.walkTopDown().filter { it.isFile }.forEach { file ->
                val path = file.relativeTo(dir).invariantSeparatorsPath
                if (!holds(path)) return@forEach
                out.putNextEntry(ZipEntry(path))
                file.inputStream().use { it.copyTo(out) }
                out.closeEntry()
            }
        }
    }

    /** Replaces a notebook folder's files (except assets and recordings) with the zip's contents. */
    fun unzip(zip: File, dir: File) {
        dir.mkdirs()
        dir.listFiles()?.filter { it.name != "assets" && it.name != NotebookStore.RECORDINGS }?.forEach { it.deleteRecursively() }
        val root = dir.canonicalFile
        ZipInputStream(zip.inputStream().buffered()).use { input ->
            while (true) {
                val entry = input.nextEntry ?: break
                if (entry.name == ABOUT) continue
                val target = File(dir, entry.name).canonicalFile
                // Never write outside the notebook folder, whatever the zip says.
                if (!target.path.startsWith(root.path + File.separator)) continue
                if (entry.isDirectory) { target.mkdirs(); continue }
                target.parentFile?.mkdirs()
                target.outputStream().use { input.copyTo(it) }
            }
        }
    }

    /** The [ABOUT] entry's text, or null. */
    fun about(zip: File): String? = java.util.zip.ZipFile(zip).use { z ->
        z.getEntry(ABOUT)?.let { e -> z.getInputStream(e).use { it.readBytes().decodeToString() } }
    }
}
