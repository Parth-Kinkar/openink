package io.github.parthkinkar.openink.storage

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

/** A PDF in a picked folder. [size] is 0 when the other app doesn't tell. */
data class ScannedPdf(val name: String, val source: String, val size: Long) {
    val title: String get() = if (name.endsWith(".pdf", ignoreCase = true)) name.dropLast(4) else name
}

/** A folder on the tablet with the PDFs and folders in it, sorted by name. [others]: files that aren't PDFs. */
data class ScannedFolder(val name: String, val pdfs: List<ScannedPdf>, val folders: List<ScannedFolder>, val others: Int) {
    val pdfCount: Int get() = pdfs.size + folders.sumOf { it.pdfCount }
    /** This folder and all folders in it. */
    val folderCount: Int get() = 1 + folders.sumOf { it.folderCount }
    val bytes: Long get() = pdfs.sumOf { it.size } + folders.sumOf { it.bytes }
    val otherCount: Int get() = others + folders.sumOf { it.otherCount }

    /** Without the folders that have no PDF anywhere in them. */
    fun onlyWithPdfs(): ScannedFolder = copy(folders = folders.filter { it.pdfCount > 0 }.map { it.onlyWithPdfs() })
}

/** One file or folder as a [FolderScan] sees it. */
data class ScanEntry(val id: String, val name: String, val folder: Boolean, val pdf: Boolean, val size: Long)

/** Reads a folder picked with Android's folder picker, with everything in it. */
object FolderScan {
    /** Folders nested deeper than this are left out. */
    private const val MAX_DEPTH = 30

    /** Reads the picked folder [tree]. Call off the main thread. */
    suspend fun scan(resolver: ContentResolver, tree: Uri): ScannedFolder {
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        val rootName = resolver.query(
            DocumentsContract.buildDocumentUriUsingTree(tree, rootId), arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null,
        )?.use { if (it.moveToFirst()) it.getString(0) else null }
        return walk(rootName ?: "Imported folder", rootId, { DocumentsContract.buildDocumentUriUsingTree(tree, it).toString() }) { id ->
            val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE)
            val cursor = resolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, id), columns, null, null, null)
                ?: error("Can't read the folder")
            cursor.use { c ->
                buildList {
                    while (c.moveToNext()) {
                        val name = c.getString(1) ?: continue
                        val type = c.getString(2)
                        add(
                            ScanEntry(
                                c.getString(0), name,
                                folder = type == Document.MIME_TYPE_DIR,
                                pdf = type == "application/pdf" || name.endsWith(".pdf", ignoreCase = true),
                                size = if (c.isNull(3)) 0 else c.getLong(3),
                            ),
                        )
                    }
                }
            }
        }
    }

    /** Hidden files and folders (names starting with a dot) are left out. */
    internal suspend fun walk(name: String, id: String, source: (String) -> String, depth: Int = 0, list: (String) -> List<ScanEntry>): ScannedFolder {
        coroutineContext.ensureActive()
        val entries = list(id).filter { !it.name.startsWith(".") }.sortedWith(compareBy(NaturalOrder) { it.name })
        val folders = if (depth >= MAX_DEPTH) emptyList() else entries.filter { it.folder }.map { walk(it.name, it.id, source, depth + 1, list) }
        val files = entries.filter { !it.folder }
        return ScannedFolder(name, files.filter { it.pdf }.map { ScannedPdf(it.name, source(it.id), it.size) }, folders, files.count { !it.pdf })
    }
}
