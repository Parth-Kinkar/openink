package io.github.parthkinkar.openink.ui

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.ai.SearchHit
import io.github.parthkinkar.openink.canvas.PendingLayerReads
import io.github.parthkinkar.openink.canvas.VersionedNotebookResults
import io.github.parthkinkar.openink.help.Feature
import io.github.parthkinkar.openink.model.Folder
import io.github.parthkinkar.openink.model.NotebookKind
import io.github.parthkinkar.openink.model.NotebookMeta
import io.github.parthkinkar.openink.settings.LibrarySort
import io.github.parthkinkar.openink.settings.LibraryView
import io.github.parthkinkar.openink.storage.LibraryRepository
import io.github.parthkinkar.openink.storage.NaturalOrder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** The six quick folder colours (⋯ menu, New folder); the first is the default. */
internal val FolderColors = listOf(
    Color(0xFF62A0FF), // blue (default)
    Color(0xFFDD6BF5), // purple
    Color(0xFFF2615D), // red
    Color(0xFFFF9A3D), // orange
    Color(0xFFF2C230), // yellow
    Color(0xFF45C27A), // green
)

/** A folder's colour: its first coloured tag, else its own colour, else the default blue. */
internal fun LibraryRepository.State.folderColor(folder: Folder): Color =
    folderColorArgb(folder)?.let { Color(it) } ?: FolderColors[0]

/** One card or row. [key] is also its key in the lazy grid. */
private sealed interface Entry {
    val key: String
    data class FolderEntry(val folder: Folder) : Entry {
        override val key get() = "f:" + folder.id
    }
    data class NotebookEntry(val notebook: NotebookMeta) : Entry {
        override val key get() = "n:" + notebook.id
    }
}

private fun sortFolders(list: List<Folder>, sort: LibrarySort, state: LibraryRepository.State): List<Folder> = when (sort) {
    LibrarySort.MODIFIED -> list.sortedByDescending { state.folderModifiedAt(it.id) }
    LibrarySort.CREATED -> list.sortedByDescending { it.createdAt }
    LibrarySort.NAME_ASC -> list.sortedWith(compareBy(NaturalOrder) { it.name })
    LibrarySort.NAME_DESC -> list.sortedWith(compareBy(NaturalOrder) { it.name }).reversed()
    LibrarySort.CUSTOM -> list.sortedWith(compareBy({ it.position }, { it.createdAt }))
}

private fun sortNotebooks(list: List<NotebookMeta>, sort: LibrarySort): List<NotebookMeta> = when (sort) {
    LibrarySort.MODIFIED -> list.sortedByDescending { it.modifiedAt }
    LibrarySort.CREATED -> list.sortedByDescending { it.createdAt }
    LibrarySort.NAME_ASC -> list.sortedWith(compareBy(NaturalOrder) { it.title })
    LibrarySort.NAME_DESC -> list.sortedWith(compareBy(NaturalOrder) { it.title }).reversed()
    LibrarySort.CUSTOM -> list.sortedWith(compareBy({ it.position }, { it.createdAt }))
}

private val SortLabels = mapOf(
    LibrarySort.MODIFIED to (Sym.Schedule to "Last modified"),
    LibrarySort.CREATED to (Sym.CalendarAddOn to "Date created"),
    LibrarySort.NAME_ASC to (Sym.SortByAlpha to "Name A–Z"),
    LibrarySort.NAME_DESC to (Sym.SortByAlpha to "Name Z–A"),
    LibrarySort.CUSTOM to (Sym.DragIndicator to "Custom (drag)"),
)

/** "p. 3 · “…the words around the first match…” +2 more". */
private fun matchSummary(hits: List<SearchHit>, query: String): String {
    val first = hits.first()
    val line = first.line.trim()
    val at = line.indexOf(query.trim(), ignoreCase = true)
    val from = (at - 24).coerceAtLeast(0)
    val to = (from + 70).coerceAtMost(line.length)
    val snippet = (if (from > 0) "…" else "") + line.substring(from, to) + (if (to < line.length) "…" else "")
    val where = first.page?.let { "p. ${it + 1} · " }.orEmpty()
    val more = if (hits.size > 1) "  +${hits.size - 1} more" else ""
    return "$where“$snippet”$more"
}

/** Scroll spots of the library's views ("view key" → first visible item, its offset), as one saveable string. */
private val ScrollSpotsSaver = Saver<MutableMap<String, IntArray>, String>(
    save = { m -> m.entries.joinToString("\n") { (k, v) -> "$k\t${v[0]}\t${v[1]}" } },
    restore = { s ->
        s.lines().mapNotNull { line ->
            val p = line.split('\t')
            if (p.size == 3) p[0] to intArrayOf(p[1].toIntOrNull() ?: 0, p[2].toIntOrNull() ?: 0) else null
        }.toMap(mutableMapOf())
    },
)

/** The last search inside notebooks, so a search the user comes back to shows its results at once. */
private object LastSearch {
    var query = ""
    var hits = VersionedNotebookResults<List<SearchHit>>()
}

