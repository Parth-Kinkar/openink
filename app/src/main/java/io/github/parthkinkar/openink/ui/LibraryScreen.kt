package io.github.parthkinkar.openink.ui

import android.graphics.BitmapFactory
import android.net.Uri
import kotlinx.coroutines.delay
import io.github.parthkinkar.openink.ai.SearchHit
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.AllInclusive
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.NoteAdd
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.model.Folder
import io.github.parthkinkar.openink.model.NotebookKind
import io.github.parthkinkar.openink.model.NotebookMeta
import io.github.parthkinkar.openink.settings.LibrarySort
import io.github.parthkinkar.openink.settings.LibraryView
import io.github.parthkinkar.openink.storage.DiskDispatcher
import io.github.parthkinkar.openink.storage.LibraryRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

/** The six quick folder colours (⋯ menu); the first is the default. "Custom colour…" picks any other. */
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

/** Text and icons drawn on a folder of colour [c]. */
private fun onFolderColor(c: Color) = if (c.luminance() > 0.5f) Color(0xFF1B1B1F) else Color.White

/** What a menu or dialog is acting on. */
private sealed interface Target {
    val id: String
    val name: String
    data class FolderItem(val folder: Folder) : Target {
        override val id get() = folder.id
        override val name get() = folder.name
    }
    data class NotebookItem(val notebook: NotebookMeta) : Target {
        override val id get() = notebook.id
        override val name get() = notebook.title
    }
}

/** One card in the library grid or list. [key] is also its key in the lazy grid. */
private sealed interface Entry {
    val key: String
    data class FolderEntry(val folder: Folder) : Entry {
        override val key get() = "f:" + folder.id
    }
    data class NotebookEntry(val notebook: NotebookMeta) : Entry {
        override val key get() = "n:" + notebook.id
    }
}

private sealed interface DialogState {
    data object NewFolder : DialogState
    data object NewNotebook : DialogState
    data class Rename(val target: Target) : DialogState
    data class Move(val target: Target) : DialogState
    data class Delete(val target: Target) : DialogState
    data class Export(val notebook: NotebookMeta) : DialogState
    data class FolderColor(val folder: Folder) : DialogState
    data object MoveMany : DialogState
    data object DeleteMany : DialogState
    data class ExportMany(val notebooks: List<NotebookMeta>) : DialogState
    data class Tags(val target: Target) : DialogState
    data object TagsMany : DialogState
    data object ManageTags : DialogState
}

private fun sortFolders(list: List<Folder>, sort: LibrarySort, state: LibraryRepository.State): List<Folder> = when (sort) {
    LibrarySort.MODIFIED -> list.sortedByDescending { state.folderModifiedAt(it.id) }
    LibrarySort.CREATED -> list.sortedByDescending { it.createdAt }
    LibrarySort.NAME_ASC -> list.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    LibrarySort.NAME_DESC -> list.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }).reversed()
    LibrarySort.CUSTOM -> list.sortedWith(compareBy({ it.position }, { it.createdAt }))
}

private fun sortNotebooks(list: List<NotebookMeta>, sort: LibrarySort): List<NotebookMeta> = when (sort) {
    LibrarySort.MODIFIED -> list.sortedByDescending { it.modifiedAt }
    LibrarySort.CREATED -> list.sortedByDescending { it.createdAt }
    LibrarySort.NAME_ASC -> list.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title })
    LibrarySort.NAME_DESC -> list.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title }).reversed()
    LibrarySort.CUSTOM -> list.sortedWith(compareBy({ it.position }, { it.createdAt }))
}

