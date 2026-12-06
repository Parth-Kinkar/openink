package io.github.parthkinkar.openink.ui

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.FormatListNumbered
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.OutlinedButton
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.VerticalAlignBottom
import androidx.compose.material.icons.outlined.VerticalAlignTop
import androidx.compose.material3.FilterChip
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.zIndex
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import io.github.parthkinkar.openink.model.Page
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.isActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AllInclusive
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.canvas.Brushes
import io.github.parthkinkar.openink.canvas.PagedCanvasView
import io.github.parthkinkar.openink.model.NotebookKind
import io.github.parthkinkar.openink.model.NotebookMeta
import io.github.parthkinkar.openink.storage.DiskDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext

/** A centred panel over the editor with a title and a close button, like Settings. */
@Composable
fun OverlayPanel(
    title: String,
    onClose: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable () -> Unit,
) {
    BackHandler(onBack = onClose)
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.4f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClose),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            tonalElevation = 2.dp,
            shadowElevation = 12.dp,
            modifier = Modifier
                .widthIn(max = 900.dp)
                .fillMaxWidth(0.92f)
                .fillMaxHeight(0.9f)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
        ) {
            Column {
                Row(Modifier.padding(start = 24.dp, end = 8.dp, top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                    actions()
                    IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, contentDescription = "Close") }
                }
                content()
            }
        }
    }
}

/** Page thumbnails render one at a time, off the main thread (an Ink renderer isn't thread-safe). */
@OptIn(ExperimentalCoroutinesApi::class)
private val thumbnailThread = Dispatchers.Default.limitedParallelism(1)
private val thumbnailRenderer by lazy { Brushes.createOffscreenRenderer() }

/** Colour of a set bookmark ribbon: a warm red that shows on white, coloured and black paper. */
private val BookmarkRed = Color(0xFFE03131)

/**
 * Page manager (page notebooks only): a thumbnail of every page, drawn as it scrolls into view.
 * Tap = go to that page. Each page has a bookmark ribbon (tap to set/clear) and a ⋮ menu: insert a
 * page before/after, duplicate, delete. Press and hold a page, then drag, to move it. The header's
 * "Bookmarked" chip shows only bookmarked pages. The tick button beside it starts select mode: tap
 * pages to pick them, then delete, export or move them together (to the start, the end or after a
 * given page). In view-only mode only bookmarks and export are available.
 * Every change except bookmarks is one undo step in the editor.
 */