@Composable
fun LibraryScreen(
    folderId: String?,
    onOpenFolder: (String?) -> Unit,
    onOpenNotebook: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onImportPdfs: (List<Uri>, folderId: String?) -> Unit,
    onImportFolder: (android.net.Uri, String?) -> Unit,
    onOpenSettingsAt: (SettingsCategory) -> Unit = { onOpenSettings() },
) {
    val context = LocalContext.current
    val app = context.applicationContext as OpeninkApp
    val library = app.library
    val state by library.state.collectAsState()
    val settings by app.settings.state.collectAsState()
    val c = Oi.colors
    var dialog by remember { mutableStateOf<DialogState?>(null) }

    // Where we are: a folder (when [folderId] points at one), else one of the sidebar's pages.
    val folder = state.folder(folderId)
    val currentId = folder?.id
    var pageName by rememberSaveable { mutableStateOf(LibraryPage.HOME.name) }
    val page = LibraryPage.valueOf(pageName)

    var query by rememberSaveable { mutableStateOf("") }
    var tagFilter by rememberSaveable { mutableStateOf(listOf<String>()) }
    val taskState by app.tasks.state.collectAsState()
    var tasksView by rememberSaveable { mutableStateOf(TaskViews.TODAY) }
    // Home's "See all", a task on Home, or a reminder: open the Tasks page.
    val askedTasks = TaskJump.openPage
    LaunchedEffect(askedTasks) {
        if (askedTasks != null) {
            tasksView = askedTasks
            pageName = LibraryPage.TASKS.name
            if (folderId != null) onOpenFolder(null)
            TaskJump.openPage = null
        }
    }
    // "Show in graph" in a notebook's Related panel: open the Graph page (which takes the notebook).
    val askedGraph = GraphMemory.focusNext
    LaunchedEffect(askedGraph) {
        if (askedGraph != null) {
            tagFilter = emptyList(); query = ""
            pageName = LibraryPage.GRAPH.name
            if (folderId != null) onOpenFolder(null)
        }
    }
    fun openTaskLink(link: io.github.parthkinkar.openink.model.TaskLink) {
        if (state.notebook(link.notebookId) == null) return
        TaskJump.pending = link
        onOpenNotebook(link.notebookId)
    }
    // "Show in library" on a tab: its folder (or All notebooks), scrolled to it.
    val askedNotebook = LibraryJump.show
    LaunchedEffect(askedNotebook) {
        val nb = askedNotebook?.let { state.notebook(it) } ?: return@LaunchedEffect
        tagFilter = emptyList(); query = ""
        if (nb.folderId == null) pageName = LibraryPage.NOTEBOOKS.name
        if (folderId != nb.folderId) onOpenFolder(nb.folderId)
    }
    // A found feature that is a page of the library.
    val askedPage = FeatureJump.libraryPage
    LaunchedEffect(askedPage) {
        if (askedPage != null) {
            tagFilter = emptyList(); query = ""
            pageName = askedPage
            if (folderId != null) onOpenFolder(null)
            FeatureJump.libraryPage = null
        }
    }
    var shownFeature by remember { mutableStateOf<Feature?>(null) }
    var allFeatures by rememberSaveable { mutableStateOf<String?>(null) }
    shownFeature?.let { f -> FeatureDialog(f, onDismiss = { shownFeature = null }) }
    allFeatures?.let { words -> FeaturesDialog(words) { allFeatures = null } }
    val scrollSpots = rememberSaveable(saver = ScrollSpotsSaver) { mutableMapOf<String, IntArray>() }
    val selectedTags = tagFilter.filter { state.tag(it) != null }.toSet()
    val q = query.trim()

    var pickedSort by remember { mutableStateOf<LibrarySort?>(null) }
    val sort = pickedSort ?: settings.librarySort
    fun chooseSort(s: LibrarySort) { pickedSort = s; app.settings.setLibrarySort(s) }
    val list = settings.libraryView == LibraryView.LIST

    var selecting by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf(emptySet<String>()) }
    fun endSelecting() { selecting = false; picked = emptySet() }
    LaunchedEffect(currentId, page, selectedTags) { endSelecting() }

    val focus = LocalFocusManager.current
    fun clearSearch() { query = ""; focus.clearFocus() }
    fun goPage(p: LibraryPage) {
        clearSearch(); tagFilter = emptyList(); pageName = p.name
        if (folderId != null) onOpenFolder(null)
    }
    fun openFolder(id: String?) { clearSearch(); tagFilter = emptyList(); onOpenFolder(id) }

    // Matches inside notebooks (handwriting, text boxes, PDF text), from the search index.
    val ai by app.ai.state.collectAsState()
    LaunchedEffect(Unit) { app.ai.requestIndex() }
    // Starts from the last result for the same words: coming back from a notebook, the results are
    // there at once, so the list keeps its scroll spot.
    val versions by PendingLayerReads.versions.collectAsState()
    val result by produceState(
        LastSearch.hits.takeIf { LastSearch.query == q && q.isNotEmpty() } ?: VersionedNotebookResults<List<SearchHit>>(),
        q, state.notebooks, ai.indexVersion, versions,
    ) {
        if (q.isEmpty()) value = VersionedNotebookResults() else {
            delay(200)
            // Stamp before reading: if a hide or same-id replacement begins
            // during the search, its old result cannot be displayed.
            val startedWith = PendingLayerReads.versions.value
            val found = app.ai.search(q, state.notebooks.filterNot { state.isLocked(it.id) }.map { it.id })
            value = VersionedNotebookResults(startedWith, found)
            LastSearch.query = q; LastSearch.hits = value
        }
    }
    // Both the remembered result and the quick LastSearch seed are fenced on
    // display, rather than waiting for debounce and background indexing.
    val contentHits = result.current(versions).filterKeys { !state.isLocked(it) }

    // What the page shows. Search on Home looks through everything; elsewhere it filters the page.
    // With tags picked, the field filters the tagged items instead of searching.
    val searching = folder == null && page == LibraryPage.HOME && q.isNotEmpty() && selectedTags.isEmpty()
    val tagged = folder == null && selectedTags.isNotEmpty() && !searching
    fun nbMatches(n: NotebookMeta) = q.isEmpty() || n.title.contains(q, true) || n.id in contentHits
    fun folderMatches(f: Folder) = q.isEmpty() || f.name.contains(q, true)

    // Picks of items deleted meanwhile drop out.
    val pickedFolders = state.folders.filter { "f:" + it.id in picked }
    val pickedNotebooks = state.notebooks.filter { "n:" + it.id in picked }
    val pickedCount = pickedFolders.size + pickedNotebooks.size

    BackHandler(enabled = selecting) { endSelecting() }
    BackHandler(enabled = !selecting && (q.isNotEmpty() || selectedTags.isNotEmpty())) { clearSearch(); tagFilter = emptyList() }
    BackHandler(enabled = !selecting && q.isEmpty() && selectedTags.isEmpty() && currentId != null) { openFolder(folder?.parentId) }
    BackHandler(enabled = !selecting && q.isEmpty() && selectedTags.isEmpty() && currentId == null && page != LibraryPage.HOME) { pageName = LibraryPage.HOME.name }

    val pickPdfs = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) onImportPdfs(uris.distinct(), currentId)
    }

    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) onImportFolder(uri, currentId)
    }

    val pickNotesFolder = rememberNotesFolderPicker()

    fun openNotebook(n: NotebookMeta) {
        contentHits[n.id]?.firstOrNull()?.takeIf { q.isNotEmpty() }?.let { SearchJump.pending = SearchJump.Target(q, it) }
        onOpenNotebook(n.id)
    }
    fun tap(e: Entry) {
        if (selecting) { picked = if (e.key in picked) picked - e.key else picked + e.key; return }
        when (e) {
            is Entry.FolderEntry -> openFolder(e.folder.id)
            is Entry.NotebookEntry -> openNotebook(e.notebook)
        }
    }
    fun pathLabel(parentId: String?): String = state.pathTo(parentId).joinToString(" › ") { it.name }.ifEmpty { "Not in a folder" }
    val lockContext = LocalContext.current
    fun needsUnlock(d: DialogState): Boolean = when (d) {
        is DialogState.RemoveLock -> true
        is DialogState.Export -> state.isLocked(d.notebook.id)
        is DialogState.ExportMany -> state.anyLocked(emptyList(), d.notebooks.map { it.id })
        is DialogState.Delete -> when (val t = d.target) {
            is Target.FolderItem -> state.anyLocked(listOf(t.id), emptyList())
            is Target.NotebookItem -> state.isLocked(t.id)
        }
        DialogState.DeleteMany -> state.anyLocked(pickedFolders.map { it.id }, pickedNotebooks.map { it.id })
        else -> false
    }
    /** Opens a dialog; exporting, deleting or unlocking something locked asks for the screen lock first. */
    val onAction: (DialogState) -> Unit = { d ->
        val go = { if (d is DialogState.RemoveLock) library.setLocked(d.notebook.id, false) else dialog = d }
        if (!needsUnlock(d)) go()
        else lockContext.activity()?.let { app.lock.unlock(it, if (d is DialogState.RemoveLock) d.notebook.title else "Locked notebooks", go) }
    }

    // Locked again (the user left Openink): a dialog about something locked doesn't stay open.
    val unlocked by app.lock.unlocked.collectAsState()
    LaunchedEffect(unlocked) { if (!unlocked && dialog?.let(::needsUnlock) == true) dialog = null }

    // ---- New menu -----------------------------------------------------------------------
    var newMenu by remember { mutableStateOf(false) }
    var focusCard by remember { mutableStateOf(false) }
    val newMenuContent: @Composable () -> Unit = {
        NewMenuItems(
            onNotebook = { newMenu = false; dialog = DialogState.NewNotebook(currentId, NotebookKind.PAGES) },
            onCanvas = { newMenu = false; dialog = DialogState.NewNotebook(currentId, NotebookKind.CANVAS) },
            onPdf = { newMenu = false; pickPdfs.launch(arrayOf("application/pdf")) },
            onPdfFolder = { newMenu = false; pickFolder.launch(null) },
            onFolder = { newMenu = false; dialog = DialogState.NewFolder(currentId) },
        )
    }

    StylusPreviewHost(Modifier.background(c.bg)) {
        val wide = maxWidth >= 1000.dp
        val sidebar = wide && !settings.sidebarCollapsed
        val navPage = if (folder != null) LibraryPage.FOLDERS else page
        val topFolderCount = state.folders.count { it.parentId == null }
        Row(Modifier.fillMaxSize()) {
            if (sidebar) {
              FocusScope { focus -> Box {
                LibrarySidebar(
                    page = if (tagged) null else navPage,
                    folderCount = topFolderCount,
                    notebookCount = state.notebooks.size,
                    favouriteCount = state.notebooks.count { it.favorite },
                    taskCount = taskState.open.size,
                    tags = state.sortedTags,
                    tagCounts = state.tags.associate { it.id to state.tagUseCount(it.id) },
                    selectedTags = selectedTags,
                    onPage = ::goPage,
                    onTag = { id ->
                        if (folderId != null) onOpenFolder(null)
                        clearSearch()
                        tagFilter = if (id in selectedTags) selectedTags.toList() - id else selectedTags.toList() + id
                    },
                    onManageTags = { dialog = DialogState.ManageTags },
                    onCollapse = { app.settings.setSidebarCollapsed(true) },
                    onSettings = onOpenSettings,
                    onSettingsAt = onOpenSettingsAt,
                    newButton = {
                        Box {
                            Row(
                                Modifier.fillMaxWidth().height(48.dp).shadow(10.dp, RoundedCornerShape(14.dp), ambientColor = c.primary, spotColor = c.primary)
                                    .clip(RoundedCornerShape(14.dp)).background(c.primary).clickable { newMenu = true }.padding(start = 16.dp, end = 14.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                SymIcon(Sym.Add, size = 24.dp, tint = c.onPrimary)
                                Text("New", style = OiType.LabelStrong, color = c.onPrimary, modifier = Modifier.weight(1f))
                                SymIcon(Sym.ExpandMore, size = 20.dp, tint = c.onPrimary)
                            }
                            OiMenu(newMenu, { newMenu = false }, width = 300.dp) { newMenuContent() }
                        }
                    },
                    focus = focus,
                    onFocusOpen = { focusCard = !focusCard },
                    onFocusPauseResume = {
                        when (focus.status) {
                            FocusStatus.PAUSED -> app.focus.resume()
                            FocusStatus.FOCUS_DONE, FocusStatus.BREAK_OVER -> app.focus.start()
                            else -> app.focus.pause()
                        }
                    },
                    onFocusSkip = { app.focus.skip() },
                )
                FocusSideCardPopup(focusCard, { focusCard = false }, focus, 264.dp)
              } }
            } else {
              FocusScope { focus -> Box {
                LibraryRail(
                    page = if (tagged) null else navPage,
                    showExpand = wide,
                    onExpand = { app.settings.setSidebarCollapsed(false) },
                    onPage = ::goPage,
                    onTags = { dialog = DialogState.ManageTags },
                    onSettings = onOpenSettings,
                    onSettingsAt = onOpenSettingsAt,
                    tagsSelected = tagged,
                    newButton = {
                        Box {
                            Box(
                                Modifier.size(56.dp).shadow(10.dp, RoundedCornerShape(18.dp), ambientColor = c.primary, spotColor = c.primary)
                                    .clip(RoundedCornerShape(18.dp)).background(c.primary).clickable { newMenu = true },
                                contentAlignment = Alignment.Center,
                            ) { SymIcon(Sym.Add, size = 28.dp, tint = c.onPrimary, contentDescription = "New") }
                            OiMenu(newMenu, { newMenu = false }, offset = DpOffset(66.dp, (-56).dp), width = 300.dp) { newMenuContent() }
                        }
                    },
                    focus = focus,
                    onFocusOpen = { focusCard = !focusCard },
                )
                FocusSideCardPopup(focusCard, { focusCard = false }, focus, 88.dp)
              } }
            }

            // ---- Main area ---------------------------------------------------------------
            BoxWithConstraints(Modifier.weight(1f).fillMaxSize()) {
                val pad = if (wide) 32.dp else 24.dp
                val gap = if (wide) 17.dp else 16.dp
                val contentW = maxWidth - pad * 2
                val cols = ((contentW + gap) / (190.dp + gap)).toInt().coerceAtLeast(2)
                // Home previews fill whole rows: one row of cards on wide screens, two on narrow ones.
                val preview = if (cols >= 5) cols - 1 else cols * 2 - 1
                val searchFocus = remember { FocusRequester() }

                // Entries in the order shown, for select all and drag.
                val entries: List<Entry> = remember(state, currentId, page, q, contentHits, selectedTags, sort, searching, tagged, settings.notebooksByFolder) {
                    when {
                        folder != null -> sortFolders(state.foldersIn(currentId).filter(::folderMatches), sort, state).map { Entry.FolderEntry(it) } +
                            sortNotebooks(state.notebooksIn(currentId).filter(::nbMatches), sort).map { Entry.NotebookEntry(it) }
                        searching -> {
                            state.folders.filter(::folderMatches).map { Entry.FolderEntry(it) } +
                                state.notebooks.filter(::nbMatches).map { Entry.NotebookEntry(it) }
                        }
                        tagged -> {
                            fun t(tags: List<String>) = tags.any { it in selectedTags }
                            sortFolders(state.folders.filter { t(it.tags) && folderMatches(it) }, sort, state).map { Entry.FolderEntry(it) } +
                                sortNotebooks(state.notebooks.filter { t(it.tags) && nbMatches(it) }, sort).map { Entry.NotebookEntry(it) }
                        }
                        // The top level only (a folder moved into another one leaves this page); a filter searches every depth.
                        page == LibraryPage.FOLDERS -> sortFolders(if (q.isEmpty()) state.foldersIn(null) else state.folders.filter(::folderMatches), sort, state).map { Entry.FolderEntry(it) }
                        page == LibraryPage.NOTEBOOKS -> {
                            val nbs = state.notebooks.filter(::nbMatches)
                            if (settings.notebooksByFolder) {
                                val order = listOf<String?>(null) + folderTree(state).map { it.first.id }
                                order.flatMap { fid -> sortNotebooks(nbs.filter { it.folderId == fid }, sort) }.map { Entry.NotebookEntry(it) }
                            } else sortNotebooks(nbs, sort).map { Entry.NotebookEntry(it) }
                        }
                        page == LibraryPage.RECENT -> settings.recentNotebooks.mapNotNull { state.notebook(it) }.filter(::nbMatches).map { Entry.NotebookEntry(it) }
                        page == LibraryPage.FAVOURITES -> sortNotebooks(state.notebooks.filter { it.favorite && nbMatches(it) }, sort).map { Entry.NotebookEntry(it) }
                        else -> emptyList()
                    }
                }

                // ---- Dragging (folder pages): reorder, or drop onto a folder to move into it ----
                // Each view (folder, page, grid or list, search, tags) keeps its own scroll spot, so
                // going back to it (closing a notebook, leaving a subfolder) lands where the user was.
                val spotKey = "$currentId|$page|$list|$tagged|$searching"
                val gridState = remember(spotKey) { scrollSpots[spotKey]?.let { LazyGridState(it[0], it[1]) } ?: LazyGridState() }
                LaunchedEffect(gridState) {
                    snapshotFlow { gridState.firstVisibleItemIndex to gridState.firstVisibleItemScrollOffset }
                        .collect { (i, o) -> scrollSpots[spotKey] = intArrayOf(i, o) }
                }
                LaunchedEffect(gridState, askedNotebook) {
                    val nb = askedNotebook?.let { state.notebook(it) } ?: return@LaunchedEffect
                    if (currentId != nb.folderId || folder == null && page != LibraryPage.NOTEBOOKS || tagged || searching) return@LaunchedEffect
                    // Screen by screen until it's there: headers and folders come before it.
                    var at = 0
                    while (true) {
                        gridState.scrollToItem(at)
                        withFrameNanos { }
                        val seen = gridState.layoutInfo.visibleItemsInfo
                        val last = seen.lastOrNull()?.index ?: break
                        seen.firstOrNull { it.key == "n:" + nb.id }?.let { gridState.scrollToItem(it.index); at = -1 }
                        if (at < 0 || last <= at || last >= gridState.layoutInfo.totalItemsCount - 1) break
                        at = last
                    }
                    LibraryJump.show = null
                }
                var dragKey by remember { mutableStateOf<String?>(null) }
                var dragOrder by remember { mutableStateOf<List<Entry>?>(null) }
                var dropFolderId by remember { mutableStateOf<String?>(null) }
                var pointer by remember { mutableStateOf(Offset.Zero) }
                var grab by remember { mutableStateOf(Offset.Zero) }
                // Inside a folder, and on All folders (reorders folders, or drops one into another).
                val canDrag = !selecting && q.isEmpty() && !searching && !tagged && (folder != null || page == LibraryPage.FOLDERS)
                val shown = dragOrder ?: entries
                val haptics = LocalHapticFeedback.current

                fun followPointer() {
                    val order = dragOrder ?: return
                    val dragged = order.firstOrNull { it.key == dragKey } ?: return
                    val visible = gridState.layoutInfo.visibleItemsInfo
                    val target = visible.firstOrNull { info ->
                        info.key != dragKey && order.any { it.key == info.key } &&
                            pointer.x >= info.offset.x && pointer.x < info.offset.x + info.size.width &&
                            pointer.y >= info.offset.y && pointer.y < info.offset.y + info.size.height
                    }
                    val targetEntry = target?.let { t -> order.firstOrNull { it.key == t.key } }
                    dropFolderId = null
                    val newOrder: List<Entry> = when {
                        target == null || targetEntry == null -> return
                        dragged is Entry.NotebookEntry && targetEntry is Entry.FolderEntry -> { dropFolderId = targetEntry.folder.id; return }
                        dragged is Entry.FolderEntry && targetEntry is Entry.NotebookEntry -> return
                        dragged is Entry.FolderEntry -> {
                            val frac = if (list) (pointer.y - target.offset.y) / target.size.height else (pointer.x - target.offset.x) / target.size.width
                            if (frac in 0.3f..0.7f) { dropFolderId = (targetEntry as Entry.FolderEntry).folder.id; return }
                            val without = order.filter { it.key != dragged.key }
                            val at = without.indexOf(targetEntry) + if (frac > 0.5f) 1 else 0
                            without.toMutableList().apply { add(at, dragged) }
                        }
                        else -> {
                            val from = order.indexOf(dragged)
                            val to = order.indexOf(targetEntry)
                            order.toMutableList().apply { add(to, removeAt(from)) }
                        }
                    }
                    if (newOrder == order) return
                    val first = gridState.firstVisibleItemIndex
                    val firstOffset = gridState.firstVisibleItemScrollOffset
                    dragOrder = newOrder
                    gridState.requestScrollToItem(first, firstOffset)
                }

                fun endDrag(commit: Boolean) {
                    val order = dragOrder
                    val dragged = order?.firstOrNull { it.key == dragKey }
                    val drop = dropFolderId
                    if (commit && order != null && dragged != null) {
                        if (drop != null) {
                            when (dragged) {
                                is Entry.FolderEntry -> library.moveFolder(dragged.folder.id, drop)
                                is Entry.NotebookEntry -> library.moveNotebook(dragged.notebook.id, drop)
                            }
                            Toast.makeText(context, "Moved to ${state.folder(drop)?.name ?: "folder"}", Toast.LENGTH_SHORT).show()
                        } else if (order.map { it.key } != entries.map { it.key }) {
                            library.setOrder(
                                order.filterIsInstance<Entry.FolderEntry>().map { it.folder.id },
                                order.filterIsInstance<Entry.NotebookEntry>().map { it.notebook.id },
                            )
                            chooseSort(LibrarySort.CUSTOM)
                        }
                    }
                    dragOrder = null; dragKey = null; dropFolderId = null
                }

                val density = LocalDensity.current
                LaunchedEffect(dragKey) {
                    if (dragKey == null) return@LaunchedEffect
                    val edge = with(density) { 90.dp.toPx() }
                    val maxSpeed = with(density) { 22.dp.toPx() }
                    while (true) {
                        withFrameNanos { }
                        val height = gridState.layoutInfo.viewportSize.height
                        val speed = when {
                            pointer.y < edge -> -maxSpeed * ((edge - pointer.y) / edge).coerceAtMost(1f)
                            pointer.y > height - edge -> maxSpeed * ((pointer.y - (height - edge)) / edge).coerceAtMost(1f)
                            else -> 0f
                        }
                        if (speed != 0f) {
                            try { gridState.scrollBy(speed) } catch (e: CancellationException) { if (!isActive) throw e }
                            followPointer()
                        }
                    }
                }

                /** Press-and-hold drag, tap, selection highlight and drop hover for one card or row. */
                @Composable
                fun Modifier.entryGestures(e: Entry, shape: RoundedCornerShape): Modifier {
                    val dragging = e.key == dragKey
                    val dropHover = e is Entry.FolderEntry && e.folder.id == dropFolderId
                    val preview = if (e is Entry.NotebookEntry) {
                        Modifier.notebookStylusPreview(e.notebook, enabled = !selecting && dragKey == null && dialog == null)
                    } else Modifier
                    return this.then(preview)
                        .zIndex(if (dragging) 1f else 0f)
                        .graphicsLayer {
                            if (dropHover) { scaleX = 1.05f; scaleY = 1.05f }
                            if (!dragging) return@graphicsLayer
                            val info = gridState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == e.key } ?: return@graphicsLayer
                            translationX = pointer.x - grab.x - info.offset.x
                            translationY = pointer.y - grab.y - info.offset.y
                            val s = if (dropFolderId != null) 0.85f else 1.06f
                            scaleX = s; scaleY = s
                            alpha = if (dropFolderId != null) 0.85f else 1f
                            shadowElevation = 16f
                        }
                        .pointerInput(e.key, canDrag) {
                            if (!canDrag) return@pointerInput
                            val gesture = currentCoroutineContext()[Job]
                            detectDragGesturesAfterLongPress(
                                onDragStart = { offset ->
                                    val info = gridState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == e.key }
                                    if (info != null) {
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        grab = offset
                                        pointer = Offset(info.offset.x + offset.x, info.offset.y + offset.y)
                                        dragOrder = entries
                                        dragKey = e.key
                                    }
                                },
                                onDrag = { change, amount -> if (dragKey == e.key) { change.consume(); pointer += amount; followPointer() } },
                                onDragEnd = { if (dragKey == e.key) endDrag(commit = true) },
                                onDragCancel = { if (dragKey == e.key) endDrag(commit = gesture?.isActive == false) },
                            )
                        }
                        .clip(shape)
                        .then(if (dropHover) Modifier.border(3.dp, c.primary, shape) else Modifier)
                        .clickable(enabled = dragKey == null) { tap(e) }
                }

                @Composable
                fun Card(e: Entry, meta: String? = null) {
                    val selection = if (selecting) e.key in picked else null
                    when (e) {
                        is Entry.FolderEntry -> FolderCard(
                            state.folderColor(e.folder), e.folder.name,
                            meta ?: itemsLabel(state.itemCount(e.folder.id)),
                            hasItems = state.itemCount(e.folder.id) > 0, selection = selection,
                            modifier = Modifier.entryGestures(e, RoundedCornerShape(18.dp)),
                        ) { ItemMenuButton(state, library, Target.FolderItem(e.folder), onAction) }
                        is Entry.NotebookEntry -> NotebookCard(
                            e.notebook, meta ?: notebookMetaLabel(e.notebook),
                            state.notebookColorArgb(e.notebook)?.let { Color(it) }, selection,
                            modifier = Modifier.entryGestures(e, RoundedCornerShape(16.dp)),
                        ) { ItemMenuButton(state, library, Target.NotebookItem(e.notebook), onAction) }
                    }
                }

                @Composable
                fun ListItem(e: Entry, first: Boolean, last: Boolean, second: String? = null) {
                    val selection = if (selecting) e.key in picked else null
                    val shape = RoundedCornerShape(
                        topStart = if (first) 18.dp else 0.dp, topEnd = if (first) 18.dp else 0.dp,
                        bottomStart = if (last) 18.dp else 0.dp, bottomEnd = if (last) 18.dp else 0.dp,
                    )
                    Box(Modifier.background(c.card, shape).entryGestures(e, shape).padding(horizontal = 4.dp, vertical = if (first || last) 2.dp else 0.dp)) {
                        when (e) {
                            is Entry.FolderEntry -> FolderListRow(
                                state.folderColor(e.folder), e.folder.name,
                                second ?: itemsLabel(state.itemCount(e.folder.id)),
                                relativeTime(state.folderModifiedAt(e.folder.id)), selection, divider = !last,
                            ) { ItemMenuButton(state, library, Target.FolderItem(e.folder), onAction) }
                            is Entry.NotebookEntry -> NotebookListRow(
                                e.notebook, second ?: pathLabel(e.notebook.folderId),
                                state.tagsOf(e.notebook.tags), showTags = wide,
                                relativeTime(e.notebook.modifiedAt), selection, divider = !last,
                            ) { ItemMenuButton(state, library, Target.NotebookItem(e.notebook), onAction) }
                        }
                    }
                }

                fun LazyGridScope.full(key: String, content: @Composable () -> Unit) =
                    item(key = key, span = { GridItemSpan(maxLineSpan) }) { content() }

                /** A group of entries, as cards or list rows. */
                fun LazyGridScope.entriesBlock(items: List<Entry>, asList: Boolean, second: (Entry) -> String? = { null }) {
                    if (asList) {
                        items.forEachIndexed { i, e ->
                            item(key = e.key, span = { GridItemSpan(maxLineSpan) }) {
                                Box(Modifier.animateItem()) { ListItem(e, i == 0, i == items.lastIndex, second(e)) }
                            }
                        }
                    } else {
                        items.forEach { e -> item(key = e.key) { Box(Modifier.then(if (e.key == dragKey) Modifier else Modifier.animateItem())) { Card(e) } } }
                    }
                }

                fun LazyGridScope.spacer(key: String, h: androidx.compose.ui.unit.Dp) = full(key) { Spacer(Modifier.height(h)) }

                Column(Modifier.fillMaxSize()) {
                    if (folder == null && page == LibraryPage.TASKS && !tagged) {
                        TasksPage(wide, pad, tasksView, TasksPageActions(openLink = ::openTaskLink))
                        return@Column
                    }
                    if (folder == null && page == LibraryPage.GRAPH && !tagged) {
                        GraphPageWired(
                            wide = wide, pad = pad, lib = state,
                            onOpenNotebook = onOpenNotebook,
                            onAddTag = { id -> state.notebook(id)?.let { dialog = DialogState.Tags(Target.NotebookItem(it)) } },
                            onOpenSettingsAt = onOpenSettingsAt,
                            onNewNotebook = { dialog = DialogState.NewNotebook(null, NotebookKind.PAGES) },
                        )
                        return@Column
                    }
                    // ---- Top bar --------------------------------------------------------
                    TopBar(
                        wide = wide, pad = pad,
                        title = when {
                            folder != null -> folder.name
                            tagged -> "Tagged"
                            page == LibraryPage.HOME -> if (searching) "Search" else greeting()
                            else -> page.label
                        },
                        count = when {
                            tagged -> entries.size
                            folder != null || page == LibraryPage.HOME -> null
                            page == LibraryPage.FOLDERS -> topFolderCount
                            page == LibraryPage.NOTEBOOKS -> state.notebooks.size
                            else -> null
                        },
                        subtitle = when {
                            folder == null && page == LibraryPage.RECENT -> "Notebooks you opened, newest first"
                            folder == null && page == LibraryPage.FAVOURITES -> "Starred notebooks, wherever they are"
                            else -> null
                        },
                        folder = folder,
                        folderColor = folder?.let { state.folderColor(it) },
                        breadcrumb = folder?.let { f -> listOf<Pair<String, () -> Unit>>("All folders" to { goPage(LibraryPage.FOLDERS) }) + state.pathTo(f.parentId).map { p -> p.name to { openFolder(p.id) } } },
                        onBack = { openFolder(folder?.parentId) },
                        folderMenu = { folder?.let { ItemMenuButton(state, library, Target.FolderItem(it), onAction) } },
                        query = query, onQuery = { query = it }, searchFocus = searchFocus,
                        placeholder = when {
                            folder != null -> "Search in ${folder.name}"
                            tagged -> "Filter tagged"
                            page == LibraryPage.HOME -> "Search titles, handwriting, PDFs"
                            page == LibraryPage.FOLDERS -> "Filter folders"
                            page == LibraryPage.RECENT -> "Filter recent"
                            else -> "Filter notebooks"
                        },
                        showSearch = true,
                        onCancelSearch = if (searching) ({ clearSearch() }) else null,
                        focusAction = if (folder == null && page == LibraryPage.HOME && !tagged && !searching) ({ FocusTopButtonWired(compact = !wide); StatsTopButton(compact = !wide) }) else null,
                        sortMenu = if (page == LibraryPage.RECENT && folder == null || searching) null else ({ open, close ->
                            SortMenuContent(sort, byFolder = if (folder == null && page == LibraryPage.NOTEBOOKS && !tagged) settings.notebooksByFolder else null,
                                onSort = { close(); chooseSort(it); if (folder == null && page == LibraryPage.NOTEBOOKS) app.settings.setNotebooksByFolder(false) },
                                onByFolder = { close(); app.settings.setNotebooksByFolder(true) })
                        }),
                        sortLabel = if (folder == null && page == LibraryPage.NOTEBOOKS && !tagged && settings.notebooksByFolder) (Sym.FolderOpen to "By folder") else (SortLabels.getValue(sort).first to SortLabels.getValue(sort).second.removePrefix("Last ").replaceFirstChar { it.uppercase() }),
                        showViewToggle = !(folder == null && page == LibraryPage.HOME && !searching && !tagged),
                        list = list, onList = { app.settings.setLibraryView(if (it) LibraryView.LIST else LibraryView.GRID) },
                        selecting = selecting,
                        canSelect = !(folder == null && page == LibraryPage.HOME && !searching) || true,
                        onSelect = { if (selecting) endSelecting() else selecting = true },
                        tags = if (!wide && folder == null && (page == LibraryPage.HOME || tagged) && !searching) state.sortedTags else emptyList(),
                        selectedTags = selectedTags,
                        onTag = { id -> tagFilter = if (id in selectedTags) selectedTags.toList() - id else selectedTags.toList() + id },
                        onAllTags = { tagFilter = emptyList() },
                        onEditTags = { dialog = DialogState.ManageTags },
                        pickedTags = if (wide && tagged) state.sortedTags.filter { it.id in selectedTags } else emptyList(),
                    )

                    val onHome = folder == null && page == LibraryPage.HOME && !searching && !tagged
                    // The welcome screen only while there's nothing at all (tasks due today show on Home).
                    val libraryEmpty = state.folders.isEmpty() && state.notebooks.isEmpty() && taskState.dueToday().isEmpty()
                    if (onHome && libraryEmpty) {
                        WelcomeEmpty(
                            Modifier.weight(1f),
                            onNotebook = { dialog = DialogState.NewNotebook(null, NotebookKind.PAGES) },
                            onPdf = { pickPdfs.launch(arrayOf("application/pdf")) },
                            onFolder = { dialog = DialogState.NewFolder(null) },
                            notesFolder = { NotesFolderWelcome(pickNotesFolder) },
                        )
                        return@Column
                    }

                    LazyVerticalGrid(
                        columns = GridCells.Fixed(cols),
                        state = gridState,
                        contentPadding = PaddingValues(start = pad, end = pad, top = 4.dp, bottom = if (selecting) 120.dp else 32.dp),
                        horizontalArrangement = Arrangement.spacedBy(gap),
                        verticalArrangement = Arrangement.spacedBy(if (list && !onHome) 0.dp else 16.dp),
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    ) {
                        // Column titles above list rows (not on Home, search results or Recent's own order).
                        if (list && !searching && (folder != null || (!onHome && page != LibraryPage.RECENT))) {
                            full("colhdr") {
                                ListColumnHeader(showTags = wide, sort = sort, onSort = {
                                    chooseSort(it)
                                    if (folder == null && page == LibraryPage.NOTEBOOKS) app.settings.setNotebooksByFolder(false)
                                })
                            }
                        }
                        when {
                            onHome -> {
                                val recents = settings.recentNotebooks.mapNotNull { state.notebook(it) }.take(3)
                                    .ifEmpty { state.notebooks.sortedByDescending { it.modifiedAt }.take(3) }
                                if (recents.isNotEmpty()) {
                                    full("h:jump") { OiSectionHeader("Jump back in", linkLabel = "See all", onLink = { goPage(LibraryPage.RECENT) }, modifier = Modifier.padding(top = 6.dp)) }
                                    full("jump") {
                                        val cardW = if (contentW >= 960.dp) (contentW - 32.dp) / 3 else 342.dp
                                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                            recents.forEach { n ->
                                                RecentCard(
                                                    n, pathLabel(n.folderId),
                                                    Modifier.width(cardW).notebookStylusPreview(n, enabled = dialog == null && !selecting),
                                                ) { openNotebook(n) }
                                            }
                                        }
                                    }
                                    spacer("s1", 10.dp)
                                }
                                if (taskState.dueToday().isNotEmpty()) {
                                    full("today") {
                                        HomeTodayTasks(
                                            onSeeAll = { TaskJump.openPage = TaskViews.TODAY },
                                            onOpenLink = ::openTaskLink,
                                            onOpenTask = { t -> TaskJump.openTask = t.id; TaskJump.openPage = TaskViews.TODAY },
                                        )
                                    }
                                    spacer("s1b", 10.dp)
                                }
                                val folders = sortFolders(state.foldersIn(null), sort, state)
                                full("h:folders") {
                                    OiSectionHeader("Folders", topFolderCount.takeIf { it > 0 }, linkLabel = if (topFolderCount > preview) "All $topFolderCount folders" else null, onLink = { goPage(LibraryPage.FOLDERS) })
                                }
                                folders.take(preview).forEach { f -> item(key = "f:" + f.id) { Card(Entry.FolderEntry(f)) } }
                                item(key = "new:folder") { NewItemCard(Sym.CreateNewFolder, "New folder", Modifier.fillMaxWidth().height(132.dp)) { dialog = DialogState.NewFolder(null) } }
                                spacer("s2", 10.dp)
                                val nbs = sortNotebooks(state.notebooks, sort)
                                full("h:notebooks") {
                                    OiSectionHeader("Notebooks", state.notebooks.size.takeIf { it > 0 }, linkLabel = if (state.notebooks.size > preview) "All ${state.notebooks.size} notebooks" else null, onLink = { goPage(LibraryPage.NOTEBOOKS) })
                                }
                                nbs.take(preview).forEach { n -> item(key = "n:" + n.id) { Card(Entry.NotebookEntry(n)) } }
                                item(key = "new:notebook") { NewItemCard(Sym.NoteAdd, "New notebook", Modifier.fillMaxWidth().aspectRatio(198f / 236f)) { dialog = DialogState.NewNotebook(null, NotebookKind.PAGES) } }
                            }
                            searching -> {
                                val titleFolders = entries.filterIsInstance<Entry.FolderEntry>()
                                val titleNbs = entries.filterIsInstance<Entry.NotebookEntry>().filter { it.notebook.title.contains(q, true) }
                                val inside = entries.filterIsInstance<Entry.NotebookEntry>().filter { !it.notebook.title.contains(q, true) && it.notebook.id in contentHits }
                                val total = titleFolders.size + titleNbs.size + inside.size
                                full("count") { Text(if (total == 0) "" else "$total ${if (total == 1) "match" else "matches"} for “$q”", style = OiType.Body, color = c.textMuted) }
                                full("features") { FeatureStrip(q, onPick = { focus.clearFocus(); if (!goStraight(it)) shownFeature = it }, onAll = { focus.clearFocus(); allFeatures = q }) }
                                if (total == 0) full("none") { NoResults(q, recognitionOff = !settings.handwritingOn) }
                                if (titleFolders.isNotEmpty() || titleNbs.isNotEmpty()) {
                                    full("h:titles") { OiSectionHeader("In titles", titleFolders.size + titleNbs.size, leading = { SymIcon(Sym.Title) }, modifier = Modifier.padding(top = 10.dp, bottom = 10.dp)) }
                                    entriesBlock(titleFolders + titleNbs, asList = true) { e -> (e as? Entry.FolderEntry)?.let { "in " + pathLabel(it.folder.parentId) } }
                                }
                                if (inside.isNotEmpty()) {
                                    full("h:inside") { OiSectionHeader("Inside notebooks", inside.size, leading = { SymIcon(Sym.Draw) }, modifier = Modifier.padding(top = 18.dp, bottom = 10.dp)) }
                                    entriesBlock(inside, asList = true) { e -> contentHits[(e as Entry.NotebookEntry).notebook.id]?.let { matchSummary(it, q) } }
                                }
                            }
                            tagged -> {
                                val fs = entries.filterIsInstance<Entry.FolderEntry>()
                                val ns = entries.filterIsInstance<Entry.NotebookEntry>()
                                if (entries.isEmpty()) full("none") { if (q.isNotEmpty()) NoResults(q, false) else EmptyBlock(Sym.Sell, c.field, c.textMuted, "Nothing with these tags yet", "Add tags with ⋯ → Tags… on a folder or notebook.") }
                                if (fs.isNotEmpty()) { full("h:tf") { OiSectionHeader("Folders", fs.size, modifier = Modifier.padding(top = 6.dp, bottom = if (list) 10.dp else 0.dp)) }; entriesBlock(fs, list) }
                                if (ns.isNotEmpty()) { full("h:tn") { OiSectionHeader("Notebooks", ns.size, modifier = Modifier.padding(top = 16.dp, bottom = if (list) 10.dp else 0.dp)) }; entriesBlock(ns, list) }
                            }
                            folder != null -> {
                                val fs = shown.filterIsInstance<Entry.FolderEntry>()
                                val ns = shown.filterIsInstance<Entry.NotebookEntry>()
                                if (entries.isEmpty() && q.isNotEmpty()) full("none") { NoResults(q, recognitionOff = !settings.handwritingOn) }
                                else if (entries.isEmpty()) full("empty") {
                                    EmptyBlock(
                                        Sym.FolderOpen, state.folderColor(folder).copy(alpha = 0.18f), folderIconColor(state.folderColor(folder)),
                                        "This folder is empty", "Add a notebook, or drag notebooks here from another folder.",
                                        Modifier.fillMaxWidth().padding(top = 40.dp),
                                    ) {
                                        OiButton("New notebook", { dialog = DialogState.NewNotebook(currentId, NotebookKind.PAGES) }, sym = Sym.NoteAdd)
                                        OiButton("Folder", { dialog = DialogState.NewFolder(currentId) }, kind = OiButtonKind.Secondary, sym = Sym.CreateNewFolder)
                                    }
                                } else {
                                    if (fs.isNotEmpty() || !list) full("h:ff") { OiSectionHeader("Folders", fs.size.takeIf { it > 0 }, modifier = Modifier.padding(top = 6.dp, bottom = if (list) 10.dp else 0.dp)) }
                                    if (fs.isNotEmpty() || !list) entriesBlock(fs, list)
                                    if (!list && !selecting && q.isEmpty()) item(key = "new:folder") { NewItemCard(Sym.CreateNewFolder, "New folder", Modifier.fillMaxWidth().height(132.dp)) { dialog = DialogState.NewFolder(currentId) } }
                                    spacer("s3", 10.dp)
                                    full("h:fn") { OiSectionHeader("Notebooks", ns.size.takeIf { it > 0 }, modifier = Modifier.padding(top = if (list) 14.dp else 0.dp, bottom = if (list) 10.dp else 0.dp)) }
                                    // Inside a folder the path is known, so the second line says what kind it is.
                                    entriesBlock(ns, list) { e -> val n = (e as Entry.NotebookEntry).notebook; if (n.kind == NotebookKind.CANVAS) "Infinite canvas" else "Edited " + relativeTime(n.modifiedAt).replaceFirstChar { it.lowercase() } }
                                    if (!list && !selecting && q.isEmpty()) item(key = "new:notebook") { NewItemCard(Sym.NoteAdd, "New notebook", Modifier.fillMaxWidth().aspectRatio(198f / 236f)) { dialog = DialogState.NewNotebook(currentId, NotebookKind.PAGES) } }
                                }
                            }
                            page == LibraryPage.FOLDERS -> {
                                if (entries.isEmpty()) full("none") { if (q.isNotEmpty()) NoResults(q, false) else EmptyBlock(Sym.Folder, c.field, c.textMuted, "No folders yet", "Folders keep your notebooks together.") { OiButton("New folder", { dialog = DialogState.NewFolder(null) }, sym = Sym.CreateNewFolder) } }
                                if ((sort == LibrarySort.NAME_ASC || sort == LibrarySort.NAME_DESC) && dragOrder == null) {
                                    entries.groupBy { (it as Entry.FolderEntry).folder.name.firstOrNull()?.uppercaseChar()?.takeIf { ch -> ch.isLetter() } ?: '#' }.forEach { (letter, group) ->
                                        full("h:$letter") { Text("$letter", style = OiType.Section, color = c.primary, modifier = Modifier.padding(top = 8.dp, bottom = if (list) 10.dp else 0.dp)) }
                                        entriesBlock(group, list) { e -> if (list) "in " + pathLabel((e as Entry.FolderEntry).folder.parentId) else null }
                                    }
                                } else entriesBlock(shown, list) { e -> if (list) "in " + pathLabel((e as Entry.FolderEntry).folder.parentId) else null }
                            }
                            page == LibraryPage.NOTEBOOKS && settings.notebooksByFolder -> {
                                if (entries.isEmpty()) full("none") { if (q.isNotEmpty()) NoResults(q, !settings.handwritingOn) else EmptyBlock(Sym.MenuBook, c.field, c.textMuted, "No notebooks yet", "Start one with the New button.") }
                                entries.groupBy { (it as Entry.NotebookEntry).notebook.folderId }.forEach { (fid, group) ->
                                    val f = state.folder(fid)
                                    full("h:g:$fid") {
                                        if (f == null) OiSectionHeader("Not in a folder", group.size, leading = { SymIcon(Sym.Inbox) }, modifier = Modifier.padding(top = 8.dp, bottom = if (list) 10.dp else 0.dp))
                                        else OiSectionHeader(
                                            f.name, group.size,
                                            leading = { SymIcon(Sym.Folder, tint = folderIconColor(state.folderColor(f)), filled = true) },
                                            prefix = state.pathTo(f.parentId).joinToString(" › ") { it.name }.takeIf { it.isNotEmpty() }?.plus(" ›"),
                                            linkLabel = "Open folder", onLink = { openFolder(f.id) },
                                            modifier = Modifier.padding(top = 8.dp, bottom = if (list) 10.dp else 0.dp),
                                        )
                                    }
                                    entriesBlock(group, list) { e -> val n = (e as Entry.NotebookEntry).notebook; if (n.kind == NotebookKind.CANVAS) "Infinite canvas" else "Edited " + relativeTime(n.modifiedAt).replaceFirstChar { it.lowercase() } }
                                }
                            }
                            else -> {
                                if (entries.isEmpty()) full("none") {
                                    when {
                                        q.isNotEmpty() -> NoResults(q, !settings.handwritingOn)
                                        page == LibraryPage.FAVOURITES -> EmptyBlock(Sym.Star, c.field, OiAccent.Star, "No favourites yet", "Star a notebook from its ⋮ menu to keep it here.")
                                        page == LibraryPage.RECENT -> EmptyBlock(Sym.Schedule, c.field, c.textMuted, "Nothing opened yet", "Notebooks you open show up here.")
                                        else -> EmptyBlock(Sym.MenuBook, c.field, c.textMuted, "No notebooks yet", "Start one with the New button.")
                                    }
                                }
                                entriesBlock(entries, list)
                                if (page == LibraryPage.FAVOURITES && entries.isNotEmpty()) full("hint") {
                                    Row(Modifier.padding(top = 12.dp)) {
                                        Row(Modifier.clip(RoundedCornerShape(14.dp)).background(c.field).padding(start = 14.dp, end = 16.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                            SymIcon(Sym.Star, size = 20.dp, tint = OiAccent.Star)
                                            Text("Star a notebook from its ⋮ menu to keep it here", style = OiType.Body.copy(fontSize = OiType.Count.fontSize * 1.04f), color = c.textMuted)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // A-Z jump strip on All folders sorted by name.
                if (folder == null && page == LibraryPage.FOLDERS && (sort == LibrarySort.NAME_ASC || sort == LibrarySort.NAME_DESC) && entries.size > 12) {
                    val scope = rememberCoroutineScope()
                    fun letterOf(e: Entry) = (e as Entry.FolderEntry).folder.name.firstOrNull()?.uppercaseChar()?.takeIf { ch -> ch.isLetter() } ?: '#'
                    // The grid's items in order: a header per letter, then its folders.
                    val firstIndex = buildMap {
                        var i = 0
                        entries.groupBy(::letterOf).forEach { (l, g) -> put(l, i); i += 1 + g.size }
                    }
                    Column(
                        Modifier.align(Alignment.CenterEnd).padding(end = 6.dp).clip(RoundedCornerShape(12.dp)).background(c.field).padding(vertical = 8.dp, horizontal = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        firstIndex.forEach { (l, index) ->
                            Text(
                                "$l", style = OiType.Caps.copy(letterSpacing = OiType.Meta.letterSpacing), color = c.textMuted,
                                modifier = Modifier.clickable { scope.launch { gridState.animateScrollToItem(index) } }.padding(horizontal = 4.dp, vertical = 2.dp),
                            )
                        }
                    }
                }

                // Select mode's floating bar.
                if (selecting) {
                    SelectionBar(
                        Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp),
                        count = pickedCount,
                        allPicked = shown.isNotEmpty() && shown.all { it.key in picked },
                        canExport = pickedNotebooks.isNotEmpty(),
                        onClose = ::endSelecting,
                        onAll = { val all = shown.isNotEmpty() && shown.all { it.key in picked }; picked = if (all) picked - shown.map { it.key }.toSet() else picked + shown.map { it.key } },
                        onTags = { dialog = DialogState.TagsMany },
                        onMove = { dialog = DialogState.MoveMany },
                        onExport = {
                            val order = shown.filterIsInstance<Entry.NotebookEntry>().map { it.notebook.id }
                            onAction(DialogState.ExportMany(pickedNotebooks.sortedBy { order.indexOf(it.id).let { i -> if (i < 0) Int.MAX_VALUE else i } }))
                        },
                        onDelete = { onAction(DialogState.DeleteMany) },
                    )
                }
            }
        }
    }

    LibraryDialogs(dialog, { dialog = it }, state, library, app, currentId, pickedFolders, pickedNotebooks, pickedCount, ::endSelecting, onOpenNotebook, inFolder = folder != null && q.isEmpty())
}

/** Top bar: title (or a folder's breadcrumb), search, sort, grid/list, Select; on narrow screens a second row. */
@Composable
private fun TopBar(
    wide: Boolean,
    pad: androidx.compose.ui.unit.Dp,
    title: String,
    count: Int?,
    subtitle: String?,
    folder: Folder?,
    folderColor: Color?,
    breadcrumb: List<Pair<String, () -> Unit>>?,
    onBack: () -> Unit,
    folderMenu: @Composable () -> Unit,
    query: String,
    onQuery: (String) -> Unit,
    searchFocus: FocusRequester,
    placeholder: String,
    showSearch: Boolean,
    onCancelSearch: (() -> Unit)?,
    sortMenu: (@Composable (Boolean, () -> Unit) -> Unit)?,
    sortLabel: Pair<String, String>,
    showViewToggle: Boolean,
    list: Boolean,
    onList: (Boolean) -> Unit,
    selecting: Boolean,
    canSelect: Boolean,
    onSelect: () -> Unit,
    tags: List<io.github.parthkinkar.openink.model.Tag>,
    selectedTags: Set<String>,
    onTag: (String) -> Unit,
    onAllTags: () -> Unit,
    onEditTags: () -> Unit,
    /** Wide screens on the Tagged page: the picked tags as chips under the title (tap = remove) + Clear. */
    pickedTags: List<io.github.parthkinkar.openink.model.Tag> = emptyList(),
    focusAction: (@Composable () -> Unit)? = null,
) {
    val c = Oi.colors
    @Composable
    fun Search(modifier: Modifier) = OiSearchField(query, onQuery, placeholder, modifier, height = if (wide) 46.dp else 48.dp, focusRequester = searchFocus)

    @Composable
    fun Sort() {
        if (sortMenu == null) return
        var open by remember { mutableStateOf(false) }
        Box {
            OiPill({ open = true }, height = if (wide) 46.dp else 48.dp, padding = PaddingValues(start = 14.dp, end = 12.dp)) {
                SymIcon(sortLabel.first, size = 20.dp)
                Text(sortLabel.second, style = OiType.Label.copy(fontSize = OiType.Count.fontSize * 1.08f), color = c.text)
                SymIcon(Sym.ExpandMore, size = 18.dp)
            }
            OiMenu(open, { open = false }, width = 240.dp) { sortMenu(open) { open = false } }
        }
    }

    @Composable
    fun Controls() {
        if (showViewToggle) OiSegmented(listOf(Sym.GridView to "Grid view", Sym.ViewAgenda to "List view"), if (list) 1 else 0, { onList(it == 1) })
        if (canSelect) {
            if (selecting) OiButton("Done", onSelect, sym = Sym.Check)
            else OiIconButton(Sym.Checklist, "Select", onSelect)
        }
    }

    Column(Modifier.fillMaxWidth().statusBarsPadding().padding(start = pad, end = pad, top = 26.dp, bottom = 18.dp), verticalArrangement = Arrangement.spacedBy(if (wide) 0.dp else 20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (folder != null) {
                OiIconButton(Sym.ArrowBack, "Back", onBack, tint = c.text)
                Spacer(Modifier.width(4.dp))
            }
            Column(Modifier.weight(1f)) {
                if (breadcrumb != null) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                        breadcrumb.forEach { (name, go) ->
                            Text(name, style = OiType.Label.copy(fontSize = OiType.Count.fontSize), color = c.primary, modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = go).padding(horizontal = 2.dp))
                            SymIcon(Sym.ChevronRight, size = 16.dp, tint = c.textFaint)
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (folderColor != null) SymIcon(Sym.Folder, size = 28.dp, tint = folderIconColor(folderColor), filled = true)
                    Text(title, style = if (folder != null) OiType.ScreenTitle.copy(fontSize = OiType.ScreenTitle.fontSize * 0.94f) else OiType.ScreenTitle, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (count != null) Text("$count", style = OiType.Section.copy(fontSize = OiType.Section.fontSize * 1.1f), color = c.textFaint)
                    if (folder != null) folderMenu()
                }
                if (subtitle != null) Text(subtitle, style = OiType.Body.copy(fontSize = OiType.Count.fontSize * 1.04f), color = c.textMuted)
                if (pickedTags.isNotEmpty()) {
                    Row(Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        pickedTags.forEach { t -> OiChip(t.name, true, { onTag(t.id) }, dot = t.colorArgb?.let { Color(it) } ?: c.textFaint, closable = true) }
                        Text("Clear", style = OiType.Button.copy(fontSize = OiType.Count.fontSize * 1.04f), color = c.primary,
                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onAllTags).padding(horizontal = 8.dp, vertical = 6.dp))
                    }
                }
            }
            if (wide) {
                focusAction?.invoke()
                if (showSearch) Search(Modifier.width(if (onCancelSearch != null) 420.dp else 320.dp))
                if (onCancelSearch != null) OiButton("Cancel", onCancelSearch, kind = OiButtonKind.Text)
                else { Sort(); Controls() }
            } else if (onCancelSearch == null) {
                focusAction?.invoke()
                Controls()
            }
        }
        if (!wide && showSearch) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Search(Modifier.weight(1f))
                if (onCancelSearch != null) OiButton("Cancel", onCancelSearch, kind = OiButtonKind.Text) else Sort()
            }
        }
        if (tags.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OiChip("All", selectedTags.isEmpty(), onAllTags)
                tags.forEach { t -> OiChip(t.name, t.id in selectedTags, { onTag(t.id) }, dot = t.colorArgb?.let { Color(it) } ?: c.textFaint, closable = true) }
                Row(Modifier.clip(RoundedCornerShape(17.dp)).clickable(onClick = onEditTags).padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    SymIcon(Sym.Edit, size = 16.dp, tint = c.primary)
                    Text("Edit tags", style = OiType.Button.copy(fontSize = OiType.Count.fontSize * 1.04f), color = c.primary)
                }
            }
        }
    }
}

/** The sort menu. [byFolder] is non-null on All notebooks (the "By folder" grouping is offered there). */
@Composable
private fun SortMenuContent(sort: LibrarySort, byFolder: Boolean?, onSort: (LibrarySort) -> Unit, onByFolder: () -> Unit) {
    OiMenuLabel("Sort")
    LibrarySort.entries.forEach { s ->
        val (sym, label) = SortLabels.getValue(s)
        OiMenuItem(label, sym, { onSort(s) }, selected = byFolder != true && s == sort)
    }
    if (byFolder != null) {
        OiMenuDivider()
        OiMenuItem("By folder", Sym.FolderOpen, onByFolder, selected = byFolder, description = if (byFolder) "Each folder in the order above" else null)
    }
}

/** Select mode's bar: ✕, "N selected", All, Tags, Move, Export, Delete. */
@Composable
private fun SelectionBar(
    modifier: Modifier,
    count: Int,
    allPicked: Boolean,
    canExport: Boolean,
    onClose: () -> Unit,
    onAll: () -> Unit,
    onTags: () -> Unit,
    onMove: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
) {
    val c = Oi.colors
    Row(
        modifier.height(60.dp).shadow(28.dp, RoundedCornerShape(30.dp)).clip(RoundedCornerShape(30.dp)).background(c.card).border(1.dp, c.outline, RoundedCornerShape(30.dp)).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        OiIconButton(Sym.Close, "Stop selecting", onClose, size = 44.dp, background = Color.Transparent)
        Text(if (count == 0) "Tap to select" else "$count selected", style = OiType.LabelStrong, color = c.text, modifier = Modifier.padding(end = 14.dp))
        @Composable
        fun Btn(sym: String, label: String, enabled: Boolean, danger: Boolean = false, on: Boolean = false, onClick: () -> Unit) {
            OiPill(onClick, height = 44.dp, background = if (on) c.field else Color.Transparent, padding = PaddingValues(start = 12.dp, end = 14.dp), enabled = enabled) {
                val tint = when { !enabled -> c.textFaint; danger -> c.danger; else -> c.text }
                SymIcon(sym, size = 20.dp, tint = tint)
                Text(label, style = OiType.Label.copy(fontSize = OiType.Count.fontSize * 1.08f), color = tint)
            }
        }
        Btn(Sym.SelectAll, if (allPicked) "None" else "All", true, on = allPicked, onClick = onAll)
        Btn(Sym.Sell, "Tags", count > 0, onClick = onTags)
        Btn(Sym.DriveFileMove, "Move", count > 0, onClick = onMove)
        Btn(Sym.IosShare, "Export", canExport, onClick = onExport)
        Btn(Sym.Delete, "Delete", count > 0, danger = true, onClick = onDelete)
    }
}

@Composable
private fun NoResults(q: String, recognitionOff: Boolean) {
    val c = Oi.colors
    Box(Modifier.fillMaxWidth().padding(top = 24.dp), contentAlignment = Alignment.Center) {
        EmptyBlock(Sym.SearchOff, c.field, c.textMuted, "Nothing matches “$q”", "Titles, folder names, typed text and PDF text were searched.") {
            if (recognitionOff) {
                Row(Modifier.clip(RoundedCornerShape(14.dp)).background(c.primarySoft).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SymIcon(Sym.Draw, size = 18.dp, tint = c.onPrimarySoft)
                    Text("Turn on handwriting search in Settings to find written words", style = OiType.Label.copy(fontSize = OiType.Count.fontSize * 1.04f), color = c.onPrimarySoft)
                }
            }
        }
    }
}

@Composable
private fun WelcomeEmpty(modifier: Modifier, onNotebook: () -> Unit, onPdf: () -> Unit, onFolder: () -> Unit, notesFolder: @Composable () -> Unit) {
    val c = Oi.colors
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Column(Modifier.padding(bottom = 60.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            WelcomeArt()
            Text("Welcome to Openink", style = OiType.DialogTitle.copy(fontSize = OiType.DialogTitle.fontSize * 1.1f), color = c.text)
            Text("Start a notebook to write by hand, or bring in a PDF to write on.", style = OiType.Body.copy(fontSize = OiType.Label.fontSize), color = c.textMuted)
            Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OiButton("New notebook", onNotebook, sym = Sym.NoteAdd)
                OiButton("Import PDF", onPdf, kind = OiButtonKind.Secondary, sym = Sym.PictureAsPdf)
                OiButton("New folder", onFolder, kind = OiButtonKind.Text, sym = Sym.CreateNewFolder)
            }
            notesFolder()
            Text("Tip: share a PDF from any app to Openink to import it", style = OiType.Meta.copy(fontSize = OiType.Count.fontSize), color = c.textFaint)
        }
    }
}

