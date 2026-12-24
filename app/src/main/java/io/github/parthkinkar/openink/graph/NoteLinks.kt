package io.github.parthkinkar.openink.graph

import io.github.parthkinkar.openink.model.LinkMarkElement
import io.github.parthkinkar.openink.storage.ElementCodec
import io.github.parthkinkar.openink.storage.NotebookStore
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** A link badge on a page: where it is and the notebook (and page) it points at. */
data class NoteLink(val markId: String, val fromNotebookId: String, val fromRegion: String, val toNotebookId: String, val toPageId: String?)

/**
 * Finds the link badges in saved notebooks. The pages are the only record of links, so moving,
 * deleting, undo and Drive sync need nothing extra. Files are read again only when they changed.
 */
class NoteLinks(private val store: NotebookStore) {
    private class Cached(val stamp: Long, val links: List<NoteLink>)
    private val cache = ConcurrentHashMap<String, Cached>()

    /** Reads files: call off the main thread. */
    fun of(notebookId: String): List<NoteLink> = store.objectFiles(notebookId).flatMap { file ->
        val stamp = file.lastModified() * 31 + file.length()
        cache[file.path]?.takeIf { it.stamp == stamp }?.links ?: read(notebookId, file).also { cache[file.path] = Cached(stamp, it) }
    }

    private fun read(notebookId: String, file: File): List<NoteLink> {
        val text = runCatching { file.readText() }.getOrNull() ?: return emptyList()
        if (!text.contains(ElementCodec.LINK_MARK)) return emptyList()
        return runCatching { ElementCodec.decode(text) }.getOrDefault(emptyList()).filterIsInstance<LinkMarkElement>()
            .map { NoteLink(it.id, notebookId, store.regionOf(file), it.targetNotebookId, it.targetPageId) }
    }
}