@Composable
fun PageManagerPanel(
    canvas: PagedCanvasView,
    onClose: () -> Unit,
    /** Export these pages (the editor shows the export dialog). */
    onExportPages: (Set<String>) -> Unit = {},
) {
    var pages by remember { mutableStateOf(canvas.pageList()) }
    fun currentPageId() = canvas.pageList().getOrNull(canvas.currentPageIndex())?.id
    var currentId by remember { mutableStateOf(currentPageId()) }
    fun refresh() {
        pages = canvas.pageList()
        currentId = currentPageId()
    }
    val editable = !canvas.viewOnly
    var bookmarkedOnly by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<Page?>(null) }
    val bookmarkCount = pages.count { it.bookmarked }

    // Select mode: picked page ids, and the dialogs of its action bar.
    var selecting by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf(emptySet<String>()) }
    var confirmBulkDelete by remember { mutableStateOf(false) }
    var askMoveAfter by remember { mutableStateOf(false) }
    fun endSelecting() {
        selecting = false
        picked = emptySet()
    }

    val gridState = rememberLazyGridState(initialFirstVisibleItemIndex = canvas.currentPageIndex())

    // Dragging a page: its id, where it started, the live order while dragging, the finger position
    // (grid viewport coordinates) and where the finger holds the card.
    var dragId by remember { mutableStateOf<String?>(null) }
    var dragFrom by remember { mutableIntStateOf(-1) }
    var dragOrder by remember { mutableStateOf<List<Page>?>(null) }
    var pointer by remember { mutableStateOf(Offset.Zero) }
    var grab by remember { mutableStateOf(Offset.Zero) }
    val canDrag = editable && !bookmarkedOnly && !selecting

    val shown = dragOrder ?: if (bookmarkedOnly) pages.filter { it.bookmarked } else pages
    val numbers = remember(pages, dragOrder) { (dragOrder ?: pages).withIndex().associate { it.value.id to it.index + 1 } }

    /**
     * While dragging: moves the dragged page to the place of the card under the finger (or to the
     * end, over the empty space after the last page).
     */
    fun followPointer() {
        val order = dragOrder ?: return
        val visible = gridState.layoutInfo.visibleItemsInfo
        val target = visible.firstOrNull { info ->
            info.key != dragId &&
                pointer.x >= info.offset.x && pointer.x < info.offset.x + info.size.width &&
                pointer.y >= info.offset.y && pointer.y < info.offset.y + info.size.height
        }
        val from = order.indexOfFirst { it.id == dragId }
        val to = if (target != null) {
            order.indexOfFirst { it.id == target.key }
        } else {
            val last = visible.lastOrNull()?.takeIf { it.index == order.lastIndex } ?: return
            val pastLast = pointer.y >= last.offset.y + last.size.height ||
                (pointer.y >= last.offset.y && pointer.x >= last.offset.x + last.size.width)
            if (pastLast) order.lastIndex else return
        }
        if (from < 0 || to < 0 || from == to) return
        // The grid keeps its first visible item in place; when that item moves, hold the scroll still.
        val first = gridState.firstVisibleItemIndex
        val firstOffset = gridState.firstVisibleItemScrollOffset
        dragOrder = order.toMutableList().apply { add(to, removeAt(from)) }
        // requestScrollToItem applies in the same layout pass as the new order (no visible jump).
        if (from == first || to == first) gridState.requestScrollToItem(first, firstOffset)
    }

    fun endDrag(commit: Boolean) {
        val order = dragOrder
        val id = dragId
        if (commit && order != null && id != null) {
            val to = order.indexOfFirst { it.id == id }
            if (to >= 0 && to != dragFrom) canvas.movePage(dragFrom, to)
        }
        dragOrder = null
        dragId = null
        refresh()
    }

    // Scrolls the grid while a dragged page is held near its top or bottom edge.
    val density = LocalDensity.current
    LaunchedEffect(dragId) {
        if (dragId == null) return@LaunchedEffect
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

    /** Indices (in the notebook) of the picked pages, in page order. */
    fun pickedIndices() = pages.indices.filter { pages[it].id in picked }

    /** Moves the picked pages to [insertAt] among the other pages, then shows them in the grid. */
    fun movePicked(insertAt: Int) {
        canvas.movePages(pickedIndices(), insertAt)
        refresh()
        val list = if (bookmarkedOnly) pages.filter { it.bookmarked } else pages
        gridState.requestScrollToItem(list.indexOfFirst { it.id in picked }.coerceAtLeast(0))
    }

    OverlayPanel(
        if (selecting) "${picked.size} selected" else "Pages (${pages.size})",
        onClose,
        actions = {
            IconButton(onClick = { if (selecting) endSelecting() else selecting = true }) {
                Icon(
                    if (selecting) Icons.Filled.CheckCircle else Icons.Outlined.CheckCircle,
                    contentDescription = if (selecting) "Stop selecting pages" else "Select pages",
                    tint = if (selecting) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                )
            }
            FilterChip(
                selected = bookmarkedOnly,
                onClick = { bookmarkedOnly = !bookmarkedOnly },
                label = { Text("Bookmarked ($bookmarkCount)") },
                leadingIcon = {
                    Icon(
                        if (bookmarkedOnly) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
                modifier = Modifier.padding(end = 4.dp),
            )
        },
    ) {
      // Registered after the panel's own Back handler, so Back leaves select mode first.
      BackHandler(enabled = selecting, onBack = ::endSelecting)
      Column(Modifier.fillMaxSize()) {
        if (canDrag || selecting) {
            Text(
                if (selecting) "Tap pages to select them" else "Press and hold a page, then drag to move it",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 24.dp),
            )
        }
        if (bookmarkedOnly && shown.isEmpty()) {
            Text(
                "No bookmarked pages yet. Tap the bookmark on a page to add one.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(24.dp),
            )
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(150.dp),
            state = gridState,
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(20.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            items(shown, key = { it.id }) { page ->
                val number = numbers[page.id] ?: 0
                val dragging = page.id == dragId
                val thumbnail by produceState<ImageBitmap?>(null, page.id) {
                    val job = canvas.pageThumbnailJob(page.id) ?: return@produceState
                    value = withContext(thumbnailThread) { job(thumbnailRenderer, 300).asImageBitmap() }
                }
                val isPicked = page.id in picked
                // Outline: the picked pages in select mode, otherwise the page in view.
                val selected = if (selecting) isPicked else page.id == currentId
                Column(
                    Modifier
                        .then(if (dragging) Modifier else Modifier.animateItem())
                        .zIndex(if (dragging) 1f else 0f)
                        .graphicsLayer {
                            if (!dragging) return@graphicsLayer
                            val info = gridState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == page.id } ?: return@graphicsLayer
                            translationX = pointer.x - grab.x - info.offset.x
                            translationY = pointer.y - grab.y - info.offset.y
                            scaleX = 1.06f
                            scaleY = 1.06f
                            shadowElevation = 16f
                        }
                        .pointerInput(page.id, canDrag) {
                            if (!canDrag) return@pointerInput
                            val gesture = currentCoroutineContext()[Job]
                            detectDragGesturesAfterLongPress(
                                onDragStart = { offset ->
                                    val info = gridState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == page.id }
                                    if (info != null) {
                                        grab = offset
                                        pointer = Offset(info.offset.x + offset.x, info.offset.y + offset.y)
                                        dragFrom = pages.indexOfFirst { it.id == page.id }
                                        dragOrder = pages
                                        dragId = page.id
                                    }
                                },
                                onDrag = { change, amount ->
                                    if (dragId == page.id) {
                                        change.consume()
                                        pointer += amount
                                        followPointer()
                                    }
                                },
                                onDragEnd = { if (dragId == page.id) endDrag(commit = true) },
                                // Compose also calls this when a card is disposed (scrolled out of view), even
                                // one that isn't being dragged. Only the dragged card ends the drag, and if
                                // it is the one disposed, the move made so far is kept.
                                onDragCancel = { if (dragId == page.id) endDrag(commit = gesture?.isActive == false) },
                            )
                        }
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(enabled = dragId == null) {
                            if (selecting) {
                                picked = if (isPicked) picked - page.id else picked + page.id
                            } else {
                                canvas.goToPage(number - 1)
                                onClose()
                            }
                        }
                        .padding(4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    // Each page keeps its own shape (portrait, landscape, slides…) inside a common cell.
                    Box(Modifier.fillMaxWidth().aspectRatio(0.75f), contentAlignment = Alignment.Center) {
                        Box(
                            Modifier
                                .aspectRatio(page.style.width / page.style.height)
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color(page.style.paperArgb))
                                .border(
                                    if (selected) 3.dp else 1.dp,
                                    if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                    RoundedCornerShape(6.dp),
                                ),
                        ) {
                            thumbnail?.let { Image(it, contentDescription = "Page $number", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize()) }
                            BookmarkButton(
                                bookmarked = page.bookmarked,
                                onClick = {
                                    canvas.setBookmarked(pages.indexOfFirst { it.id == page.id }, !page.bookmarked)
                                    refresh()
                                },
                                modifier = Modifier.align(Alignment.TopEnd),
                            )
                            if (selecting) PickMark(isPicked, Modifier.align(Alignment.TopStart))
                        }
                    }
                    Box(Modifier.fillMaxWidth().padding(top = 2.dp), contentAlignment = Alignment.Center) {
                        Text(
                            "$number",
                            style = MaterialTheme.typography.labelLarge,
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        )
                        if (editable && !selecting) {
                            PageActionsMenu(
                                canDelete = pages.size > 1,
                                modifier = Modifier.align(Alignment.CenterEnd),
                                onInsertBefore = { canvas.insertPage(number - 1); refresh() },
                                onInsertAfter = { canvas.insertPage(number); refresh() },
                                onDuplicate = { canvas.duplicatePage(number - 1); refresh() },
                                onDelete = { confirmDelete = page },
                            )
                        }
                    }
                }
            }
        }
        if (selecting) {
            SelectionActionBar(
                count = picked.size,
                allPicked = shown.isNotEmpty() && shown.all { it.id in picked },
                editable = editable,
                canDelete = picked.isNotEmpty() && picked.size < pages.size,
                onPickAll = { all -> picked = if (all) picked + shown.map { it.id } else picked - shown.map { it.id }.toSet() },
                onDelete = { confirmBulkDelete = true },
                onExport = { onExportPages(picked) },
                onMoveToStart = { movePicked(0) },
                onMoveToEnd = { movePicked(pages.size) },
                onMoveAfter = { askMoveAfter = true },
            )
        }
      }
    }

    if (confirmBulkDelete) {
        val count = picked.size
        ConfirmDialog(
            title = if (count == 1) "Delete 1 page?" else "Delete $count pages?",
            message = "The selected pages and everything on them will be deleted. You can undo this in the editor.",
            confirmLabel = "Delete",
            onConfirm = {
                canvas.deletePages(pickedIndices())
                confirmBulkDelete = false
                endSelecting()
                refresh()
            },
            onDismiss = { confirmBulkDelete = false },
        )
    }
    if (askMoveAfter) {
        MoveAfterDialog(
            count = picked.size,
            pageCount = pages.size,
            onMove = { after ->
                // Position among the pages that stay: the unpicked pages up to page [after].
                movePicked(pages.take(after).count { it.id !in picked })
                askMoveAfter = false
            },
            onDismiss = { askMoveAfter = false },
        )
    }

    confirmDelete?.let { page ->
        val number = pages.indexOfFirst { it.id == page.id } + 1
        ConfirmDialog(
            title = "Delete page $number?",
            message = "Page $number and everything on it will be deleted. You can undo this in the editor.",
            confirmLabel = "Delete",
            onConfirm = {
                canvas.deletePage(number - 1)
                confirmDelete = null
                refresh()
            },
            onDismiss = { confirmDelete = null },
        )
    }
}

