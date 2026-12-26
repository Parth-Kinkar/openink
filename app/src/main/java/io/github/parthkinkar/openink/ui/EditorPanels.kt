package io.github.parthkinkar.openink.ui

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.input.TextFieldValue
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.drawBehind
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

/**
 * A centred panel over the editor with a title and a close button (2.0 "Overlay / Panel Shell"):
 * `card` surface, 26 dp corners, `outline` border, header divider, `scrim` behind. In landscape it is
 * at most [maxWidth] wide and 40 dp from the top and bottom; in portrait it fills the width but
 * 35 dp at each side and is 70 dp from the top and bottom.
 */
@Composable
fun OverlayPanel(
    title: String,
    onClose: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
    maxWidth: androidx.compose.ui.unit.Dp = 900.dp,
    stylusPreviews: Boolean = false,
    content: @Composable () -> Unit,
) {
    BackHandler(onBack = onClose)
    val c = Oi.colors
    androidx.compose.foundation.layout.BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(c.scrim)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClose),
        contentAlignment = Alignment.Center,
    ) {
        val portrait = this.maxHeight > this.maxWidth
        val width = if (portrait) this.maxWidth - 70.dp else minOf(maxWidth, this.maxWidth - 80.dp)
        val vertical = if (portrait) 70.dp else 40.dp
        val shape = RoundedCornerShape(26.dp)
        Surface(
            shape = shape,
            color = c.card,
            contentColor = c.text,
            shadowElevation = 20.dp,
            border = androidx.compose.foundation.BorderStroke(1.dp, c.outline),
            modifier = Modifier
                .padding(vertical = vertical)
                .width(width)
                .fillMaxHeight()
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
        ) {
            Column {
                Row(
                    Modifier.fillMaxWidth().padding(start = 24.dp, end = 20.dp, top = 18.dp, bottom = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(title, style = OiType.DialogTitle, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    actions()
                    OiIconButton(Sym.Close, "Close", onClose, size = 40.dp, iconSize = 20.dp)
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(c.outline))
                if (stylusPreviews) StylusPreviewHost { content() } else content()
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
 * page before/after, duplicate, delete. A "New page" tile after the last page adds one at the end.
 * Press and hold a page, then drag, to move it. The header's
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

    val c = Oi.colors
    OverlayPanel(
        if (selecting) "${picked.size} selected" else "Pages (${pages.size})",
        onClose,
        stylusPreviews = true,
        actions = {
            HeaderPill(
                label = if (selecting) "Done" else "Select",
                sym = Sym.CheckCircle,
                active = selecting,
                outlined = false,
                onClick = { if (selecting) endSelecting() else selecting = true },
            )
            HeaderPill(
                label = "Bookmarked ($bookmarkCount)",
                sym = Sym.Bookmark,
                active = bookmarkedOnly,
                outlined = true,
                onClick = { bookmarkedOnly = !bookmarkedOnly },
            )
        },
    ) {
      // Registered after the panel's own Back handler, so Back leaves select mode first.
      BackHandler(enabled = selecting, onBack = ::endSelecting)
      Column(Modifier.fillMaxSize()) {
        if (canDrag || selecting) {
            Text(
                if (selecting) "Tap pages to select them" else "Press and hold a page, then drag to move it",
                style = OiType.Meta,
                color = c.textMuted,
                modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 12.dp),
            )
        }
        if (bookmarkedOnly && shown.isEmpty()) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 30.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(Modifier.size(56.dp).clip(CircleShape).background(c.field), contentAlignment = Alignment.Center) {
                    SymIcon(Sym.Bookmark, size = 24.dp, tint = c.textMuted)
                }
                Text("No bookmarked pages yet", style = OiType.DialogTitle.copy(fontSize = 17.sp), color = c.text)
                Text("Tap the bookmark on a page to add one.", style = OiType.Body.copy(fontSize = 13.5.sp), color = c.textMuted)
            }
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(170.dp),
            state = gridState,
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 14.dp, bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            items(shown, key = { it.id }) { page ->
                val number = numbers[page.id] ?: 0
                val dragging = page.id == dragId
                val thumbnail by produceState<ImageBitmap?>(null, page.id) {
                    val job = canvas.pageThumbnailJob(page.id) ?: return@produceState
                    value = withContext(thumbnailThread) { job(thumbnailRenderer, 300).asImageBitmap() }
                }
                val isPicked = page.id in picked
                val isCurrent = page.id == currentId
                // Outline: the picked pages in select mode, otherwise the page in view.
                val selected = if (selecting) isPicked else isCurrent
                Box(
                    Modifier
                        .then(if (dragging) Modifier else Modifier.animateItem())
                        .zIndex(if (dragging) 1f else 0f),
                ) {
                    // Where the dragged page will land: a dashed slot left in its place in the grid.
                    if (dragging) DashedTile(Modifier.fillMaxWidth().aspectRatio(CoverRatio), fill = c.primarySoft, stroke = c.primary, width = 2.dp)
                    Column(
                        Modifier
                            .graphicsLayer {
                                if (!dragging) return@graphicsLayer
                                val info = gridState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == page.id } ?: return@graphicsLayer
                                translationX = pointer.x - grab.x - info.offset.x
                                translationY = pointer.y - grab.y - info.offset.y
                                scaleX = 1.04f
                                scaleY = 1.04f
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
                            },
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val coverShape = RoundedCornerShape(16.dp)
                        val ring = selected || dragging
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .aspectRatio(CoverRatio)
                                .then(if (dragging) Modifier.shadow(24.dp, coverShape) else Modifier)
                                .clip(coverShape)
                                .background(c.desk)
                                .border(if (ring) 2.5.dp else 1.dp, if (ring) c.primary else c.outline, coverShape)
                                .stylusPreview("Page $number", enabled = !selecting && dragId == null && confirmDelete == null) {
                                    val job = canvas.pageThumbnailJob(page.id) ?: return@stylusPreview null
                                    val width = hoverPreviewWidth(page.style.width, page.style.height)
                                    if (width == 0) return@stylusPreview null
                                    withContext(thumbnailThread) {
                                        job(thumbnailRenderer, width).asImageBitmap()
                                    }
                                }
                                .clickable(enabled = dragId == null) {
                                    if (selecting) {
                                        picked = if (isPicked) picked - page.id else picked + page.id
                                    } else {
                                        canvas.goToPage(number - 1)
                                        onClose()
                                    }
                                },
                        ) {
                            // Each page keeps its own shape (portrait, landscape, slides…) inside the cover.
                            Box(Modifier.fillMaxSize().padding(11.dp), contentAlignment = Alignment.Center) {
                                Box(
                                    Modifier
                                        .aspectRatio(page.style.width / page.style.height)
                                        .shadow(3.dp, RoundedCornerShape(4.dp))
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(Color(page.style.paperArgb)),
                                ) {
                                    thumbnail?.let { Image(it, contentDescription = "Page $number", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize()) }
                                }
                            }
                            BookmarkButton(
                                bookmarked = page.bookmarked,
                                onClick = {
                                    canvas.setBookmarked(pages.indexOfFirst { it.id == page.id }, !page.bookmarked)
                                    refresh()
                                },
                                modifier = Modifier.align(Alignment.TopEnd),
                            )
                            when {
                                dragging -> MovingChip(number, Modifier.align(Alignment.TopStart).padding(10.dp))
                                selecting -> OiTick(isPicked, Modifier.align(Alignment.TopStart).padding(10.dp))
                            }
                        }
                        // Footer: page number (and "Current"), centred; the ⋮ menu on the right.
                        Row(Modifier.fillMaxWidth().height(28.dp), verticalAlignment = Alignment.CenterVertically) {
                            Spacer(Modifier.width(28.dp))
                            Row(
                                Modifier.weight(1f),
                                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "$number",
                                    style = OiType.Button.copy(fontSize = 13.5.sp, fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.SemiBold),
                                    color = if (isCurrent) c.primary else c.text,
                                )
                                if (isCurrent) {
                                    Box(
                                        Modifier.height(20.dp).clip(RoundedCornerShape(10.dp)).background(c.primarySoft).padding(horizontal = 8.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text("Current", style = OiType.Button.copy(fontSize = 11.sp), color = c.onPrimarySoft)
                                    }
                                }
                            }
                            if (editable && !selecting && !dragging) {
                                PageActionsMenu(
                                    number = number,
                                    canDelete = pages.size > 1,
                                    onInsertBefore = { canvas.insertPage(number - 1); refresh() },
                                    onInsertAfter = { canvas.insertPage(number); refresh() },
                                    onDuplicate = { canvas.duplicatePage(number - 1); refresh() },
                                    onDelete = { confirmDelete = page },
                                )
                            } else {
                                Spacer(Modifier.width(28.dp))
                            }
                        }
                    }
                }
            }
            // "New page" after the last page (not while filtering, selecting or in view-only).
            if (canDrag && dragId == null) {
                item(key = "new-page") {
                    Box(
                        Modifier
                            .animateItem()
                            .fillMaxWidth()
                            .aspectRatio(CoverRatio)
                            .clip(RoundedCornerShape(16.dp))
                            .clickable {
                                canvas.insertPage(pages.size)
                                refresh()
                                gridState.requestScrollToItem(pages.size)
                            },
                    ) {
                        DashedTile(Modifier.matchParentSize(), fill = c.bg, stroke = c.outline, width = 1.5.dp)
                        Column(
                            Modifier.align(Alignment.Center),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(Modifier.size(44.dp).clip(CircleShape).background(c.primarySoft), contentAlignment = Alignment.Center) {
                                SymIcon(Sym.Add, size = 24.dp, tint = c.onPrimarySoft)
                            }
                            Text("New page", style = OiType.Button.copy(fontSize = 13.5.sp), color = c.textMuted)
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
        PagesDeleteDialog(
            title = if (count == 1) "Delete 1 page?" else "Delete $count pages?",
            message = "The selected pages and everything on them will be deleted. You can undo this in the editor.",
            onDelete = {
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
        PagesDeleteDialog(
            title = "Delete page $number?",
            message = "Page $number and everything on it will be deleted. You can undo this in the editor.",
            onDelete = {
                canvas.deletePage(number - 1)
                confirmDelete = null
                refresh()
            },
            onDismiss = { confirmDelete = null },
        )
    }
}

/** Width : height of a page card's cover (198 × 236 in the design). */
private const val CoverRatio = 198f / 236f

/** Header pill of the page manager ("Select" / "Done", "Bookmarked (3)"): tinted with a ring when on. */
@Composable
private fun HeaderPill(label: String, sym: String, active: Boolean, outlined: Boolean, onClick: () -> Unit) {
    val c = Oi.colors
    val shape = RoundedCornerShape(18.dp)
    Row(
        Modifier
            .height(36.dp)
            .clip(shape)
            .background(if (active) c.primarySoft else if (outlined) Color.Transparent else c.field)
            .then(if (active) Modifier.border(1.dp, c.primary, shape) else if (outlined) Modifier.border(1.dp, c.outline, shape) else Modifier)
            .clickable(onClick = onClick)
            .padding(start = 12.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        SymIcon(sym, size = if (outlined) 17.dp else 18.dp, tint = if (active) c.onPrimarySoft else c.textMuted, filled = active)
        Text(
            label,
            style = if (outlined && !active) OiType.Label.copy(fontSize = 13.sp) else OiType.Button.copy(fontSize = if (outlined) 13.sp else 13.5.sp),
            color = if (active) c.onPrimarySoft else c.text,
            maxLines = 1,
        )
    }
}

/** A rounded tile with a dashed border: the drop slot while dragging, and the "New page" card. */
@Composable
private fun DashedTile(modifier: Modifier, fill: Color, stroke: Color, width: androidx.compose.ui.unit.Dp) {
    Box(
        modifier.drawBehind {
            val r = 16.dp.toPx()
            val w = width.toPx()
            drawRoundRect(fill, cornerRadius = androidx.compose.ui.geometry.CornerRadius(r))
            drawRoundRect(
                stroke,
                topLeft = Offset(w / 2, w / 2),
                size = androidx.compose.ui.geometry.Size(size.width - w, size.height - w),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(r - w / 2),
                style = androidx.compose.ui.graphics.drawscope.Stroke(
                    width = w,
                    pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx())),
                ),
            )
        },
    )
}

/** "Moving p. 6" on the lifted card while a page is dragged. */
@Composable
private fun MovingChip(number: Int, modifier: Modifier) {
    val c = Oi.colors
    Row(
        modifier.height(24.dp).clip(RoundedCornerShape(12.dp)).background(c.primary).padding(start = 7.dp, end = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        SymIcon(Sym.OpenWith, size = 14.dp, tint = c.onPrimary)
        Text("Moving p. $number", style = OiType.Button.copy(fontSize = 11.sp), color = c.onPrimary, maxLines = 1)
    }
}

/** A pill button of the select-mode bar (44 dp). */
@Composable
private fun BarPill(
    label: String,
    sym: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    background: Color = Oi.colors.field,
    tint: Color = Oi.colors.text,
    iconTint: Color = Oi.colors.textMuted,
    trailing: String? = null,
    padding: PaddingValues = PaddingValues(start = 16.dp, end = 18.dp),
) {
    val alpha = if (enabled) 1f else 0.4f
    OiPill(onClick, background = background, height = 44.dp, padding = padding, enabled = enabled) {
        SymIcon(sym, size = 20.dp, tint = iconTint.copy(alpha = alpha))
        Text(label, style = OiType.Button.copy(fontSize = 14.sp), color = tint.copy(alpha = alpha), maxLines = 1)
        if (trailing != null) SymIcon(trailing, size = 18.dp, tint = iconTint.copy(alpha = alpha), modifier = Modifier.padding(start = 0.dp))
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
    val c = Oi.colors
    Box(Modifier.fillMaxWidth().height(1.dp).background(c.outline))
    Row(
        Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 14.dp, bottom = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        BarPill(if (allPicked) "Select none" else "Select all", Sym.SelectAll, { onPickAll(!allPicked) })
        if (!editable) {
            // Move and Delete are hidden in view-only; say why, so they don't look missing.
            SymIcon(Sym.Visibility, size = 18.dp, tint = c.textMuted)
            Text(
                "View only: turn it off (eye button) to move or delete pages",
                style = OiType.Meta,
                color = c.textMuted,
                modifier = Modifier.weight(1f),
            )
        } else {
            Spacer(Modifier.weight(1f))
            var moveOpen by remember { mutableStateOf(false) }
            Box {
                BarPill("Move", Sym.DriveFileMove, { moveOpen = true }, enabled = count > 0, trailing = Sym.ExpandMore,
                    padding = PaddingValues(start = 16.dp, end = 14.dp))
                OiMenu(expanded = moveOpen, onDismiss = { moveOpen = false }, width = 216.dp) {
                    OiMenuLabel(if (count == 1) "Move 1 page" else "Move $count pages")
                    OiMenuItem("Move to start", Sym.VerticalAlignTop, { moveOpen = false; onMoveToStart() })
                    OiMenuItem("Move to end", Sym.VerticalAlignBottom, { moveOpen = false; onMoveToEnd() })
                    OiMenuItem("Move after page…", Sym.FormatListNumbered, { moveOpen = false; onMoveAfter() })
                }
            }
            BarPill("Delete", Sym.Delete, onDelete, enabled = canDelete, tint = c.danger, iconTint = c.danger)
        }
        BarPill("Export", Sym.IosShare, onExport, enabled = count > 0, background = c.primary, tint = c.onPrimary, iconTint = c.onPrimary,
            padding = PaddingValues(start = 18.dp, end = 22.dp))
    }
}

/** Confirms deleting pages: title, message, Cancel and a red Delete. */
@Composable
private fun PagesDeleteDialog(title: String, message: String, onDelete: () -> Unit, onDismiss: () -> Unit) {
    val c = Oi.colors
    OiDialog(onDismiss, width = 440.dp) {
        Text(title, style = OiType.DialogTitle, color = c.text)
        Text(message, style = OiType.Body.copy(lineHeight = OiType.Body.fontSize * 1.45f), color = c.textMuted)
        OiDialogActions {
            OiButton("Cancel", onDismiss, kind = OiButtonKind.Secondary)
            OiButton("Delete", onDelete, kind = OiButtonKind.Danger)
        }
    }
}

/** "Move after page…": asks for a page number (as numbered now); the picked pages go right after it. */
@Composable
private fun MoveAfterDialog(count: Int, pageCount: Int, onMove: (Int) -> Unit, onDismiss: () -> Unit) {
    val c = Oi.colors
    var value by remember { mutableStateOf(TextFieldValue("")) }
    val number = value.text.toIntOrNull()
    val valid = number != null && number in 1..pageCount
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    OiDialog(onDismiss, width = 440.dp) {
        OiDialogTitle(if (count == 1) "Move 1 page" else "Move $count pages", "Put them right after page:")
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OiTextField(
                value = value,
                onValueChange = { v -> value = v.copy(text = v.text.filter(Char::isDigit).take(5)) },
                focusRequester = focus,
                onDone = { if (valid) onMove(number!!) },
                error = value.text.isNotEmpty() && !valid,
                keyboardType = KeyboardType.Number,
            )
            Text("1 to $pageCount, as the pages are numbered now", style = OiType.Meta, color = c.textFaint)
        }
        OiDialogActions {
            OiButton("Cancel", onDismiss, kind = OiButtonKind.Secondary)
            OiButton("Move", { onMove(number!!) }, enabled = valid)
        }
    }
}

/** Bookmark in a cover's top-right corner: a dark disc with an outline, or a light disc with a red ribbon. */
@Composable
private fun BookmarkButton(bookmarked: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    // 44 dp touch target around the 30 dp disc, which sits 8 dp from the cover's corner.
    Box(modifier.size(46.dp).clip(CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Box(
            Modifier.size(30.dp).clip(CircleShape).background(if (bookmarked) Color.White.copy(alpha = 0.9f) else Color(0x8014151A)),
            contentAlignment = Alignment.Center,
        ) {
            SymIcon(
                Sym.Bookmark,
                size = if (bookmarked) 19.dp else 18.dp,
                tint = if (bookmarked) BookmarkRed else Color.White,
                filled = bookmarked,
                contentDescription = if (bookmarked) "Remove bookmark" else "Bookmark page",
            )
        }
    }
}

/** ⋮ button under a page thumbnail with the page's actions. */
@Composable
private fun PageActionsMenu(
    number: Int,
    canDelete: Boolean,
    onInsertBefore: () -> Unit,
    onInsertAfter: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        OiIconButton(Sym.MoreVert, "Page actions", { open = true }, size = 28.dp, iconSize = 19.dp, background = Color.Transparent)
        OiMenu(expanded = open, onDismiss = { open = false }, width = 216.dp) {
            OiMenuLabel("Page $number")
            OiMenuItem("Insert page before", Sym.VerticalAlignTop, { open = false; onInsertBefore() })
            OiMenuItem("Insert page after", Sym.VerticalAlignBottom, { open = false; onInsertAfter() })
            OiMenuItem("Duplicate", Sym.ContentCopy, { open = false; onDuplicate() })
            OiMenuDivider()
            OiMenuItem("Delete", Sym.Delete, { open = false; onDelete() }, danger = true, enabled = canDelete)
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
