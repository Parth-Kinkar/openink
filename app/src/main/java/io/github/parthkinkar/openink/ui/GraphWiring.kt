package io.github.parthkinkar.openink.ui

import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.export.PngExporter
import io.github.parthkinkar.openink.graph.GraphBuilder
import io.github.parthkinkar.openink.graph.GraphLayout
import io.github.parthkinkar.openink.graph.GraphManager
import io.github.parthkinkar.openink.model.NotebookKind
import io.github.parthkinkar.openink.storage.DiskDispatcher
import io.github.parthkinkar.openink.storage.LibraryRepository
import io.github.parthkinkar.openink.storage.ViewStates
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ---- Moving between linked notes -----------------------------------------------------------

/** A page to show when a notebook opens (from a link, the graph or the Related panel), and the way back. */
internal object NoteJump {
    class Target(val notebookId: String, val pageId: String?, val pageIndex: Int?, val y: Float? = null)
    /** Where a followed link started: [view] is set for a jump inside one notebook. */
    class Back(val notebookId: String, val label: String, val page: Int?, val view: ViewStates.ViewState?, val to: String)

    private var pending: Target? = null
    private val backs = mutableStateListOf<Back>()

    fun open(target: Target) { pending = target }
    fun take(notebookId: String): Target? = pending?.takeIf { it.notebookId == notebookId }.also { pending = null }

    fun push(back: Back) {
        backs += back
        if (backs.size > 30) backs.removeAt(0)
    }
    /** The way back from [notebookId], if it was reached by following a link. */
    fun back(notebookId: String): Back? = backs.lastOrNull()?.takeIf { it.to == notebookId }
    fun pop() { backs.removeLastOrNull() }
    /** No way back wanted: also forgets the earlier jumps inside this notebook. */
    fun dismiss(notebookId: String) {
        val inside = backs.last().notebookId == notebookId
        pop()
        if (inside) while (backs.lastOrNull()?.let { it.to == notebookId && it.notebookId == notebookId } == true) pop()
    }
    /** Back in the library: there's nothing to go back to. */
    fun clear() { backs.clear() }
}

/** The graph as the user left it, while the app runs; and a notebook to focus on when it opens next. */
internal object GraphMemory {
    var filters by mutableStateOf(GraphFilterState(showAiTopics = false))
    var focusSteps by mutableIntStateOf(1)
    /** Set by the Related panel's "Show in graph"; the library then opens its Graph page. */
    var focusNext by mutableStateOf<String?>(null)
    /** The "recognition is off" notice was closed. */
    var noticeClosed by mutableStateOf(false)
    /** Places of the dots, in dp. */
    var places: Map<String, GraphLayout.Point> = emptyMap()
    /** Whether [places] were worked out for landscape; turning the tablet lays the graph out again. */
    var placesWide = true
}

/** "p. 3, 7, 9…" from 0-based page numbers. */
private fun pagesLabel(pages: List<Int>): String =
    if (pages.isEmpty()) "" else "p. " + pages.take(3).joinToString(", ") { "${it + 1}" } + if (pages.size > 3) "…" else ""

private fun LibraryRepository.State.folderLabel(folderId: String?): String =
    pathTo(folderId).joinToString(" › ") { it.name }.ifEmpty { "Not in a folder" }

// ---- Graph page ----------------------------------------------------------------------------