/** Select mode's tick in a thumbnail's top-left corner: an empty ring, or a filled tick when picked. */
@Composable
private fun PickMark(picked: Boolean, modifier: Modifier = Modifier) {
    Box(
        modifier.padding(6.dp).size(28.dp).clip(CircleShape)
            .background(if (picked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface.copy(alpha = 0.8f))
            .border(2.dp, if (picked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (picked) Icon(Icons.Filled.Check, contentDescription = "Selected", tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(20.dp))
    }
}

/** Bottom bar of select mode: select all/none, then Move ▾, Delete and Export for the picked pages. */
@Composable
private fun SelectionActionBar(
    count: Int,
    allPicked: Boolean,
    editable: Boolean,
    canDelete: Boolean,
    onPickAll: (Boolean) -> Unit,
    onDelete: () -> Unit,
    onExport: () -> Unit,
    onMoveToStart: () -> Unit,
    onMoveToEnd: () -> Unit,
    onMoveAfter: () -> Unit,
) {
    HorizontalDivider()
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TextButton(onClick = { onPickAll(!allPicked) }) { Text(if (allPicked) "Select none" else "Select all") }
        if (!editable) {
            // Move and Delete are hidden in view-only; say why, so they don't look missing.
            Icon(Icons.Outlined.Visibility, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                "View only: turn it off (eye button) to move or delete pages",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
        } else {
            Spacer(Modifier.weight(1f))
        }
        if (editable) {
            var moveOpen by remember { mutableStateOf(false) }
            Box {
                OutlinedButton(onClick = { moveOpen = true }, enabled = count > 0) {
                    Icon(Icons.Outlined.DriveFileMove, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Move")
                    Icon(Icons.Outlined.ArrowDropDown, null)
                }
                DropdownMenu(expanded = moveOpen, onDismissRequest = { moveOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("Move to start") },
                        leadingIcon = { Icon(Icons.Outlined.VerticalAlignTop, null) },
                        onClick = { moveOpen = false; onMoveToStart() },
                    )
                    DropdownMenuItem(
                        text = { Text("Move to end") },
                        leadingIcon = { Icon(Icons.Outlined.VerticalAlignBottom, null) },
                        onClick = { moveOpen = false; onMoveToEnd() },
                    )
                    DropdownMenuItem(
                        text = { Text("Move after page…") },
                        leadingIcon = { Icon(Icons.Outlined.FormatListNumbered, null) },
                        onClick = { moveOpen = false; onMoveAfter() },
                    )
                }
            }
            OutlinedButton(
                onClick = onDelete,
                enabled = canDelete,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) {
                Icon(Icons.Outlined.Delete, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Delete")
            }
        }
        FilledTonalButton(onClick = onExport, enabled = count > 0) {
            Icon(Icons.Outlined.SaveAlt, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Export")
        }
    }
}

/** "Move after page…": asks for a page number (as numbered now); the picked pages go right after it. */
@Composable
private fun MoveAfterDialog(count: Int, pageCount: Int, onMove: (Int) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf("") }
    val number = text.toIntOrNull()
    val valid = number != null && number in 1..pageCount
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (count == 1) "Move 1 page" else "Move $count pages") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Put them right after page:")
                OutlinedTextField(
                    value = text,
                    onValueChange = { v -> text = v.filter(Char::isDigit).take(5) },
                    singleLine = true,
                    isError = text.isNotEmpty() && !valid,
                    supportingText = { Text("1 to $pageCount, as the pages are numbered now") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (valid) onMove(number!!) }),
                    modifier = Modifier.focusRequester(focus),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onMove(number!!) }, enabled = valid) { Text("Move") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Bookmark ribbon in a page thumbnail's corner: an outline when off, filled red when on. */
@Composable
private fun BookmarkButton(bookmarked: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier
            .padding(2.dp)
            .size(36.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (bookmarked) {
            Icon(Icons.Filled.Bookmark, contentDescription = "Remove bookmark", tint = BookmarkRed, modifier = Modifier.size(26.dp))
        } else {
            // A light disc behind the outline keeps it visible on dark paper and PDF pages.
            Box(
                Modifier.size(28.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surface.copy(alpha = 0.8f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.BookmarkBorder, contentDescription = "Bookmark page",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
            }
        }
    }
}

/** ⋮ button under a page thumbnail with the page's actions. */
@Composable
private fun PageActionsMenu(
    canDelete: Boolean,
    modifier: Modifier,
    onInsertBefore: () -> Unit,
    onInsertAfter: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        BarButton(onClick = { open = true }) { Icon(Icons.Outlined.MoreVert, contentDescription = "Page actions") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text("Insert page before") },
                leadingIcon = { Icon(Icons.Outlined.VerticalAlignTop, null) },
                onClick = { open = false; onInsertBefore() },
            )
            DropdownMenuItem(
                text = { Text("Insert page after") },
                leadingIcon = { Icon(Icons.Outlined.VerticalAlignBottom, null) },
                onClick = { open = false; onInsertAfter() },
            )
            DropdownMenuItem(
                text = { Text("Duplicate") },
                leadingIcon = { Icon(Icons.Outlined.ContentCopy, null) },
                onClick = { open = false; onDuplicate() },
            )
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text("Delete") },
                leadingIcon = { Icon(Icons.Outlined.Delete, null) },
                enabled = canDelete,
                onClick = { open = false; onDelete() },
            )
        }
    }
}

