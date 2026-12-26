package io.github.parthkinkar.openink.folder

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** A file or folder in the picked folder. [size] is -1 when the other app doesn't tell. */
data class TreeItem(val id: String, val name: String, val folder: Boolean, val size: Long)

/**
 * The folder the user picked, as [NotesFolderEngine] sees it: [SafTree] on the tablet, plain files
 * in the unit tests. Ids can change when something is moved or renamed: use the returned one.
 * Everything throws [IOException] when it fails.
 */
interface FolderTree {
    val rootId: String
    fun list(folder: String): List<TreeItem>
    fun createFolder(parent: String, name: String): String
    /** Makes a new file (the name must be free). */
    fun createFile(parent: String, name: String, write: (OutputStream) -> Unit): String
    fun read(id: String): InputStream
    fun rename(id: String, name: String): String
    fun move(id: String, from: String, to: String): String
    /** Folders go with everything in them. */
    fun delete(id: String)
}

/** The storage app behind the folder doesn't offer this; there's another way. */
class NotOffered(what: String) : IOException("This storage can't $what")

/** Remembers what's in each folder during one run (asking Android is slow), and the safer building blocks. */
class TreeWalker(val tree: FolderTree) {
    private val listed = HashMap<String, MutableList<TreeItem>>()

    fun list(folder: String): List<TreeItem> = listing(folder).toList()
    private fun listing(folder: String) = listed.getOrPut(folder) { tree.list(folder).toMutableList() }

    /** Shared storage on Android doesn't tell capitals apart, so neither does this. */
    fun child(parent: String, name: String): TreeItem? =
        listing(parent).let { l -> l.firstOrNull { it.name == name } ?: l.firstOrNull { it.name.equals(name, ignoreCase = true) } }

    /** The folder [name] in [parent], made if needed. */
    fun folder(parent: String, name: String): String {
        child(parent, name)?.takeIf { it.folder }?.let { return it.id }
        val id = tree.createFolder(parent, name)
        listing(parent) += TreeItem(id, name, true, -1)
        listed[id] = mutableListOf()
        return id
    }

    fun find(parent: String, path: List<String>): TreeItem? {
        var at = parent
        var item: TreeItem? = null
        for (name in path) { item = child(at, name) ?: return null; at = item.id }
        return item
    }

    /**
     * Writes [name], replacing an older one. The new contents are complete under another name before
     * the old file goes, so a run that's cut off never leaves half a file under the real name.
     */
    fun write(parent: String, name: String, size: Long, write: (OutputStream) -> Unit): TreeItem {
        val part = "$name$PART"
        child(parent, part)?.let { delete(parent, it) }
        var id = tree.createFile(parent, part, write)
        listing(parent) += TreeItem(id, part, false, size)
        child(parent, name)?.let { delete(parent, it) }
        try {
            id = tree.rename(id, name)
        } catch (e: NotOffered) {
            tree.delete(id)
            id = tree.createFile(parent, name, write)
        }
        listing(parent).removeAll { it.name == part }
        return TreeItem(id, name, false, size).also { listing(parent) += it }
    }

    fun delete(parent: String, item: TreeItem) {
        tree.delete(item.id)
        listing(parent).removeAll { it.id == item.id }
        listed.remove(item.id)
    }

    /** Moves [item]; where the storage can't, it's copied and the old one deleted afterwards. */
    fun move(item: TreeItem, from: String, to: String): TreeItem {
        val moved = try {
            item.copy(id = tree.move(item.id, from, to)).also { listing(to) += it }
        } catch (e: NotOffered) {
            copy(item, to).also { tree.delete(item.id) }
        }
        listing(from).removeAll { it.id == item.id }
        listed.remove(item.id)
        return moved
    }

    private fun copy(item: TreeItem, to: String): TreeItem {
        if (!item.folder) return write(to, item.name, item.size) { out -> tree.read(item.id).use { it.copyTo(out) } }
        val id = folder(to, item.name)
        list(item.id).forEach { copy(it, id) }
        return TreeItem(id, item.name, true, -1)
    }

    fun rename(parent: String, item: TreeItem, name: String): TreeItem {
        val renamed = try {
            item.copy(id = tree.rename(item.id, name), name = name)
        } catch (e: NotOffered) {
            return write(parent, name, item.size) { out -> tree.read(item.id).use { it.copyTo(out) } }.also { delete(parent, item) }
        }
        listing(parent).removeAll { it.id == item.id }
        listing(parent) += renamed
        listed.remove(item.id)
        return renamed
    }

    /** "Name.pdf", or "Name (2).pdf"… when that's taken in [parent]. */
    fun freeName(parent: String, base: String, ending: String = ""): String {
        var name = base + ending
        var n = 2
        while (child(parent, name) != null) name = "$base (${n++})$ending"
        return name
    }

    companion object { const val PART = ".part" }
}