@Composable
internal fun GraphPageWired(
    wide: Boolean,
    pad: Dp,
    lib: LibraryRepository.State,
    onOpenNotebook: (String) -> Unit,
    onAddTag: (String) -> Unit,
    onOpenSettingsAt: (SettingsCategory) -> Unit,
    onNewNotebook: () -> Unit,
) {
    val context = LocalContext.current
    val app = context.applicationContext as OpeninkApp
    val density = LocalDensity.current.density
    val scope = rememberCoroutineScope()
    val settings by app.settings.state.collectAsState()
    val ai by app.ai.state.collectAsState()
    val choices by app.graph.store.state.collectAsState()
    val snapshot by app.graph.snapshot.collectAsState()
    val filters = GraphMemory.filters
    var focusId by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var selectedId by remember { mutableStateOf<String?>(null) }
    var selectedLine by remember { mutableStateOf<GraphLineUi?>(null) }
    var linkFrom by remember { mutableStateOf<String?>(null) }

    val asked = GraphMemory.focusNext
    LaunchedEffect(asked) {
        if (asked != null) { focusId = asked; selectedId = null; selectedLine = null; GraphMemory.focusNext = null }
    }

    LaunchedEffect(lib.notebooks.map { it.id to it.modifiedAt }, ai.indexVersion) { app.graph.refresh() }

    class Drawn(val content: GraphBuilder.Content, val places: Map<String, GraphLayout.Point>, val fit: Int)
    var drawn by remember { mutableStateOf<Drawn?>(null) }
    var fits by remember { mutableIntStateOf(0) }
    var fitFor by remember { mutableStateOf<Any?>(null) }
    val steps = GraphMemory.focusSteps
    LaunchedEffect(lib, snapshot, choices, filters, focusId, steps, wide) {
        val snap = snapshot ?: return@LaunchedEffect
        if (drawn != null) delay(40) // the slider: only its latest position counts
        if (GraphMemory.placesWide != wide) { GraphMemory.places = emptyMap(); GraphMemory.placesWide = wide }
        val focus = focusId?.takeIf { lib.notebook(it) != null }
        val result = withContext(Dispatchers.Default) {
            val content = GraphBuilder.build(lib, snap, choices.hidden, filters, focus, steps)
            // The focused view gets a layout of its own; the whole graph keeps its places.
            val start = if (focus == null) GraphMemory.places else emptyMap()
            content to GraphLayout.place(content.dots.map { it.id }, content.lines.map { it.from to it.to }, start, wide) { !isActive }
        }
        val view = listOf(focus, steps.takeIf { focus != null }, filters.folderScopeId, wide)
        if (fitFor != view || drawn?.content?.dots.isNullOrEmpty()) { fits++; fitFor = view }
        if (focus == null) GraphMemory.places = GraphMemory.places + result.second
        drawn = Drawn(result.first, result.second, fits)
        if (selectedId != null && result.first.dots.none { it.id == selectedId }) selectedId = null
        if (selectedLine != null && selectedLine !in result.first.lines) selectedLine = null
    }

    // Registered after the library's own, so these come first.
    BackHandler(enabled = focusId != null) { focusId = null }
    BackHandler(enabled = selectedId != null || selectedLine != null) { selectedId = null; selectedLine = null }

    fun open(id: String, page: Int?) {
        if (lib.notebook(id) == null) return
        if (page != null) NoteJump.open(NoteJump.Target(id, null, page))
        onOpenNotebook(id)
    }

    val now = drawn
    val content = now?.content
    val snap = snapshot
    val dots = remember(now, density) {
        now?.content?.dots?.map { d -> now.places[d.id]?.let { d.copy(x = it.x * density, y = it.y * density) } ?: d }.orEmpty()
    }
    val hiddenTerms = remember(choices, snap) {
        choices.hidden.sorted().map { t -> HiddenTermUi(t, snap?.terms?.firstOrNull { it.term == t }?.uses?.size ?: 0) }
    }
    val state = GraphUiState(
        availability = when {
            lib.notebooks.isEmpty() -> GraphAvailability.EMPTY_LIBRARY
            content == null -> GraphAvailability.READY // still reading: an empty desk, not "no connections"
            filters.activeKindCount == 0 -> GraphAvailability.ALL_FILTERS_OFF
            content.dots.isEmpty() && focusId == null -> GraphAvailability.NO_CONNECTIONS
            else -> GraphAvailability.READY
        },
        searchQuery = query,
        dots = dots,
        lines = content?.lines.orEmpty(),
        selectedDotId = selectedId,
        selectedLine = selectedLine,
        selectedNotebook = selectedId?.takeIf { it.startsWith("n:") }?.let { id ->
            if (snap == null || content == null) null else remember(id, lib, snap, content) { notebookDetails(lib, snap, content, choices.hidden, id.drop(2)) }
        },
        selectedTerm = selectedId?.takeIf { !it.startsWith("n:") }?.let { id -> if (content == null) null else remember(id, lib, content) { topicDetails(lib, content, id) } },
        focusNotebookId = focusId,
        focusNotebookTitle = focusId?.let(lib::notebook)?.title,
        focusSteps = steps,
        filters = filters.copy(shownTermCount = content?.terms?.size ?: 0),
        unconnectedNotes = content?.unconnected.orEmpty().map { UnconnectedNotebookUi(it.id, it.title, lib.folderLabel(it.folderId)) },
        hiddenTerms = hiddenTerms,
        recognitionOff = !settings.handwritingOn,
        indexingProgress = if (ai.total > 0) ai.done to ai.total else null,
    )
    val actions = GraphActions(
        onSearchQuery = { query = it },
        onSelectDot = { selectedId = it; selectedLine = null },
        onDragDot = { id, dx, dy ->
            drawn = drawn?.let { d ->
                val at = d.places[id] ?: return@let d
                val places = d.places + (id to GraphLayout.Point(at.x + dx / density, at.y + dy / density))
                if (focusId == null) GraphMemory.places = GraphMemory.places + (id to places.getValue(id))
                Drawn(d.content, places, d.fit)
            }
        },
        onSelectLine = { selectedLine = it; selectedId = null },
        onOpenNotebook = ::open,
        onFocusNotebook = { focusId = it; selectedId = null; selectedLine = null },
        onFocusSteps = { GraphMemory.focusSteps = it },
        onExitFocus = { focusId = null },
        onFilterChange = { GraphMemory.filters = it.copy(shownTermCount = 0) },
        onResetFilters = { GraphMemory.filters = GraphFilterState(showAiTopics = false) },
        onMakeTermTag = { dot ->
            val term = dot.removePrefix("k:")
            snap?.terms?.firstOrNull { it.term == term }?.let { t ->
                val name = term.replaceFirstChar { it.uppercase() }
                val tag = lib.tags.firstOrNull { it.name.equals(name, true) } ?: app.library.createTag(name, null)
                app.library.changeTags(emptyList(), t.uses.keys.filter { lib.notebook(it) != null }, listOf(tag.id), emptySet())
                selectedId = GraphBuilder.tagDot(tag.id)
                Toast.makeText(context, "Tag “$name” added to ${t.uses.size} notebooks", Toast.LENGTH_SHORT).show()
            }
        },
        onHideTerm = { dot -> app.graph.store.setHidden(dot.removePrefix("k:"), true); selectedId = null },
        onShowHiddenTerm = { app.graph.store.setHidden(it, false) },
        onAddTagToUnconnected = onAddTag,
        onLinkFromUnconnected = { linkFrom = it },
    )
    GraphPage(
        wide = wide, pad = pad, state = state, actions = actions,
        folderOptions = remember(lib.folders) { listOf(null to "All folders") + lib.folders.map { it.id to it.name }.sortedBy { it.second.lowercase() } },
        onOpenSettingsHandwriting = { onOpenSettingsAt(SettingsCategory.HANDWRITING) },
        onOpenSettingsAi = { onOpenSettingsAt(SettingsCategory.AI) },
        onOpenNewNotebook = onNewNotebook,
        fitKey = now?.fit ?: 0,
        thumbnail = { id -> lib.notebook(id)?.let { notebookThumbnail(it) } },
    )
    linkFrom?.let { from ->
        LinkPicker(fromNotebookId = from, fromPageId = null, onDismiss = { linkFrom = null }, onPick = { to, page ->
            linkFrom = null
            scope.launch {
                val ok = app.graph.addLinkTo(from, to, page)
                Toast.makeText(context, if (ok) "Link added at the top of the first page" else "Couldn't add the link", Toast.LENGTH_SHORT).show()
            }
        })
    }
}

