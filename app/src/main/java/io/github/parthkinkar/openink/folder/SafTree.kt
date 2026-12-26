package io.github.parthkinkar.openink.folder

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * A folder picked with Android's folder picker. Apps can't open such folders as ordinary files:
 * everything goes through the storage app behind it (the tablet's storage, an SD card, a NAS app),
 * the "Storage Access Framework".
 */
class SafTree(private val resolver: ContentResolver, private val tree: Uri) : FolderTree {
    override val rootId: String = DocumentsContract.getTreeDocumentId(tree)

    private fun uri(id: String) = DocumentsContract.buildDocumentUriUsingTree(tree, id)
    private fun idOf(uri: Uri?): String = DocumentsContract.getDocumentId(uri ?: throw IOException("The folder's storage refused"))

    /** The storage app's many ways to fail, as the one the engine knows. */
    private inline fun <T> io(what: String, block: () -> T): T = try {
        block()
    } catch (e: UnsupportedOperationException) {
        throw NotOffered(what)
    } catch (e: IOException) {
        throw e
    } catch (e: RuntimeException) { // Security, IllegalState, IllegalArgument… from the other app
        throw IOException("Couldn't $what: ${e.message ?: e.javaClass.simpleName}", e)
    }

    override fun list(folder: String): List<TreeItem> = io("open the folder") {
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE)
        val cursor = resolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, folder), columns, null, null, null)
            ?: throw FileNotFoundException("The folder can't be opened")
        cursor.use { c ->
            buildList {
                while (c.moveToNext()) {
                    val name = c.getString(1) ?: continue
                    add(TreeItem(c.getString(0), name, c.getString(2) == Document.MIME_TYPE_DIR, if (c.isNull(3)) -1 else c.getLong(3)))
                }
            }
        }
    }

    override fun createFolder(parent: String, name: String): String =
        io("make a folder") { idOf(DocumentsContract.createDocument(resolver, uri(parent), Document.MIME_TYPE_DIR, name)) }

    // "Any file": with a real type, some storage apps add their own ending to the name.
    override fun createFile(parent: String, name: String, write: (OutputStream) -> Unit): String = io("save a file") {
        val made = DocumentsContract.createDocument(resolver, uri(parent), "application/octet-stream", name) ?: throw IOException("The folder's storage refused")
        try {
            (resolver.openOutputStream(made, "w") ?: throw IOException("The file can't be written")).use(write)
        } catch (e: Exception) {
            runCatching { DocumentsContract.deleteDocument(resolver, made) }
            throw e
        }
        idOf(made)
    }

    override fun read(id: String): InputStream = io("read a file") { resolver.openInputStream(uri(id)) ?: throw FileNotFoundException("The file can't be read") }

    override fun rename(id: String, name: String): String = io("rename a file") { idOf(DocumentsContract.renameDocument(resolver, uri(id), name)) }

    override fun move(id: String, from: String, to: String): String =
        io("move a file") { idOf(DocumentsContract.moveDocument(resolver, uri(id), uri(from), uri(to))) }

    override fun delete(id: String) = io("delete a file") {
        if (!DocumentsContract.deleteDocument(resolver, uri(id))) throw IOException("A file can't be deleted")
    }

    companion object {
        /** The folder as people know it: "Documents › Notes", or "SD card › Notes". */
        fun label(resolver: ContentResolver, tree: Uri): String {
            val id = DocumentsContract.getTreeDocumentId(tree)
            if (tree.authority == "com.android.externalstorage.documents") {
                val path = id.substringAfter(':', "").split('/').filter { it.isNotEmpty() }
                val card = if (id.startsWith("primary:") || id.startsWith("home:")) emptyList() else listOf("SD card")
                (card + (if (id.startsWith("home:")) listOf("Documents") else emptyList()) + path).takeIf { it.isNotEmpty() }?.let { return it.joinToString(" › ") }
            }
            return runCatching {
                resolver.query(DocumentsContract.buildDocumentUriUsingTree(tree, id), arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)
                    ?.use { if (it.moveToFirst()) it.getString(0) else null }
            }.getOrNull() ?: "Picked folder"
        }
    }
}