/**
 * Note picker: a menu of recently opened notebooks, then the other notebooks in the current
 * notebook's folder. Picking one switches to it without going back to the library.
 */
@Composable
fun NotePickerMenu(currentId: String, expanded: Boolean, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val app = LocalContext.current.applicationContext as OpeninkApp
    val library by app.library.state.collectAsState()
    val settings by app.settings.state.collectAsState()
    val current = library.notebook(currentId)

    val recent = settings.recentNotebooks.filter { it != currentId }.mapNotNull { library.notebook(it) }.take(5)
    val sameFolder = library.notebooksIn(current?.folderId).filter { it.id != currentId && it !in recent }
    val folderName = current?.folderId?.let { library.folder(it)?.name } ?: "Library"

    OiMenu(expanded = expanded, onDismiss = onDismiss, width = 300.dp) {
        if (recent.isEmpty() && sameFolder.isEmpty()) {
            Text(
                "No other notebooks yet",
                style = OiType.Meta, color = Oi.colors.textMuted,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            )
        }
        if (recent.isNotEmpty()) {
            OiMenuLabel("Recent")
            recent.forEach { nb -> NoteRow(nb, folder = nb.folderId?.let { library.folder(it)?.name }) { onDismiss(); onPick(nb.id) } }
        }
        if (sameFolder.isNotEmpty()) {
            if (recent.isNotEmpty()) OiMenuDivider()
            OiMenuLabel("In $folderName")
            sameFolder.forEach { nb -> NoteRow(nb, folder = null) { onDismiss(); onPick(nb.id) } }
        }
    }
}