@Composable
fun LibraryScreen(
    folderId: String?,
    onOpenFolder: (String?) -> Unit,
    onOpenNotebook: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onImportPdfs: (List<Uri>, folderId: String?) -> Unit,
) {
    val context = LocalContext.current
    val app = context.applicationContext as OpeninkApp
    val library = app.library
    val state by library.state.collectAsState()
    val settings by app.settings.state.collectAsState()
    var dialog by remember { mutableStateOf<DialogState?>(null) }

    // A folder deleted elsewhere (or a bad id) falls back to the top level.
    val folder = state.folder(folderId)
    val currentId = folder?.id

    // Search and the Favourites filter look through the whole library (a flat list of results).
    var query by rememberSaveable { mutableStateOf("") }
    var favoritesOnly by rememberSaveable { mutableStateOf(false) }
    // Tag filter: items with any of these tags (tags deleted meanwhile drop out).
    var tagFilter by rememberSaveable { mutableStateOf(listOf<String>()) }
    val selectedTags = tagFilter.filter { state.tag(it) != null }.toSet()
    val results = query.isNotBlank() || favoritesOnly || selectedTags.isNotEmpty()

    // The sort just picked (or switched to Custom by a drag) applies at once; settings save in the background.
    var pickedSort by remember { mutableStateOf<LibrarySort?>(null) }
    val sort = pickedSort ?: settings.librarySort
    fun chooseSort(s: LibrarySort) {
        pickedSort = s
        app.settings.setLibrarySort(s)
    }
    val view = settings.libraryView

    // Select mode: picked cards by entry key.
    var selecting by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf(emptySet<String>()) }
    fun endSelecting() {
        selecting = false
        picked = emptySet()
    }
    LaunchedEffect(currentId) { endSelecting() }

    // Matches inside notebooks (handwriting, text boxes, PDF text), from the search index.
    val ai by app.ai.state.collectAsState()
    LaunchedEffect(Unit) { app.ai.requestIndex() }
    val contentHits by produceState(emptyMap<String, List<SearchHit>>(), query, state.notebooks, ai.indexVersion) {
        if (query.isBlank()) value = emptyMap() else {
            delay(200) // not on every keystroke
            value = app.ai.search(query, state.notebooks.map { it.id })
        }
    }

    val entries: List<Entry> = remember(state, currentId, query, favoritesOnly, selectedTags, sort, contentHits) {
        if (results) {
            val q = query.trim()
            // There's no hand-made order across folders: results in Custom mode are newest first.
            val s = if (sort == LibrarySort.CUSTOM) LibrarySort.MODIFIED else sort
            fun tagged(tags: List<String>) = selectedTags.isEmpty() || tags.any { it in selectedTags }
            val folders = if (favoritesOnly) emptyList() else state.folders.filter { it.name.contains(q, ignoreCase = true) && tagged(it.tags) }
            val notebooks = state.notebooks.filter {
                (!favoritesOnly || it.favorite) && (it.title.contains(q, ignoreCase = true) || it.id in contentHits) && tagged(it.tags)
            }
            sortFolders(folders, s, state).map { Entry.FolderEntry(it) } + sortNotebooks(notebooks, s).map { Entry.NotebookEntry(it) }
        } else {
            sortFolders(state.foldersIn(currentId), sort, state).map { Entry.FolderEntry(it) } +
                sortNotebooks(state.notebooksIn(currentId), sort).map { Entry.NotebookEntry(it) }
        }
    }
    // Picks of items that were deleted (here or by sync) drop out.
    val pickedFolders = state.folders.filter { "f:" + it.id in picked }
    val pickedNotebooks = state.notebooks.filter { "n:" + it.id in picked }
    val pickedCount = pickedFolders.size + pickedNotebooks.size

    // Back: leave select mode, then clear search/favourites, then go up one folder.
    BackHandler(enabled = currentId != null) { onOpenFolder(folder?.parentId) }
    BackHandler(enabled = results && !selecting) { query = ""; favoritesOnly = false; tagFilter = emptyList() }
    BackHandler(enabled = selecting) { endSelecting() }

    fun openFolder(id: String?) {
        query = ""
        favoritesOnly = false
        tagFilter = emptyList()
        onOpenFolder(id)
    }

    // Android's file picker, PDFs only, one or several (long-press to pick more); they become new
    // notebooks in this folder (with several, the import asks: one each, or merged into one).
    val pickPdfs = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) onImportPdfs(uris.distinct(), currentId)
    }

    // ---- Dragging (press and hold a card): reorder, or drop onto a folder to move into it ----------
    val gridState = remember(currentId, results, view) { LazyGridState() }
    var dragKey by remember { mutableStateOf<String?>(null) }
    var dragOrder by remember { mutableStateOf<List<Entry>?>(null) }
    var dropFolderId by remember { mutableStateOf<String?>(null) }
    var pointer by remember { mutableStateOf(Offset.Zero) }
    var grab by remember { mutableStateOf(Offset.Zero) }
    val canDrag = !results && !selecting
    val shown = dragOrder ?: entries
    val haptics = LocalHapticFeedback.current

    /** While dragging: follows the finger, reordering the cards or picking a folder to drop into. */
    fun followPointer() {
        val order = dragOrder ?: return
        val dragged = order.firstOrNull { it.key == dragKey } ?: return
        val visible = gridState.layoutInfo.visibleItemsInfo
        val target = visible.firstOrNull { info ->
            info.key != dragKey &&
                pointer.x >= info.offset.x && pointer.x < info.offset.x + info.size.width &&
                pointer.y >= info.offset.y && pointer.y < info.offset.y + info.size.height
        }
        val targetEntry = target?.let { t -> order.firstOrNull { it.key == t.key } }
        dropFolderId = null
        val newOrder: List<Entry> = when {
            target == null || targetEntry == null -> {
                // Past the last card: a notebook goes to the end.
                if (dragged !is Entry.NotebookEntry) return
                val last = visible.lastOrNull()?.takeIf { it.index == order.lastIndex } ?: return
                val pastLast = pointer.y >= last.offset.y + last.size.height ||
                    (pointer.y >= last.offset.y && pointer.x >= last.offset.x + last.size.width)
                if (!pastLast) return
                order.filter { it.key != dragged.key } + dragged
            }
            // A notebook over a folder: drop it in.
            dragged is Entry.NotebookEntry && targetEntry is Entry.FolderEntry -> {
                dropFolderId = targetEntry.folder.id
                return
            }
            // Folders and notebooks keep their own sections.
            dragged is Entry.FolderEntry && targetEntry is Entry.NotebookEntry -> return
            dragged is Entry.FolderEntry -> {
                // A folder over a folder: the middle of the card = drop into it, its edges = place before/after.
                val frac = if (view == LibraryView.LIST) (pointer.y - target.offset.y) / target.size.height
                else (pointer.x - target.offset.x) / target.size.width
                if (frac in 0.25f..0.75f) {
                    dropFolderId = (targetEntry as Entry.FolderEntry).folder.id
                    return
                }
                val without = order.filter { it.key != dragged.key }
                val at = without.indexOf(targetEntry) + if (frac > 0.5f) 1 else 0
                without.toMutableList().apply { add(at, dragged) }
            }
            else -> {
                // A notebook over a notebook: it takes that notebook's place.
                val from = order.indexOf(dragged)
                val to = order.indexOf(targetEntry)
                order.toMutableList().apply { add(to, removeAt(from)) }
            }
        }
        if (newOrder == order) return
        // The grid keeps its first visible item in place; when that item moves, hold the scroll still.
        val first = gridState.firstVisibleItemIndex
        val firstOffset = gridState.firstVisibleItemScrollOffset
        val from = order.indexOf(dragged)
        val to = newOrder.indexOf(dragged)
        dragOrder = newOrder
        if (from == first || to == first) gridState.requestScrollToItem(first, firstOffset)
    }

    fun endDrag(commit: Boolean) {
        val order = dragOrder
        val key = dragKey
        val drop = dropFolderId
        val dragged = order?.firstOrNull { it.key == key }
        if (commit && order != null && dragged != null) {
            if (drop != null) {
                when (dragged) {
                    is Entry.FolderEntry -> library.moveFolder(dragged.folder.id, drop)
                    is Entry.NotebookEntry -> library.moveNotebook(dragged.notebook.id, drop)
                }
                Toast.makeText(context, "Moved to ${state.folder(drop)?.name ?: "folder"}", Toast.LENGTH_SHORT).show()
            } else if (order.map { it.key } != entries.map { it.key }) {
                // The order as shown becomes the hand-made order, and the sort switches to Custom.
                library.setOrder(
                    order.filterIsInstance<Entry.FolderEntry>().map { it.folder.id },
                    order.filterIsInstance<Entry.NotebookEntry>().map { it.notebook.id },
                )
                chooseSort(LibrarySort.CUSTOM)
            }
        }
        dragOrder = null
        dragKey = null
        dropFolderId = null
    }

    // Scrolls the grid while a dragged card is held near its top or bottom edge.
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
                try {
                    gridState.scrollBy(speed)
                } catch (e: CancellationException) {
                    if (!isActive) throw e // only interrupted by another scroll: keep going
                }
                followPointer()
            }
        }
    }

    fun onTap(entry: Entry) {
        if (selecting) {
            picked = if (entry.key in picked) picked - entry.key else picked + entry.key
            return
        }
        when (entry) {
            is Entry.FolderEntry -> openFolder(entry.folder.id)
            is Entry.NotebookEntry -> {
                // A match inside the notebook opens it at that spot, with the search carried along.
                contentHits[entry.notebook.id]?.firstOrNull()?.takeIf { query.isNotBlank() }?.let { SearchJump.pending = SearchJump.Target(query.trim(), it) }
                onOpenNotebook(entry.notebook.id)
            }
        }
    }

    /** "in ML › Week 3" for search and favourites results. */
    fun pathLabel(parentId: String?): String =
        state.pathTo(parentId).joinToString(" › ") { it.name }.ifEmpty { "Library" }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerLow)) {
        Header(
            path = state.pathTo(currentId),
            onOpenFolder = ::openFolder,
            onNewFolder = { dialog = DialogState.NewFolder },
            onNewNotebook = { dialog = DialogState.NewNotebook },
            onImportPdf = { pickPdfs.launch(arrayOf("application/pdf")) },
            onOpenSettings = onOpenSettings,
        )

        if (selecting) {
            val allPicked = shown.isNotEmpty() && shown.all { it.key in picked }
            SelectionBar(
                count = pickedCount,
                allPicked = allPicked,
                canExport = pickedNotebooks.isNotEmpty(),
                onSelectAll = { picked = if (allPicked) picked - shown.map { it.key }.toSet() else picked + shown.map { it.key } },
                onMove = { dialog = DialogState.MoveMany },
                onExport = {
                    val order = shown.filterIsInstance<Entry.NotebookEntry>().map { it.notebook.id }
                    dialog = DialogState.ExportMany(pickedNotebooks.sortedBy { order.indexOf(it.id).let { i -> if (i < 0) Int.MAX_VALUE else i } })
                },
                onDelete = { dialog = DialogState.DeleteMany },
                onTags = { dialog = DialogState.TagsMany },
                onClose = ::endSelecting,
            )
        } else {
            ToolsRow(
                query = query,
                onQuery = { query = it },
                favoritesOnly = favoritesOnly,
                onFavoritesOnly = { favoritesOnly = it },
                sort = sort,
                onSort = ::chooseSort,
                view = view,
                onView = app.settings::setLibraryView,
                onSelect = { selecting = true },
            )
        }
        TagFilterRow(
            tags = state.sortedTags,
            selected = selectedTags,
            onToggle = { id -> tagFilter = if (id in selectedTags) selectedTags.toList() - id else selectedTags.toList() + id },
            onManage = { dialog = DialogState.ManageTags },
        )

        if (results) {
            val count = shown.size
            val what = when {
                selectedTags.isNotEmpty() -> "Tagged " + state.sortedTags.filter { it.id in selectedTags }.joinToString(" or ") { it.name } +
                    (if (favoritesOnly) ", favourites" else "") + (if (query.isNotBlank()) ", matching \"${query.trim()}\"" else "")
                favoritesOnly -> "Favourites"
                else -> "Results"
            }
            Text(
                "$what in all folders: " + if (count == 1) "1 item" else "$count items",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 24.dp, top = 12.dp),
            )
        } else if (canDrag && shown.size > 1) {
            Text(
                "Press and hold a card, then drag to move it (drop it on a folder to put it inside)",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 24.dp, top = 8.dp),
            )
        }

        if (shown.isEmpty()) {
            EmptyState(
                title = when {
                    selectedTags.isNotEmpty() -> "Nothing with these tags here"
                    favoritesOnly && query.isBlank() -> "No favourites yet"
                    results -> "Nothing matches \"${query.trim()}\""
                    currentId == null -> "No notebooks yet"
                    else -> "This folder is empty"
                },
                hint = when {
                    selectedTags.isNotEmpty() -> "Add tags with ⋯ → Tags… on a folder or notebook."
                    favoritesOnly && query.isBlank() -> "Use ⋯ → Add to favourites on a notebook."
                    results -> "Try another word, or clear the search."
                    else -> "Create a notebook or a folder with the buttons at the top."
                },
                modifier = Modifier.weight(1f),
            )
        } else {
            val list = view == LibraryView.LIST
            LazyVerticalGrid(
                columns = if (list) GridCells.Fixed(1) else GridCells.Adaptive(minSize = 240.dp),
                state = gridState,
                contentPadding = PaddingValues(24.dp),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
                verticalArrangement = Arrangement.spacedBy(if (list) 8.dp else 20.dp),
                modifier = Modifier.weight(1f),
            ) {
                items(shown, key = { it.key }) { entry ->
                    val dragging = entry.key == dragKey
                    val dropHover = entry is Entry.FolderEntry && entry.folder.id == dropFolderId
                    val selection = if (selecting) entry.key in picked else null
                    val shape = RoundedCornerShape(if (list) 14.dp else 20.dp)
                    Box(
                        Modifier
                            .then(if (dragging) Modifier else Modifier.animateItem())
                            .zIndex(if (dragging) 1f else 0f)
                            .graphicsLayer {
                                if (dropHover) {
                                    scaleX = 1.05f
                                    scaleY = 1.05f
                                }
                                if (!dragging) return@graphicsLayer
                                val info = gridState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == entry.key } ?: return@graphicsLayer
                                translationX = pointer.x - grab.x - info.offset.x
                                translationY = pointer.y - grab.y - info.offset.y
                                // Over a folder it shrinks a little: "goes into" the folder.
                                val s = if (dropFolderId != null) 0.85f else 1.06f
                                scaleX = s
                                scaleY = s
                                alpha = if (dropFolderId != null) 0.85f else 1f
                                shadowElevation = 16f
                            }
                            .pointerInput(entry.key, canDrag) {
                                if (!canDrag) return@pointerInput
                                val gesture = currentCoroutineContext()[Job]
                                detectDragGesturesAfterLongPress(
                                    onDragStart = { offset ->
                                        val info = gridState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == entry.key }
                                        if (info != null) {
                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                            grab = offset
                                            pointer = Offset(info.offset.x + offset.x, info.offset.y + offset.y)
                                            dragOrder = entries
                                            dragKey = entry.key
                                        }
                                    },
                                    onDrag = { change, amount ->
                                        if (dragKey == entry.key) {
                                            change.consume()
                                            pointer += amount
                                            followPointer()
                                        }
                                    },
                                    onDragEnd = { if (dragKey == entry.key) endDrag(commit = true) },
                                    // Compose also calls this when a card is disposed (scrolled out of view),
                                    // even one that isn't being dragged. Only the dragged card ends the drag.
                                    onDragCancel = { if (dragKey == entry.key) endDrag(commit = gesture?.isActive == false) },
                                )
                            }
                            .clip(shape)
                            .then(
                                when {
                                    selection == true -> Modifier.border(3.dp, MaterialTheme.colorScheme.primary, shape)
                                    dropHover -> Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, shape)
                                    else -> Modifier
                                },
                            )
                            .clickable(enabled = dragKey == null) { onTap(entry) },
                    ) {
                        val onAction: (DialogState) -> Unit = { dialog = it }
                        when (entry) {
                            is Entry.FolderEntry -> {
                                val f = entry.folder
                                val count = state.itemCount(f.id)
                                val path = if (results) pathLabel(f.parentId) else null
                                if (list) FolderRow(state, f, count, path, selection, onAction)
                                else FolderTile(state, f, count, path, selection, onAction)
                            }
                            is Entry.NotebookEntry -> {
                                val n = entry.notebook
                                val path = if (results) pathLabel(n.folderId) else null
                                val match = if (query.isBlank()) null else contentHits[n.id]?.let { matchSummary(it, query) }
                                if (list) NotebookRow(state, n, path, match, selection, onAction)
                                else NotebookTile(state, n, path, match, selection, onAction)
                            }
                        }
                    }
                }
            }
        }
    }

    when (val d = dialog) {
        null -> Unit
        DialogState.NewFolder -> NameDialog(
            title = "New folder",
            initial = "New folder",
            confirmLabel = "Create",
            onConfirm = { library.createFolder(it, currentId); dialog = null },
            onDismiss = { dialog = null },
        )
        DialogState.NewNotebook -> NewNotebookDialog(
            initialStyle = app.settings::newNotebookStyle,
            onCreate = { title, style, kind ->
                // The next new notebook of this kind starts with the same layout.
                app.settings.saveNewNotebookStyle(kind, style)
                val nb = library.createNotebook(title, currentId, style, kind)
                dialog = null
                onOpenNotebook(nb.id)
            },
            onDismiss = { dialog = null },
        )
        is DialogState.Rename -> NameDialog(
            title = "Rename",
            initial = d.target.name,
            confirmLabel = "Rename",
            onConfirm = { name ->
                when (val t = d.target) {
                    is Target.FolderItem -> library.renameFolder(t.id, name)
                    is Target.NotebookItem -> library.renameNotebook(t.id, name)
                }
                dialog = null
            },
            onDismiss = { dialog = null },
        )
        is DialogState.Move -> {
            val from = when (val t = d.target) {
                is Target.FolderItem -> t.folder.parentId
                is Target.NotebookItem -> t.notebook.folderId
            }
            MoveDialog(
                itemName = d.target.name,
                library = state,
                currentFolderId = from,
                excluded = (d.target as? Target.FolderItem)?.let { state.subtreeIds(it.id) }.orEmpty(),
                onMove = { dest ->
                    when (val t = d.target) {
                        is Target.FolderItem -> library.moveFolder(t.id, dest)
                        is Target.NotebookItem -> library.moveNotebook(t.id, dest)
                    }
                    dialog = null
                },
                onDismiss = { dialog = null },
            )
        }
        is DialogState.Export -> ExportDialog(
            notebookId = d.notebook.id,
            title = d.notebook.title,
            kind = d.notebook.kind,
            onDismiss = { dialog = null },
        )
        is DialogState.FolderColor -> ColorPickerDialog(
            initial = state.folderColor(d.folder),
            title = "Folder colour",
            onPick = { library.setFolderColor(d.folder.id, it.toArgb()) },
            onDismiss = { dialog = null },
        )
        is DialogState.Delete -> {
            val t = d.target
            val message = when (t) {
                is Target.FolderItem -> {
                    val inside = state.subtreeIds(t.id)
                    val nbCount = state.notebooks.count { it.folderId in inside }
                    val subCount = inside.size - 1
                    "\"${t.name}\" and everything in it ($subCount subfolder(s), $nbCount notebook(s)) will be deleted. This can't be undone."
                }
                is Target.NotebookItem -> "\"${t.name}\" and all its pages will be deleted. This can't be undone."
            }
            ConfirmDialog(
                title = "Delete?",
                message = message,
                confirmLabel = "Delete",
                onConfirm = {
                    when (t) {
                        is Target.FolderItem -> library.deleteFolder(t.id)
                        is Target.NotebookItem -> library.deleteNotebook(t.id)
                    }
                    dialog = null
                },
                onDismiss = { dialog = null },
            )
        }
        DialogState.MoveMany -> {
            // Everything picked already sits in this folder (not so for search results).
            val sameParent = !results
            MoveDialog(
                itemName = "",
                title = "Move ${itemsLabel(pickedCount)} to…",
                library = state,
                currentFolderId = if (sameParent) currentId else null,
                topLevelEnabled = !sameParent || currentId != null,
                excluded = pickedFolders.flatMap { state.subtreeIds(it.id) }.toSet(),
                onMove = { dest ->
                    library.moveItems(pickedFolders.map { it.id }, pickedNotebooks.map { it.id }, dest)
                    Toast.makeText(context, "Moved to ${state.folder(dest)?.name ?: "Library"}", Toast.LENGTH_SHORT).show()
                    dialog = null
                    endSelecting()
                },
                onDismiss = { dialog = null },
            )
        }
        DialogState.DeleteMany -> {
            val inside = pickedFolders.flatMap { state.subtreeIds(it.id) }.toSet()
            val nbTotal = state.notebooks.count { it.folderId in inside || "n:" + it.id in picked }
            val foldersTotal = inside.size
            ConfirmDialog(
                title = "Delete ${itemsLabel(pickedCount)}?",
                message = buildString {
                    append("This deletes ")
                    if (foldersTotal > 0) append(if (foldersTotal == 1) "1 folder and " else "$foldersTotal folders and ")
                    append(if (nbTotal == 1) "1 notebook" else "$nbTotal notebooks")
                    if (foldersTotal > pickedFolders.size || nbTotal > pickedNotebooks.size) append(", including everything inside the folders")
                    append(". This can't be undone.")
                },
                confirmLabel = "Delete",
                onConfirm = {
                    library.deleteItems(pickedFolders.map { it.id }, pickedNotebooks.map { it.id })
                    dialog = null
                    endSelecting()
                },
                onDismiss = { dialog = null },
            )
        }
        is DialogState.ExportMany -> ExportManyDialog(
            notebooks = d.notebooks,
            onDismiss = { dialog = null },
        )
        DialogState.ManageTags -> TagsManagerDialog(state, library, onDismiss = { dialog = null })
        is DialogState.Tags -> {
            val t = d.target
            // Read the item's current tags (the target may be an older copy).
            val current = when (t) {
                is Target.FolderItem -> state.folder(t.id)?.tags
                is Target.NotebookItem -> state.notebook(t.id)?.tags
            }.orEmpty()
            TagPickerDialog(
                title = "Tags for \"${t.name}\"",
                state = state,
                library = library,
                itemTags = listOf(current),
                onApplyOne = { ids ->
                    library.setTags((t as? Target.FolderItem)?.id, (t as? Target.NotebookItem)?.id, ids)
                    dialog = null
                },
                onApplyMany = { _, _ -> },
                onDismiss = { dialog = null },
            )
        }
        DialogState.TagsMany -> TagPickerDialog(
            title = "Tags for ${itemsLabel(pickedCount)}",
            state = state,
            library = library,
            itemTags = pickedFolders.map { it.tags } + pickedNotebooks.map { it.tags },
            onApplyOne = { ids ->
                // Only one item picked: same as its own Tags… dialog.
                library.setTags(pickedFolders.firstOrNull()?.id, pickedNotebooks.firstOrNull()?.id, ids)
                dialog = null
            },
            onApplyMany = { add, remove ->
                library.changeTags(pickedFolders.map { it.id }, pickedNotebooks.map { it.id }, add, remove)
                dialog = null
            },
            onDismiss = { dialog = null },
        )
    }
}