private fun notebookDetails(lib: LibraryRepository.State, snap: GraphManager.Snapshot, content: GraphBuilder.Content, hidden: Set<String>, id: String): GraphSelectedNotebookUi? {
    val n = lib.notebook(id) ?: return null
    val pages = snap.pages[id]?.size ?: 0
    return GraphSelectedNotebookUi(
        notebookId = id, title = n.title, folderName = lib.folderLabel(n.folderId),
        pageSummary = if (n.kind == NotebookKind.CANVAS) "Canvas" else if (pages == 1) "1 page" else "$pages pages",
        tags = lib.tagsOf(n.tags).map { it.name to it.colorArgb },
        myLinks = linksFrom(lib, snap, id) + linksTo(lib, snap, id),
        tagConnections = lib.tagsOf(n.tags).map { t -> t.name to lib.notebooks.count { t.id in it.tags } },
        keyTerms = GraphBuilder.visibleTerms(lib, content.terms, hidden).filter { id in it.uses }.take(12).map { RelatedKeyTermUi(it.term, pagesLabel(it.uses.getValue(id).pages)) },
    )
}

private fun linksFrom(lib: LibraryRepository.State, snap: GraphManager.Snapshot, id: String) = snap.links.filter { it.fromNotebookId == id }.mapNotNull { l ->
    val to = lib.notebook(l.toNotebookId) ?: return@mapNotNull null
    val from = snap.page(id, l.fromRegion)
    RelatedNoteItemUi(l.markId, to.id, to.title, lib.folderLabel(to.folderId), snap.page(to.id, l.toPageId), if (from != null) "My link from p. ${from + 1}" else "My link", isOutgoing = true)
}