/** One notebook in the picker: thumbnail on paper, title, "Folder · 12 pages" or a Canvas badge. */
@Composable
private fun NoteRow(notebook: NotebookMeta, folder: String?, onClick: () -> Unit) {
    val app = LocalContext.current.applicationContext as OpeninkApp
    val c = Oi.colors
    val thumbnail by produceState<ImageBitmap?>(null, notebook.id, notebook.modifiedAt) {
        value = withContext(DiskDispatcher) {
            val file = app.notebookStore.thumbnailFile(notebook.id)
            if (!file.exists()) null
            else BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = 4 })?.asImageBitmap()
        }
    }
    val pages = notebookPageCount(notebook)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.size(width = 34.dp, height = 46.dp).clip(RoundedCornerShape(6.dp))
                .background(Color.White).border(1.dp, c.outline, RoundedCornerShape(6.dp)),
        ) {
            thumbnail?.let { Image(it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                notebook.title.ifBlank { "Untitled" }, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = OiType.Label.copy(fontSize = 13.5.sp), color = c.text,
            )
            if (notebook.kind == NotebookKind.CANVAS) {
                Row(
                    Modifier.clip(RoundedCornerShape(6.dp)).background(c.primarySoft).padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    SymIcon(Sym.AllInclusive, size = 12.dp, tint = c.onPrimarySoft)
                    Text("Canvas", style = OiType.Caps.copy(fontSize = 10.5.sp, letterSpacing = 0.sp), color = c.onPrimarySoft)
                }
            } else {
                val count = pages?.let { if (it == 1) "1 page" else "$it pages" }
                val line = listOfNotNull(folder, count).joinToString(" · ")
                if (line.isNotEmpty()) Text(line, style = OiType.Meta.copy(fontSize = 11.5.sp), color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
