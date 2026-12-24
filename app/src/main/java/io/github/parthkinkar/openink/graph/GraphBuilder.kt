package io.github.parthkinkar.openink.graph

import io.github.parthkinkar.openink.model.NotebookMeta
import io.github.parthkinkar.openink.storage.LibraryRepository
import io.github.parthkinkar.openink.ui.GraphDotUi
import io.github.parthkinkar.openink.ui.GraphEdgeKind
import io.github.parthkinkar.openink.ui.GraphFilterState
import io.github.parthkinkar.openink.ui.GraphLineUi
import io.github.parthkinkar.openink.ui.GraphNodeKind
import kotlin.math.ln

/** Turns the library and what connects it into the dots and lines to draw (without places). */
object GraphBuilder {
    fun notebookDot(id: String) = "n:$id"
    fun termDot(term: String) = "k:$term"
    fun tagDot(id: String) = "t:$id"
    fun folderDot(id: String) = "f:$id"

    class Content(
        val dots: List<GraphDotUi>,
        val lines: List<GraphLineUi>,
        /** Notebooks in scope with no link, tag or shown key term, whatever the filters say. */
        val unconnected: List<NotebookMeta>,
        /** The key terms used (after hiding, scope and the slider). */
        val terms: List<SharedTerm>,
        /** Whether anything connects notes at all (with every filter on). */
        val anyConnection: Boolean,
    )

    /** Terms that may show: not hidden, and not the name of a tag (the tag shows it already). */
    fun visibleTerms(lib: LibraryRepository.State, terms: List<SharedTerm>, hidden: Set<String>): List<SharedTerm> {
        val tagNames = lib.tags.map { it.name.trim().lowercase() }.toSet()
        return terms.filter { it.term !in hidden && it.term.lowercase() !in tagNames }
    }

    fun build(
        lib: LibraryRepository.State,
        snapshot: GraphManager.Snapshot,
        hidden: Set<String>,
        filters: GraphFilterState,
        focusId: String? = null,
        focusSteps: Int = 1,
    ): Content {
        val folderIds = filters.folderScopeId?.let { root -> foldersUnder(lib, root) }
        val notebooks = lib.notebooks.filter { folderIds == null || it.folderId in folderIds }
        val byId = notebooks.associateBy { it.id }

        val links = snapshot.links.filter { it.fromNotebookId in byId && it.toNotebookId in byId && it.fromNotebookId != it.toNotebookId }
            .groupBy { it.fromNotebookId to it.toNotebookId }.map { (pair, all) ->
                val first = all.first()
                GraphLineUi(
                    notebookDot(pair.first), notebookDot(pair.second), GraphEdgeKind.MY_LINK, strength = 0.6f + 0.3f * minOf(all.size, 4),
                    reason = if (all.size == 1) "Your link" else "Your links (${all.size})",
                    fromLabel = byId.getValue(pair.first).title, toLabel = byId.getValue(pair.second).title,
                    fromPage = snapshot.page(first.fromNotebookId, first.fromRegion), toPage = snapshot.page(first.toNotebookId, first.toPageId),
                    fromNotebookId = pair.first, toNotebookId = pair.second,
                )
            }
        val tagLines = notebooks.flatMap { n ->
            lib.tagsOf(n.tags).map { t -> GraphLineUi(notebookDot(n.id), tagDot(t.id), GraphEdgeKind.TAG, reason = "Tagged “${t.name}”", fromLabel = n.title, fromNotebookId = n.id) }
        }
        val inScope = visibleTerms(lib, snapshot.terms, hidden).mapNotNull { t ->
            val uses = t.uses.filterKeys { it in byId }
            if (uses.size < 2) null else SharedTerm(t.term, uses, t.score)
        }
        val terms = inScope.take(KeyTerms.shownCount(filters.keyTermLevel, inScope.size))
        val termLines = terms.flatMap { t ->
            t.uses.map { (id, use) ->
                GraphLineUi(
                    notebookDot(id), termDot(t.term), GraphEdgeKind.KEY_TERM, strength = ln(1f + use.count) / 3f,
                    reason = "Mentions “${t.term}”", fromLabel = byId.getValue(id).title, fromPage = use.pages.firstOrNull(), fromNotebookId = id,
                )
            }
        }
        val connected = (links + tagLines + termLines).flatMap { listOf(it.from, it.to) }.toSet()

        var lines = buildList {
            if (filters.showMyLinks) addAll(links)
            if (filters.showTags) addAll(tagLines)
            if (filters.showKeyTerms) addAll(termLines)
            if (filters.showFolders) addAll(folderLines(lib, notebooks))
        }
        var shown = lines.flatMap { listOf(it.from, it.to) }.toSet()
        if (focusId != null) {
            shown = around(notebookDot(focusId), lines, focusSteps)
            lines = lines.filter { it.from in shown && it.to in shown }
        }

        val degree = HashMap<String, Int>()
        for (l in lines) { degree[l.from] = (degree[l.from] ?: 0) + 1; degree[l.to] = (degree[l.to] ?: 0) + 1 }
        fun size(id: String) = minOf(degree[id] ?: 0, 8) / 4f
        val dots = buildList {
            for (n in notebooks) {
                val id = notebookDot(n.id)
                if (id in shown) add(GraphDotUi(id, n.title, GraphNodeKind.NOTEBOOK, lib.notebookColorArgb(n), size(id), notebookId = n.id, connectionCount = degree[id] ?: 0, isHub = (degree[id] ?: 0) >= 5 || n.id == focusId))
            }
            for (t in lib.sortedTags) {
                val id = tagDot(t.id)
                if (id in shown) add(GraphDotUi(id, t.name, GraphNodeKind.TAG, t.colorArgb, size(id), connectionCount = degree[id] ?: 0, isHub = true))
            }
            terms.forEachIndexed { i, t ->
                val id = termDot(t.term)
                if (id in shown) add(GraphDotUi(id, t.term, GraphNodeKind.KEY_TERM, null, size(id), connectionCount = degree[id] ?: 0, isHub = i < 6))
            }
            for (f in lib.folders) {
                val id = folderDot(f.id)
                if (id in shown) add(GraphDotUi(id, f.name, GraphNodeKind.FOLDER, lib.folderColorArgb(f), size(id), connectionCount = degree[id] ?: 0, isHub = true))
            }
        }
        return Content(dots, lines, notebooks.filter { notebookDot(it.id) !in connected }, terms, connected.isNotEmpty())
    }