private fun linksTo(lib: LibraryRepository.State, snap: GraphManager.Snapshot, id: String) = snap.links.filter { it.toNotebookId == id && it.fromNotebookId != id }.mapNotNull { l ->
    val from = lib.notebook(l.fromNotebookId) ?: return@mapNotNull null
    val at = snap.page(id, l.toPageId)
    RelatedNoteItemUi(l.markId, from.id, from.title, lib.folderLabel(from.folderId), snap.page(from.id, l.fromRegion), if (at != null) "Links to p. ${at + 1}" else "Links to this notebook")
}

private fun topicDetails(lib: LibraryRepository.State, content: GraphBuilder.Content, dotId: String): GraphSelectedTermUi? {
    val dot = content.dots.firstOrNull { it.id == dotId } ?: return null
    val uses = if (dot.kind == GraphNodeKind.KEY_TERM) content.terms.firstOrNull { it.term == dot.label }?.uses.orEmpty() else null
    val notebooks = when (dot.kind) {
        GraphNodeKind.KEY_TERM -> lib.notebooks.filter { it.id in uses.orEmpty() }.sortedByDescending { uses?.get(it.id)?.count ?: 0 }
        GraphNodeKind.FOLDER -> lib.notebooks.filter { it.folderId == dotId.drop(2) }
        else -> lib.notebooks.filter { dotId.drop(2) in it.tags }
    }
    val what = when (dot.kind) { GraphNodeKind.KEY_TERM -> "Key term"; GraphNodeKind.FOLDER -> "Folder"; else -> "Tag" }
    return GraphSelectedTermUi(
        nodeId = dotId, title = dot.label, kind = dot.kind, subtitle = "$what · ${notebooks.size} ${if (notebooks.size == 1) "note" else "notes"}", colorArgb = dot.colorArgb,
        matches = notebooks.map { n ->
            val pages = uses?.get(n.id)?.pages.orEmpty()
            TermNotebookMatchUi(n.id, n.title, lib.folderLabel(n.folderId), pagesLabel(pages), pages.firstOrNull(), lib.notebookColorArgb(n))
        },
    )
}

