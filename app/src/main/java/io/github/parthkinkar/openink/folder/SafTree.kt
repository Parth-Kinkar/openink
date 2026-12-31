package io.github.parthkinkar.openink.folder

import android.content.ContentResolver
import android.database.Cursor
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.system.ErrnoException
import android.system.Os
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
    override val inGallery: Boolean = tree.authority == TABLET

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

    /** A folder in the tablet's own storage, whose ids are paths ("primary:Documents/Notes"). */
    private fun inTablet(id: String) = tree.authority == TABLET && (id.startsWith("primary:") || id.startsWith("home:"))

    /**
     * Android 16's storage app checks each folder in a way that fails while [storageAsleep], and then
     * says every folder is empty, without an error. Believing that made a new copy of all notes on
     * every run. [storageAsleep] alone doesn't prove it, so a folder made for a moment does.
     */
    override fun list(folder: String): List<TreeItem> {
        val items = query(folder)
        if (items.isNotEmpty() || !inTablet(folder)) return items
        if (!storageAsleep()) return query(folder) // it may have woken up just now
        val check = io("make a folder") { DocumentsContract.createDocument(resolver, uri(folder), Document.MIME_TYPE_DIR, CHECK) ?: throw IOException("The folder's storage refused") }
        val shown = try {
            query(folder)
        } finally {
            runCatching { DocumentsContract.deleteDocument(resolver, check) }
        }
        if (shown.isEmpty()) throw FolderHidden()
        val id = idOf(check)
        return shown.filter { it.id != id }
    }

    override fun named(parent: String, name: String): TreeItem? {
        if (!inTablet(parent)) return null
        val id = if (parent.endsWith(":")) parent + name else "$parent/$name"
        return try {
            resolver.query(uri(id), COLUMNS, null, null, null)?.use { c -> if (c.moveToFirst()) item(c) else null }
        } catch (e: IllegalArgumentException) {
            null // how this storage says that there's no such file
        } catch (e: FileNotFoundException) {
            null
        } catch (e: RuntimeException) {
            throw IOException("Couldn't open the folder: ${e.message ?: e.javaClass.simpleName}", e)
        }
    }

    private fun item(c: Cursor): TreeItem? {
        val name = c.getString(1) ?: return null
        return TreeItem(c.getString(0), name, c.getString(2) == Document.MIME_TYPE_DIR, if (c.isNull(3)) -1 else c.getLong(3))
    }

    private fun query(folder: String): List<TreeItem> = io("open the folder") {
        val cursor = resolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, folder), COLUMNS, null, null, null)
            ?: throw FileNotFoundException("The folder can't be opened")
        cursor.use { c ->
            buildList {
                while (c.moveToNext()) item(c)?.let(::add)
            }
        }
    }

    override fun createFolder(parent: String, name: String): String = io("make a folder") {
        val made = DocumentsContract.createDocument(resolver, uri(parent), Document.MIME_TYPE_DIR, name)
        val id = idOf(made)
        // "Name (1)": there is a "Name" already, whatever the list said. Going on would fill a second copy.
        val got = resolver.query(uri(id), COLUMNS, null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(1) else null }
        if (got != null && got != name && got.startsWith("$name (") && got.removePrefix("$name (").removeSuffix(")").toIntOrNull() != null) {
            runCatching { DocumentsContract.deleteDocument(resolver, made!!) }
            throw FolderHidden()
        }
        id
    }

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
        private const val TABLET = "com.android.externalstorage.documents"
        private const val CHECK = ".openink-check"
        private val COLUMNS = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE)

        /**
         * Android answers apps about this folder only while it remembers it. When it doesn't,
         * Android 16's folder picker also says "Can't use this folder" everywhere.
         */
        fun storageAsleep(): Boolean = try {
            Os.stat("/storage/emulated")
            false
        } catch (e: ErrnoException) {
            true
        }

        /** The folder as people know it: "Documents › Notes", or "SD card › Notes". */
        fun label(resolver: ContentResolver, tree: Uri): String {
            val id = DocumentsContract.getTreeDocumentId(tree)
            if (tree.authority == TABLET) {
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