/** Every dialog the library opens. */
@Composable
private fun LibraryDialogs(
    dialog: DialogState?,
    setDialog: (DialogState?) -> Unit,
    state: LibraryRepository.State,
    library: LibraryRepository,
    app: OpeninkApp,
    currentId: String?,
    pickedFolders: List<Folder>,
    pickedNotebooks: List<NotebookMeta>,
    pickedCount: Int,
    endSelecting: () -> Unit,
    onOpenNotebook: (String) -> Unit,
    inFolder: Boolean,
) {
    val context = LocalContext.current
    var customColour by remember { mutableStateOf<((Int?) -> Unit)?>(null) }
    val close = { setDialog(null) }
    fun items(n: Int) = if (n == 1) "1 item" else "$n items"
    when (val d = dialog) {
        null -> Unit
        is DialogState.NewFolder -> NewFolderDialog2(
            state, d.parentId,
            onCreate = { name, colour, parent ->
                val f = library.createFolder(name, parent)
                if (colour != null) library.setFolderColor(f.id, colour)
                close()
            },
            onPickCustomColour = { customColour = it },
            onDismiss = close,
        )
        is DialogState.NewNotebook -> NewNotebookDialog2(
            state, d.folderId, d.kind, app.settings::newNotebookStyle,
            onCreate = { title, style, kind, fid ->
                app.settings.saveNewNotebookStyle(kind, style)
                app.settings.noteLookUsed(style)
                val nb = library.createNotebook(title, fid, style, kind)
                close()
                onOpenNotebook(nb.id)
            },
            onDismiss = close,
        )
        is DialogState.Rename -> RenameDialog2(
            if (d.target is Target.FolderItem) "Rename folder" else "Rename notebook", d.target.name,
            onRename = { name ->
                when (val t = d.target) {
                    is Target.FolderItem -> library.renameFolder(t.id, name)
                    is Target.NotebookItem -> library.renameNotebook(t.id, name)
                }
                close()
            },
            onDismiss = close,
        )
        is DialogState.Move -> {
            val from = when (val t = d.target) { is Target.FolderItem -> t.folder.parentId; is Target.NotebookItem -> t.notebook.folderId }
            MoveDialog2(
                "Move “${d.target.name}”", state, library, from,
                excluded = (d.target as? Target.FolderItem)?.let { state.subtreeIds(it.id) }.orEmpty(),
                topLevelEnabled = from != null,
                onMove = { dest ->
                    when (val t = d.target) {
                        is Target.FolderItem -> library.moveFolder(t.id, dest)
                        is Target.NotebookItem -> library.moveNotebook(t.id, dest)
                    }
                    close()
                },
                onDismiss = close,
            )
        }
        is DialogState.Lock -> LockDialog(d.notebook, onLock = { library.setLocked(d.notebook.id, true); close() }, onDismiss = close)
        is DialogState.RemoveLock -> Unit // done after the screen lock, without a dialog
        is DialogState.Export -> ExportDialog(notebookId = d.notebook.id, title = d.notebook.title, kind = d.notebook.kind, onDismiss = close)
        is DialogState.FolderColor -> ColorPickerDialog(
            initial = state.folderColor(d.folder), title = "Folder colour",
            onPick = { library.setFolderColor(d.folder.id, it.toArgb()) },
            onDismiss = close,
        )
        is DialogState.Delete -> {
            val t = d.target
            val message = when (t) {
                is Target.FolderItem -> {
                    val inside = state.subtreeIds(t.id)
                    val nb = state.notebooks.count { it.folderId in inside }
                    val sub = inside.size - 1
                    "Its ${if (sub == 1) "1 subfolder" else "$sub subfolders"} and ${if (nb == 1) "1 notebook" else "$nb notebooks"} are removed from this tablet. With Google Drive sync or a notes folder on, a copy stays there for 30 days."
                }
                is Target.NotebookItem -> "All its pages are removed from this tablet. With Google Drive sync or a notes folder on, a copy stays there for 30 days."
            }
            DeleteDialog2("Delete “${t.name}”?", message, onDelete = {
                when (t) {
                    is Target.FolderItem -> library.deleteFolder(t.id)
                    is Target.NotebookItem -> library.deleteNotebook(t.id)
                }
                close()
            }, onDismiss = close)
        }
        DialogState.MoveMany -> {
          // Where the picked items are now: one place, or several (then nothing is "Here now").
          val from = (pickedFolders.map { it.parentId } + pickedNotebooks.map { it.folderId }).distinct()
          val oneHome = from.size == 1
          MoveDialog2(
            "Move ${items(pickedCount)}", state, library,
            currentFolderId = if (oneHome) from[0] else null,
            excluded = pickedFolders.flatMap { state.subtreeIds(it.id) }.toSet(),
            topLevelEnabled = !(oneHome && from[0] == null),
            knownHere = oneHome,
            onMove = { dest ->
                library.moveItems(pickedFolders.map { it.id }, pickedNotebooks.map { it.id }, dest)
                Toast.makeText(context, "Moved to ${state.folder(dest)?.name ?: "Library"}", Toast.LENGTH_SHORT).show()
                close(); endSelecting()
            },
            onDismiss = close,
        )
        }
        DialogState.DeleteMany -> {
            val inside = pickedFolders.flatMap { state.subtreeIds(it.id) }.toSet()
            val nbTotal = state.notebooks.count { it.folderId in inside || it in pickedNotebooks }
            DeleteDialog2(
                "Delete ${items(pickedCount)}?",
                buildString {
                    append("This removes ")
                    if (inside.isNotEmpty()) append(if (inside.size == 1) "1 folder and " else "${inside.size} folders and ")
                    append(if (nbTotal == 1) "1 notebook" else "$nbTotal notebooks")
                    append(" from this tablet. With Google Drive sync or a notes folder on, a copy stays there for 30 days.")
                },
                onDelete = { library.deleteItems(pickedFolders.map { it.id }, pickedNotebooks.map { it.id }); close(); endSelecting() },
                onDismiss = close,
            )
        }
        is DialogState.ExportMany -> ExportManyDialog(notebooks = d.notebooks, onDismiss = close)
        DialogState.ManageTags -> TagsManagerDialog(state, library, onDismiss = close)
        is DialogState.Tags -> {
            val t = d.target
            val current = when (t) { is Target.FolderItem -> state.folder(t.id)?.tags; is Target.NotebookItem -> state.notebook(t.id)?.tags }.orEmpty()
            TagPickerDialog(
                title = "Tags", subtitle = t.name, state = state, library = library, itemTags = listOf(current),
                onApplyOne = { ids -> library.setTags((t as? Target.FolderItem)?.id, (t as? Target.NotebookItem)?.id, ids); close() },
                onApplyMany = { _, _ -> },
                onDismiss = close,
            )
        }
        DialogState.TagsMany -> TagPickerDialog(
            title = "Tags", subtitle = items(pickedCount), state = state, library = library,
            itemTags = pickedFolders.map { it.tags } + pickedNotebooks.map { it.tags },
            onApplyOne = { ids -> library.setTags(pickedFolders.firstOrNull()?.id, pickedNotebooks.firstOrNull()?.id, ids); close() },
            onApplyMany = { add, remove -> library.changeTags(pickedFolders.map { it.id }, pickedNotebooks.map { it.id }, add, remove); close() },
            onDismiss = close,
        )
    }
    customColour?.let { done ->
        ColorPickerDialog(initial = FolderColors[0], title = "Folder colour", onPick = { done(it.toArgb()); customColour = null }, onDismiss = { customColour = null })
    }
}