// ---- Related notes panel --------------------------------------------------------------------

/** The Related notes panel of the open notebook, kept up to date as it's saved. [save] writes unsaved changes. */
@Composable
internal fun RelatedNotesPanelWired(
    notebookId: String,
    title: String,
    viewOnly: Boolean,
    save: () -> Unit,
    onOpenNote: (String, Int?) -> Unit,
    onLink: (notebookId: String, pageId: String?) -> Unit,
    onOpenSettingsHandwriting: () -> Unit,
    onShowInGraph: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val app = LocalContext.current.applicationContext as OpeninkApp
    val lib by app.library.state.collectAsState()
    val settings by app.settings.state.collectAsState()
    val choices by app.graph.store.state.collectAsState()
    val snapshot by app.graph.snapshot.collectAsState()
    LaunchedEffect(Unit) { save() }
    LaunchedEffect(lib.notebook(notebookId)?.modifiedAt) {
        withContext(DiskDispatcher) {} // after a save under way, which runs on this thread
        try {
            app.ai.indexNow(notebookId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("OpeninkGraph", "Couldn't read the open notebook", e)
        }
        app.graph.refresh()
    }
    val state by produceState(RelatedNotesUiState(recognitionOff = !settings.handwritingOn, canLinkCurrentPage = !viewOnly), lib, snapshot, choices, settings.handwritingOn, viewOnly) {
        val snap = snapshot
        value = if (snap == null) value else withContext(Dispatchers.Default) {
            RelatedNotesUiState(
                linksFromHere = linksFrom(lib, snap, notebookId),
                linkedFrom = linksTo(lib, snap, notebookId),
                related = GraphBuilder.related(lib, snap, choices.hidden, notebookId).mapNotNull { r ->
                    val n = lib.notebook(r.notebookId) ?: return@mapNotNull null
                    val why = listOfNotNull(
                        r.tags.takeIf { it.isNotEmpty() }?.joinToString(", ", if (r.tags.size == 1) "Tag: " else "Tags: "),
                        r.terms.takeIf { it.isNotEmpty() }?.joinToString(", ", if (r.terms.size == 1) "Key term: " else "Key terms: "),
                    ).joinToString(" · ")
                    RelatedNoteItemUi(n.id, n.id, n.title, lib.folderLabel(n.folderId), r.page, why)
                },
                recognitionOff = !settings.handwritingOn,
                canLinkCurrentPage = !viewOnly,
            )
        }
    }
    RelatedNotesPanel(
        notebookTitle = title,
        state = state,
        actions = RelatedNotesActions(
            onOpenNote = onOpenNote,
            onLinkToNote = { item -> onLink(item.notebookId, item.pageNumber?.let { snapshot?.pages?.get(item.notebookId)?.getOrNull(it) }) },
            onShowInGraph = onShowInGraph,
        ),
        onOpenSettingsHandwriting = onOpenSettingsHandwriting,
        onClose = onClose,
        modifier = modifier,
    )
}

/** The popover of a tapped link badge: where it goes, or that the note is gone. Null while reading. */
@Composable
internal fun rememberLinkTarget(markId: String, notebookId: String, pageId: String?): OnPageLinkPopoverUi? {
    val app = LocalContext.current.applicationContext as OpeninkApp
    val target by produceState<OnPageLinkPopoverUi?>(null, markId, notebookId, pageId) {
        val lib = app.library.state.value
        val n = lib.notebook(notebookId)
        val page = if (n != null && pageId != null) withContext(DiskDispatcher) { app.graph.pageIds(notebookId).indexOf(pageId) } else null
        value = OnPageLinkPopoverUi(
            linkId = markId, targetNotebookId = n?.id, targetTitle = n?.title.orEmpty(),
            targetSubtitle = listOfNotNull(lib.folderLabel(n?.folderId), page?.let { "Page ${it + 1}" }).joinToString(" · "),
            targetMissing = n == null || page == -1,
        )
    }
    return target
}

// ---- Link picker ------------------------------------------------------------------------------

/**
 * Picks the notebook, and perhaps the page, a link goes to. [fromPageId] is the page the link
 * starts on (null: none in particular); it can't link to itself.
 */
@Composable
internal fun LinkPicker(fromNotebookId: String, fromPageId: String?, onPick: (notebookId: String, pageId: String?) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as OpeninkApp
    val lib by app.library.state.collectAsState()
    var query by remember { mutableStateOf("") }
    var folderId by remember { mutableStateOf<String?>(null) }
    var chosen by remember { mutableStateOf<String?>(null) }
    var page by remember { mutableStateOf<Int?>(null) }
    val q = query.trim()

    // Linking a notebook to itself only makes sense from one page to another.
    val pageCount by produceState<Map<String, Int>>(emptyMap(), lib.notebooks) {
        value = withContext(Dispatchers.IO) { lib.notebooks.associate { it.id to app.graph.pageIds(it.id).size } }
    }
    val pages by produceState<List<String>>(emptyList(), chosen) {
        value = chosen?.let { withContext(Dispatchers.IO) { app.graph.pageIds(it) } }.orEmpty()
    }
    val options = lib.notebooks.filter { it.id != fromNotebookId || (fromPageId != null && it.kind == NotebookKind.PAGES && (pageCount[it.id] ?: 0) > 1) }
    fun target(n: io.github.parthkinkar.openink.model.NotebookMeta) =
        NoteLinkTargetUi(n.id, n.title, lib.folderLabel(n.folderId), n.kind == NotebookKind.CANVAS, pageCount[n.id] ?: 0)

    LinkPickerDialog(
        state = LinkPickerState(
            open = true, query = query,
            recentNotebooks = options.filter { q.isEmpty() || it.title.contains(q, true) }.sortedByDescending { it.modifiedAt }.take(if (q.isEmpty()) 6 else 40).map(::target),
            folders = lib.folders.filter { q.isEmpty() || it.name.contains(q, true) }.sortedBy { it.name.lowercase() }
                .map { f -> LinkPickerFolderUi(f.id, f.name, options.count { it.folderId == f.id }, lib.folderColorArgb(f)) }.filter { it.count > 0 },
            activeFolderName = lib.folder(folderId)?.name,
            notebooksInFolder = options.filter { it.folderId != null && it.folderId == folderId }.sortedBy { it.title.lowercase() }.map(::target),
            selectedNotebook = chosen?.let(lib::notebook)?.let(::target),
            pages = pages.mapIndexed { i, id -> LinkPickerPageUi(i, "p. ${i + 1}", isCurrentPage = id == fromPageId) },
            selectedPageIndex = page,
        ),
        actions = LinkPickerActions(
            onQueryChange = { query = it; folderId = null },
            onOpenFolder = { folderId = it },
            onSelectNotebook = { chosen = it; page = null },
            onBackToNotebooks = { chosen = null; page = null },
            onSelectPage = { page = it },
            onConfirm = { id, index ->
                if (id == fromNotebookId && index == null) Toast.makeText(context, "Pick a page of this notebook", Toast.LENGTH_SHORT).show()
                else onPick(id, index?.let(pages::getOrNull))
            },
        ),
        onDismiss = onDismiss,
        pageThumbnail = { index -> chosen?.let { id -> pages.getOrNull(index)?.let { pageThumbnail(app, id, it) } } },
    )
}

/** A small picture of a page, drawn from the saved file. */
@Composable
private fun pageThumbnail(app: OpeninkApp, notebookId: String, pageId: String): ImageBitmap? {
    val picture by produceState<ImageBitmap?>(null, notebookId, pageId) {
        value = withContext(DiskDispatcher) {
            runCatching { PngExporter.jpegForAi(app.notebookStore, notebookId, pageId, maxSide = 220).let { BitmapFactory.decodeByteArray(it, 0, it.size) }?.asImageBitmap() }.getOrNull()
        }
    }
    return picture
}