    private fun folderLines(lib: LibraryRepository.State, notebooks: List<NotebookMeta>): List<GraphLineUi> {
        val used = LinkedHashSet<String>()
        val lines = ArrayList<GraphLineUi>()
        for (n in notebooks) {
            val f = lib.folder(n.folderId) ?: continue
            lines += GraphLineUi(notebookDot(n.id), folderDot(f.id), GraphEdgeKind.FOLDER, strength = 0.4f, reason = "In the folder “${f.name}”", fromLabel = n.title, fromNotebookId = n.id)
            used += f.id
        }
        // Folders inside folders, as long as both are shown.
        for (id in used.toList()) {
            val f = lib.folder(id) ?: continue
            val parent = lib.folder(f.parentId) ?: continue
            if (parent.id in used) lines += GraphLineUi(folderDot(f.id), folderDot(parent.id), GraphEdgeKind.FOLDER, strength = 0.4f, reason = "“${f.name}” is in “${parent.name}”")
        }
        return lines
    }

    fun foldersUnder(lib: LibraryRepository.State, root: String): Set<String> {
        val found = linkedSetOf(root)
        var grew = true
        while (grew) grew = lib.folders.any { f -> f.parentId in found && found.add(f.id) }
        return found
    }

    /** [start] and everything up to [steps] notebooks away; a shared topic between two notebooks counts as one step. */
    private fun around(start: String, lines: List<GraphLineUi>, steps: Int): Set<String> {
        val next = HashMap<String, MutableList<String>>()
        for (l in lines) { next.getOrPut(l.from) { ArrayList() } += l.to; next.getOrPut(l.to) { ArrayList() } += l.from }
        val seen = linkedSetOf(start)
        var edge = setOf(start)
        repeat(steps) {
            val near = edge.flatMap { next[it].orEmpty() }.toSet()
            val beyond = near.filter { !it.startsWith("n:") }.flatMap { next[it].orEmpty() }
            edge = (near + beyond).filter { it.startsWith("n:") && it !in seen }.toSet()
            seen += near; seen += beyond
        }
        return seen
    }

    /** One related notebook: how strongly, why, and where to look. */
    class Related(val notebookId: String, val score: Float, val terms: List<String>, val tags: List<String>, val page: Int?)

    /** Notebooks sharing key terms or tags with [id], strongest first; ones already linked from it are left out. */
    fun related(lib: LibraryRepository.State, snapshot: GraphManager.Snapshot, hidden: Set<String>, id: String, limit: Int = 12): List<Related> {
        val me = lib.notebook(id) ?: return emptyList()
        val linked = snapshot.links.filter { it.fromNotebookId == id }.map { it.toNotebookId }.toSet()
        val mine = visibleTerms(lib, snapshot.terms, hidden).filter { id in it.uses }
        return lib.notebooks.filter { it.id != id && it.id !in linked }.mapNotNull { n ->
            val shared = mine.filter { n.id in it.uses }
            val tags = lib.tagsOf(me.tags.filter { it in n.tags })
            if (shared.isEmpty() && tags.isEmpty()) null
            else Related(n.id, shared.sumOf { it.score.toDouble() }.toFloat() + 1.5f * tags.size, shared.take(3).map { it.term }, tags.map { it.name }, shared.firstOrNull()?.uses?.get(n.id)?.pages?.firstOrNull())
        }.sortedByDescending { it.score }.take(limit)
    }
}