private fun itemsLabel(count: Int) = if (count == 1) "1 item" else "$count items"

@Composable
private fun Header(
    path: List<Folder>,
    onOpenFolder: (String?) -> Unit,
    onNewFolder: () -> Unit,
    onNewNotebook: () -> Unit,
    onImportPdf: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Surface(shadowElevation = 1.dp) {
        Row(
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (path.isNotEmpty()) {
                IconButton(onClick = { onOpenFolder(path.last().parentId) }) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Up one folder")
                }
            } else {
                Spacer(Modifier.width(12.dp))
            }
            // Breadcrumb: Library › Uni › Physics. Each part opens that folder.
            Row(
                Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Crumb("Library", isLast = path.isEmpty()) { onOpenFolder(null) }
                path.forEachIndexed { i, f ->
                    Icon(
                        Icons.Outlined.ChevronRight, contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Crumb(f.name, isLast = i == path.lastIndex) { onOpenFolder(f.id) }
                }
            }
            TextButton(onClick = onImportPdf) {
                Icon(Icons.Outlined.PictureAsPdf, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Import PDF")
            }
            TextButton(onClick = onNewFolder) {
                Icon(Icons.Outlined.CreateNewFolder, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("New folder")
            }
            Spacer(Modifier.width(8.dp))
            FilledTonalButton(onClick = onNewNotebook) {
                Icon(Icons.Outlined.NoteAdd, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("New notebook")
            }
            Spacer(Modifier.width(4.dp))
            IconButton(onClick = onOpenSettings) {
                SettingsGearIcon()
            }
        }
    }
}

@Composable
private fun Crumb(label: String, isLast: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = !isLast) {
        Text(
            label,
            style = if (isLast) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium,
            fontWeight = if (isLast) FontWeight.SemiBold else FontWeight.Normal,
            color = if (isLast) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary,
            maxLines = 1,
        )
    }
}

/** Search field, Favourites filter, sort, grid/list switch and the Select button. */
@Composable
private fun ToolsRow(
    query: String,
    onQuery: (String) -> Unit,
    favoritesOnly: Boolean,
    onFavoritesOnly: (Boolean) -> Unit,
    sort: LibrarySort,
    onSort: (LibrarySort) -> Unit,
    view: LibraryView,
    onView: (LibraryView) -> Unit,
    onSelect: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(start = 24.dp, end = 16.dp, top = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SearchField(query, onQuery, Modifier.width(340.dp))
        Spacer(Modifier.width(12.dp))
        FilterChip(
            selected = favoritesOnly,
            onClick = { onFavoritesOnly(!favoritesOnly) },
            label = { Text("Favourites") },
            leadingIcon = {
                Icon(
                    if (favoritesOnly) Icons.Filled.Star else Icons.Outlined.StarBorder,
                    contentDescription = null,
                    tint = if (favoritesOnly) FavoriteColor else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            },
        )
        Spacer(Modifier.weight(1f))
        var sortMenu by remember { mutableStateOf(false) }
        Box {
            TextButton(onClick = { sortMenu = true }) {
                Icon(Icons.AutoMirrored.Outlined.Sort, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Sort: ${sort.label}")
            }
            DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                LibrarySort.entries.forEach { s ->
                    DropdownMenuItem(
                        text = { Text(s.label) },
                        leadingIcon = {
                            if (s == sort) Icon(Icons.Outlined.Check, null) else Spacer(Modifier.size(24.dp))
                        },
                        onClick = { sortMenu = false; onSort(s) },
                    )
                }
            }
        }
        Spacer(Modifier.width(4.dp))
        // Grid | list
        Row(
            Modifier
                .clip(RoundedCornerShape(20.dp))
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(20.dp)),
        ) {
            ViewButton(Icons.Outlined.GridView, "Grid view", view == LibraryView.GRID) { onView(LibraryView.GRID) }
            ViewButton(Icons.AutoMirrored.Outlined.ViewList, "List view", view == LibraryView.LIST) { onView(LibraryView.LIST) }
        }
        Spacer(Modifier.width(8.dp))
        TextButton(onClick = onSelect) {
            Icon(Icons.Outlined.CheckCircle, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Select")
        }
    }
}

@Composable
private fun ViewButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(width = 48.dp, height = 40.dp)
            .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon, contentDescription = label,
            tint = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Compact rounded search box: magnifier, text, clear button. */
@Composable
private fun SearchField(query: String, onQuery: (String) -> Unit, modifier: Modifier) {
    val focus = LocalFocusManager.current
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier.height(40.dp),
    ) {
        Row(Modifier.padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Search, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (query.isEmpty()) {
                    Text("Search all notebooks and folders", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQuery,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (query.isNotEmpty()) {
                BarButton(onClick = { onQuery(""); focus.clearFocus() }) {
                    Icon(Icons.Outlined.Close, contentDescription = "Clear search", modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

/** Select mode's bar: "N selected", Select all/none, Move to…, Export, Delete, close. */
@Composable
private fun SelectionBar(
    count: Int,
    allPicked: Boolean,
    canExport: Boolean,
    onSelectAll: () -> Unit,
    onMove: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
    onTags: () -> Unit,
    onClose: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp),
    ) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, contentDescription = "Stop selecting") }
            Text(
                if (count == 0) "Tap cards to select them" else "$count selected",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onSelectAll) { Text(if (allPicked) "Select none" else "Select all") }
            TextButton(onClick = onTags, enabled = count > 0) {
                Icon(Icons.AutoMirrored.Outlined.Label, null)
                Spacer(Modifier.width(6.dp))
                Text("Tags…")
            }
            TextButton(onClick = onMove, enabled = count > 0) {
                Icon(Icons.AutoMirrored.Outlined.DriveFileMove, null)
                Spacer(Modifier.width(6.dp))
                Text("Move to…")
            }
            TextButton(onClick = onExport, enabled = canExport) {
                Icon(Icons.Outlined.SaveAlt, null)
                Spacer(Modifier.width(6.dp))
                Text("Export")
            }
            TextButton(onClick = onDelete, enabled = count > 0) {
                Icon(Icons.Outlined.Delete, null, tint = if (count > 0) MaterialTheme.colorScheme.error else Color.Unspecified)
                Spacer(Modifier.width(6.dp))
                Text("Delete", color = if (count > 0) MaterialTheme.colorScheme.error else Color.Unspecified)
            }
        }
    }
}

@Composable
private fun EmptyState(title: String, hint: String, modifier: Modifier) {
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.size(4.dp))
            Text(hint, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private val FavoriteColor = Color(0xFFF5B400)

/** A folder drawn like a real one: back panel, a dark sheet peeking out, front panel with a tab. */
@Composable
private fun FolderShape(color: Color, modifier: Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        drawRect(lerp(color, Color.Black, 0.09f))
        // The sheet inside the folder, peeking out above the front panel.
        drawRoundRect(
            Color(0xFF242428),
            topLeft = Offset(w * 0.5f, h * 0.19f),
            size = Size(w * 0.45f, h * 0.3f),
            cornerRadius = CornerRadius(h * 0.06f),
        )
        val r = h * 0.07f
        val tabTop = h * 0.2f
        val top = h * 0.265f
        val front = Path().apply {
            moveTo(0f, tabTop + r)
            quadraticTo(0f, tabTop, r, tabTop)
            lineTo(w * 0.40f, tabTop)
            cubicTo(w * 0.46f, tabTop, w * 0.47f, top, w * 0.54f, top)
            lineTo(w - r, top)
            quadraticTo(w, top, w, top + r)
            lineTo(w, h)
            lineTo(0f, h)
            close()
        }
        drawPath(front, color)
    }
}

/** Tick shown on every card in select mode (filled when picked). */
@Composable
private fun SelectionMark(picked: Boolean?, modifier: Modifier) {
    if (picked == null) return
    Box(modifier.size(28.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surface), contentAlignment = Alignment.Center) {
        Icon(
            if (picked) Icons.Filled.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
            contentDescription = if (picked) "Selected" else "Not selected",
            tint = if (picked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(26.dp),
        )
    }
}

@Composable
private fun FolderTile(state: LibraryRepository.State, folder: Folder, itemCount: Int, path: String?, selection: Boolean?, onAction: (DialogState) -> Unit) {
    val color = state.folderColor(folder)
    val onColor = onFolderColor(color)
    Box(Modifier.fillMaxWidth().aspectRatio(1f)) {
        FolderShape(color, Modifier.matchParentSize())
        Row(
            Modifier.fillMaxWidth().padding(start = 18.dp, end = 6.dp, top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(itemsLabel(itemCount), style = MaterialTheme.typography.bodyMedium, color = onColor.copy(alpha = 0.9f), modifier = Modifier.weight(1f))
            ItemMenu(state, Target.FolderItem(folder), onAction, tint = onColor)
        }
        Column(Modifier.align(Alignment.BottomStart).padding(start = 20.dp, end = 48.dp, bottom = 18.dp)) {
            path?.let {
                Text("in $it", style = MaterialTheme.typography.bodySmall, color = onColor.copy(alpha = 0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(
                folder.name,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = onColor,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            TagPills(state.tagsOf(folder.tags), onColor = onColor, max = 2, modifier = Modifier.padding(top = 6.dp))
        }
        SelectionMark(selection, Modifier.align(Alignment.BottomEnd).padding(14.dp))
    }
}

@Composable
private fun FolderRow(state: LibraryRepository.State, folder: Folder, itemCount: Int, path: String?, selection: Boolean?, onAction: (DialogState) -> Unit) {
    ListRow(
        leading = {
            Icon(Icons.Filled.Folder, contentDescription = null, tint = state.folderColor(folder), modifier = Modifier.size(44.dp))
        },
        title = folder.name,
        tags = state.tagsOf(folder.tags),
        subtitle = itemsLabel(itemCount) + (path?.let { " · in $it" } ?: ""),
        favorite = false,
        selection = selection,
        menu = { ItemMenu(state, Target.FolderItem(folder), onAction) },
    )
}

@Composable
private fun notebookThumbnail(notebook: NotebookMeta): ImageBitmap? {
    val app = LocalContext.current.applicationContext as OpeninkApp
    // Reload the thumbnail whenever the notebook is saved.
    val thumbnail by produceState<ImageBitmap?>(null, notebook.id, notebook.modifiedAt) {
        value = withContext(DiskDispatcher) {
            val file = app.notebookStore.thumbnailFile(notebook.id)
            if (file.exists()) BitmapFactory.decodeFile(file.path)?.asImageBitmap() else null
        }
    }
    return thumbnail
}

/** "p. 3: …the words around the first match… (+2 more)". */
private fun matchSummary(hits: List<SearchHit>, query: String): String {
    val first = hits.first()
    val line = first.line.trim()
    val at = line.indexOf(query.trim(), ignoreCase = true)
    val from = (at - 24).coerceAtLeast(0)
    val to = (from + 70).coerceAtMost(line.length)
    val snippet = (if (from > 0) "…" else "") + line.substring(from, to) + (if (to < line.length) "…" else "")
    val where = first.page?.let { "p. ${it + 1}: " }.orEmpty()
    val more = if (hits.size > 1) " (+${hits.size - 1} more)" else ""
    return "$where“$snippet”$more"
}

private fun formatDate(millis: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(millis))

@Composable
private fun NotebookTile(state: LibraryRepository.State, notebook: NotebookMeta, path: String?, match: String?, selection: Boolean?, onAction: (DialogState) -> Unit) {
    val thumbnail = notebookThumbnail(notebook)
    val tags = state.tagsOf(notebook.tags)
    val stripe = state.notebookColorArgb(notebook)
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().aspectRatio(1f),
    ) {
        Box {
            Column(Modifier.fillMaxSize()) {
                // The colour of the notebook's first coloured tag, as a band along the top.
                if (stripe != null) Box(Modifier.fillMaxWidth().height(5.dp).background(Color(stripe)))
                Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 6.dp, top = if (stripe != null) 5.dp else 10.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            (path?.let { "$it · " } ?: "") + formatDate(notebook.modifiedAt),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            notebook.title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        TagPills(tags, max = 2, modifier = Modifier.padding(top = 4.dp))
                    }
                    if (notebook.favorite) {
                        Icon(Icons.Filled.Star, contentDescription = "Favourite", tint = FavoriteColor, modifier = Modifier.size(20.dp))
                    }
                    ItemMenu(state, Target.NotebookItem(notebook), onAction)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Box(Modifier.fillMaxWidth().weight(1f).background(MaterialTheme.colorScheme.surface)) {
                    thumbnail?.let {
                        Image(it, contentDescription = null, contentScale = ContentScale.Crop, alignment = Alignment.TopCenter, modifier = Modifier.fillMaxSize())
                    }
                    if (notebook.kind == NotebookKind.CANVAS && match == null) CanvasBadge(Modifier.align(Alignment.BottomStart).padding(8.dp))
                    match?.let {
                        Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth()) {
                            // Room on the right for the selection tick.
                            Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 14.dp, end = if (selection != null) 48.dp else 14.dp, top = 8.dp, bottom = 8.dp))
                        }
                    }
                }
            }
            SelectionMark(selection, Modifier.align(Alignment.BottomEnd).padding(14.dp))
        }
    }
}

@Composable
private fun CanvasBadge(modifier: Modifier) {
    Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.secondaryContainer, modifier = modifier) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.AllInclusive, contentDescription = null, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(4.dp))
            Text("Canvas", style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun NotebookRow(state: LibraryRepository.State, notebook: NotebookMeta, path: String?, match: String?, selection: Boolean?, onAction: (DialogState) -> Unit) {
    val thumbnail = notebookThumbnail(notebook)
    ListRow(
        leading = {
            Box(
                Modifier
                    .size(width = 40.dp, height = 52.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(6.dp)),
            ) {
                thumbnail?.let {
                    Image(it, contentDescription = null, contentScale = ContentScale.Crop, alignment = Alignment.TopCenter, modifier = Modifier.fillMaxSize())
                }
            }
        },
        title = notebook.title,
        tags = state.tagsOf(notebook.tags),
        subtitle = match ?: formatDate(notebook.modifiedAt) +
            (if (notebook.kind == NotebookKind.CANVAS) " · Canvas" else "") +
            (path?.let { " · in $it" } ?: ""),
        favorite = notebook.favorite,
        selection = selection,
        menu = { ItemMenu(state, Target.NotebookItem(notebook), onAction) },
    )
}

@Composable
private fun ListRow(
    leading: @Composable () -> Unit,
    title: String,
    tags: List<io.github.parthkinkar.openink.model.Tag>,
    subtitle: String,
    favorite: Boolean,
    selection: Boolean?,
    menu: @Composable () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.height(72.dp).padding(start = 14.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(48.dp), contentAlignment = Alignment.Center) { leading() }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    TagPills(tags, max = 4, modifier = Modifier.padding(start = 10.dp))
                }
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (favorite) {
                Icon(Icons.Filled.Star, contentDescription = "Favourite", tint = FavoriteColor, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(4.dp))
            }
            if (selection != null) {
                SelectionMark(selection, Modifier.padding(horizontal = 6.dp))
            }
            menu()
        }
    }
}

/** The ⋯ menu on a card. Folders: colour first; notebooks: favourite first. */
@Composable
private fun ItemMenu(state: LibraryRepository.State, target: Target, onAction: (DialogState) -> Unit, tint: Color = Color.Unspecified) {
    val app = LocalContext.current.applicationContext as OpeninkApp
    var open by remember { mutableStateOf(false) }
    Box {
        BarButton(onClick = { open = true }) {
            Icon(
                Icons.Outlined.MoreHoriz,
                contentDescription = "More options for ${target.name}",
                tint = if (tint == Color.Unspecified) MaterialTheme.colorScheme.onSurfaceVariant else tint,
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            when (target) {
                is Target.FolderItem -> {
                    val current = state.folderColor(target.folder)
                    val colourTag = state.tagsOf(target.folder.tags).firstOrNull { it.colorArgb != null }
                    if (colourTag != null) {
                        // A coloured tag decides the colour; the quick colours wouldn't show.
                        Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            TagDot(colourTag, 14.dp)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "Colour from tag \"${colourTag.name}\"",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    } else {
                    Text(
                        "Colour",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 16.dp, top = 8.dp),
                    )
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FolderColors.forEachIndexed { i, c ->
                            val selected = c.toArgb() == current.toArgb()
                            Box(
                                Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(c)
                                    .clickable {
                                        open = false
                                        // The first colour is the default: stored as "no colour".
                                        app.library.setFolderColor(target.id, if (i == 0) null else c.toArgb())
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (selected) Icon(Icons.Outlined.Check, contentDescription = "Current colour", tint = onFolderColor(c), modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                    DropdownMenuItem(
                        text = { Text("Custom colour…") },
                        leadingIcon = { Icon(Icons.Outlined.Palette, null) },
                        onClick = { open = false; onAction(DialogState.FolderColor(target.folder)) },
                    )
                    }
                    HorizontalDivider()
                }
                is Target.NotebookItem -> {
                    val fav = target.notebook.favorite
                    DropdownMenuItem(
                        text = { Text(if (fav) "Remove from favourites" else "Add to favourites") },
                        leadingIcon = { Icon(if (fav) Icons.Filled.Star else Icons.Outlined.StarBorder, null, tint = if (fav) FavoriteColor else LocalIconTint()) },
                        onClick = { open = false; app.library.setFavorite(target.id, !fav) },
                    )
                }
            }
            DropdownMenuItem(
                text = { Text("Tags…") },
                leadingIcon = { Icon(Icons.AutoMirrored.Outlined.Label, null) },
                onClick = { open = false; onAction(DialogState.Tags(target)) },
            )
            DropdownMenuItem(
                text = { Text("Rename") },
                leadingIcon = { Icon(Icons.Outlined.DriveFileRenameOutline, null) },
                onClick = { open = false; onAction(DialogState.Rename(target)) },
            )
            DropdownMenuItem(
                text = { Text("Move to…") },
                leadingIcon = { Icon(Icons.AutoMirrored.Outlined.DriveFileMove, null) },
                onClick = { open = false; onAction(DialogState.Move(target)) },
            )
            if (target is Target.NotebookItem) {
                DropdownMenuItem(
                    text = { Text("Export…") },
                    leadingIcon = { Icon(Icons.Outlined.SaveAlt, null) },
                    onClick = { open = false; onAction(DialogState.Export(target.notebook)) },
                )
            }
            DropdownMenuItem(
                text = { Text("Delete") },
                leadingIcon = { Icon(Icons.Outlined.Delete, null) },
                onClick = { open = false; onAction(DialogState.Delete(target)) },
            )
        }
    }
}

@Composable
private fun LocalIconTint(): Color = androidx.compose.material3.LocalContentColor.current
