package io.github.parthkinkar.openink.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.parthkinkar.openink.canvas.PagedCanvasView
import io.github.parthkinkar.openink.model.Page
import io.github.parthkinkar.openink.model.PageSource
import io.github.parthkinkar.openink.model.PageStyle
import io.github.parthkinkar.openink.model.PdfBackground
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class RailPage(val page: Page, val number: Int)

/** A bookmark does not change the picture. Style/PDF/source metadata and committed page edits do. */
private data class RailThumbnailStamp(
    val version: Long?,
    val style: PageStyle,
    val pdf: PdfBackground?,
    val source: PageSource?,
)

/** All calls run on the main thread; the existing serial renderer owns the actual bitmap work. */
private class RailThumbnailState {
    val gate = SlimPagesThumbnails()
    private var index: SlimPagesIndex? = null
    private var stamps: Map<String, RailThumbnailStamp> = emptyMap()

    fun sync(nextIndex: SlimPagesIndex, nextStamps: Map<String, RailThumbnailStamp>) {
        if (index === nextIndex && stamps === nextStamps) return
        val changed = nextStamps.keys.filterTo(mutableSetOf()) { nextStamps[it] != stamps[it] }
        gate.sync(nextIndex, changed)
        index = nextIndex
        stamps = nextStamps
    }
}

/** Prefetched LazyColumn compositions do not count as visible; require a measured intersection. */
private fun visibleRailPages(state: LazyListState): Set<String> {
    val layout = state.layoutInfo
    if (layout.viewportEndOffset <= layout.viewportStartOffset) return emptySet()
    return layout.visibleItemsInfo.mapNotNullTo(mutableSetOf()) { item ->
        if (item.size > 0 && item.offset < layout.viewportEndOffset
            && item.offset.toLong() + item.size > layout.viewportStartOffset) item.key as? String else null
    }
}

/** The pages whose whole card shows (or as much of it as fits), so following never stops at half a picture. */
private fun wholeRailPages(state: LazyListState): Set<String> {
    val layout = state.layoutInfo
    return layout.visibleItemsInfo.mapNotNullTo(mutableSetOf()) { item ->
        if (item.size > 0 && railOverhang(layout, item) == 0) item.key as? String else null
    }
}

/** How far to scroll until [item] shows whole: 0 when it does, or when it fills the bar anyway. */
private fun railOverhang(layout: LazyListLayoutInfo, item: LazyListItemInfo): Int {
    val top = item.offset - layout.viewportStartOffset
    val bottom = item.offset + item.size - layout.viewportEndOffset
    return when {
        top < 0 && bottom > 0 -> 0
        top < 0 -> maxOf(top, bottom)
        bottom > 0 -> minOf(bottom, top)
        else -> 0
    }
}

private data class RailFollowSample(
    val pageId: String?,
    val index: SlimPagesIndex,
    val visibleIds: Set<String>,
    val browsing: Boolean,
)

/**
 * The Pages bar: page pictures to jump with, a ⋮ menu for each page and "Add page" after the last.
 * The parent must give this its own allocated left-hand space, beside (not over) the
 * document viewport. The existing full manager is reached only through the top icon.
 * The parent can keep [listState] across toggles/full manager open-close and owns the
 * remembered open state and per-page [thumbnailVersions] from committed edits.
 */
@Composable
internal fun SlimPagesRail(
    canvas: PagedCanvasView,
    pages: List<Page>,
    currentPageId: String?,
    thumbnailVersions: Map<String, Long>,
    onGoToPage: (String) -> Unit,
    onOpenFullPages: () -> Unit,
    /** Off in view only: no "Add page", and nothing in the menus that changes pages. */
    editable: Boolean,
    onAddPage: () -> Unit,
    /** The ⋮ of page [Page] with its number (1-based), as large as given. */
    pageMenu: @Composable (Page, Int, Dp) -> Unit,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(initialFirstVisibleItemIndex = pages.indexOfFirst { it.id == currentPageId }.coerceAtLeast(0)),
    railWidth: Dp = 84.dp,
) {
    val c = Oi.colors
    val width = railWidth.coerceIn(PagesBarSize.NARROW.dp, PagesBarSize.WIDE.dp)
    val wide = PagesBarSize.isWide(width.value)
    val pictureWidth = PagesBarSize.picture(width.value).dp
    val pictureWidthPx = with(LocalDensity.current) { pictureWidth.roundToPx() }

    // A malformed duplicate ID must not create a duplicate lazy key or an ambiguous jump.
    val entries = remember(pages) {
        val sourceIndex = SlimPagesIndex(pages.map { it.id })
        pages.mapIndexedNotNull { i, page ->
            if (sourceIndex.indexOf(page.id) == i) RailPage(page, i + 1) else null
        }
    }
    val ids = remember(entries) { entries.map { it.page.id } }
    val index = remember(ids) { SlimPagesIndex(ids) }
    val stamps = remember(entries, thumbnailVersions) {
        entries.associate { (page) ->
            page.id to RailThumbnailStamp(thumbnailVersions[page.id], page.style, page.pdf, page.source)
        }
    }
    val thumbnailState = remember(canvas) { RailThumbnailState() }
    SideEffect { thumbnailState.sync(index, stamps) }

    val liveIndex by rememberUpdatedState(index)
    val livePageId by rememberUpdatedState(currentPageId)
    val liveStamps by rememberUpdatedState(stamps)
    val livePictureWidthPx by rememberUpdatedState(pictureWidthPx)
    val liveGoToPage by rememberUpdatedState(onGoToPage)
    val visibleIds by remember(listState) { derivedStateOf { visibleRailPages(listState) } }

    var pointerDown by remember(canvas, listState) { mutableStateOf(false) }
    var following by remember(canvas, listState) { mutableStateOf(false) }

    // Follow a real document page change only. A user's own rail press, drag or fling
    // cancels pending follow, never changes the document, and cannot produce snap-back.
    LaunchedEffect(canvas, listState) {
        val follow = SlimPagesFollow()
        var scrollJob: Job? = null
        snapshotFlow {
            RailFollowSample(
                livePageId,
                liveIndex,
                wholeRailPages(listState),
                pointerDown || (listState.isScrollInProgress && !following),
            )
        }.collect { sample ->
            if (sample.browsing) {
                scrollJob?.cancelAndJoin()
                scrollJob = null
                follow.observe(sample.pageId, sample.index, sample.visibleIds, true)
            } else if (follow.observe(sample.pageId, sample.index, sample.visibleIds, false) != null) {
                scrollJob?.cancelAndJoin()
                following = true
                scrollJob = launch {
                    try {
                        // Re-resolve against the live IDs if structure changed while waiting.
                        val pageId = sample.pageId ?: return@launch
                        val target = liveIndex.indexOf(pageId)
                        if (!pointerDown && target != null && livePageId == pageId) {
                            val layout = listState.layoutInfo
                            val item = layout.visibleItemsInfo.firstOrNull { it.key == pageId }
                            if (item == null) listState.scrollToItem(target)
                            else listState.animateScrollBy(railOverhang(layout, item).toFloat())
                        }
                    } finally {
                        following = false
                    }
                }
            }
        }
    }

    Column(
        modifier
            .width(width)
            .fillMaxHeight()
            .clipToBounds()
            .background(c.sidebar)
            .drawBehind {
                val edge = 0.5.dp.toPx()
                drawLine(c.outline, Offset(size.width - edge, 0f), Offset(size.width - edge, size.height), 1.dp.toPx())
            }
            // The entire rail, including blank gutters, participates in Compose hit
            // testing. It occupies its own sibling bounds, so no page ink is behind
            // it. Do not intercept down/move from LazyColumn or the card/buttons:
            // those children keep normal finger and stylus scrolling/taps.
            .pointerInput(canvas, listState) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    pointerDown = true
                    try {
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Final)
                            // Children have already received Main; consume any otherwise
                            // unhandled release in the rail/gutter, not the scroll motion.
                            event.changes.forEach { change ->
                                if (!change.pressed && change.previousPressed && !change.isConsumed) change.consume()
                            }
                        } while (event.changes.any { it.pressed })
                    } finally {
                        pointerDown = false
                    }
                }
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            Modifier.fillMaxWidth().height(50.dp).padding(start = if (wide) 14.dp else 0.dp, end = if (wide) 6.dp else 0.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = if (wide) Arrangement.SpaceBetween else Arrangement.Center,
        ) {
            if (wide) Text(
                "${(index.indexOf(currentPageId) ?: 0) + 1} / ${entries.size}",
                style = OiType.Button.copy(fontSize = 14.sp), color = c.primary, maxLines = 1,
            )
            OiIconButton(Sym.GridView, "All pages", onOpenFullPages, size = 40.dp, iconSize = 19.dp)
        }
        Spacer(Modifier.fillMaxWidth().height(1.dp).background(c.outline))

        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            state = listState,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            items(entries, key = { it.page.id }) { entry ->
                val page = entry.page
                val stamp = stamps.getValue(page.id)
                val renderWidth = SlimPagesThumbnails.boundedWidth(
                    pictureWidthPx, page.style.width, page.style.height,
                )
                val visible = page.id in visibleIds
                var thumbnail by remember(canvas, page.id, renderWidth) { mutableStateOf<ImageBitmap?>(null) }

                // Do not let LazyColumn's prefetch composition start a renderer job.
                // Delay rapid navigation; leaving/changing this card cancels the effect.
                LaunchedEffect(canvas, page.id, stamp, renderWidth, visible) {
                    if (!visible || renderWidth == null) {
                        thumbnail = null
                        return@LaunchedEffect
                    }
                    // Its first picture comes at once; while writing, it waits for a pause.
                    delay(if (thumbnail == null) 80 else 600)
                    if (liveStamps[page.id] != stamp || livePictureWidthPx != pictureWidthPx) return@LaunchedEffect
                    thumbnailState.sync(liveIndex, liveStamps)
                    val key = thumbnailState.gate.request(
                        page.id, visibleRailPages(listState), renderWidth,
                    ) ?: return@LaunchedEffect
                    // Native page snapshot is taken on main; only bitmap rendering is
                    // dispatched, using the existing full-manager serial renderer.
                    val job = canvas.pageThumbnailJob(page.id)
                    if (job == null) {
                        thumbnail = null
                        return@LaunchedEffect
                    }
                    val result = try {
                        withContext(thumbnailThread) {
                            job(thumbnailRenderer, renderWidth).asImageBitmap()
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: RuntimeException) {
                        null
                    }
                    val now = liveStamps[page.id] ?: return@LaunchedEffect
                    val nowWidth = SlimPagesThumbnails.boundedWidth(
                        livePictureWidthPx, now.style.width, now.style.height,
                    ) ?: return@LaunchedEffect
                    thumbnailState.sync(liveIndex, liveStamps)
                    // A synchronous native render may have finished after cancellation
                    // or a newer edit/resize/reorder; publish only an accepted live key.
                    if (now == stamp && thumbnailState.gate.accepts(
                            key, visibleRailPages(listState), nowWidth,
                        )) thumbnail = result
                }

                SlimRailCard(
                    entry, current = currentPageId == page.id,
                    thumbnail = thumbnail,
                    pictureWidth = pictureWidth,
                    wide = wide,
                    menu = if (PagesBarSize.hasMenu(width.value)) ({ size -> pageMenu(page, entry.number, size) }) else null,
                    previewEnabled = visible && !listState.isScrollInProgress,
                    previewContentKey = Triple(canvas, stamp, entry.number),
                    loadPreview = preview@{
                        if (liveStamps[page.id] != stamp || page.id !in visibleRailPages(listState)) return@preview null
                        val width = hoverPreviewWidth(page.style.width, page.style.height)
                        if (width == 0) return@preview null
                        val job = canvas.pageThumbnailJob(page.id) ?: return@preview null
                        val image = withContext(thumbnailThread) { job(thumbnailRenderer, width).asImageBitmap() }
                        image.takeIf { liveStamps[page.id] == stamp && page.id in visibleRailPages(listState) && !listState.isScrollInProgress }
                    },
                    onClick = {
                        if (liveIndex.contains(page.id)) liveGoToPage(page.id)
                    },
                )
            }
            // Not a page id, so it never counts as a visible page.
            if (editable) item(key = 0) { AddPageButton(wide, onAddPage) }
        }
    }
}

@Composable
private fun AddPageButton(wide: Boolean, onClick: () -> Unit) {
    val c = Oi.colors
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClickLabel = "Add page", onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = "Add page" }
            .padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(28.dp).background(c.primary, CircleShape), contentAlignment = Alignment.Center) {
            SymIcon(Sym.Add, size = 19.dp, tint = c.onPrimary)
        }
        if (wide) Text("Add page", style = OiType.Button.copy(fontSize = 13.sp), color = c.primary, maxLines = 1)
    }
}

@Composable
private fun SlimRailCard(
    entry: RailPage,
    current: Boolean,
    thumbnail: ImageBitmap?,
    pictureWidth: Dp,
    wide: Boolean,
    menu: (@Composable (Dp) -> Unit)?,
    previewEnabled: Boolean,
    previewContentKey: Any,
    loadPreview: suspend () -> ImageBitmap?,
    onClick: () -> Unit,
) {
    val c = Oi.colors
    val page = entry.page
    val shape = RoundedCornerShape(if (wide) 12.dp else 7.dp)
    val nominalHeight = pictureWidth * 1.42f
    val ratio = (page.style.width / page.style.height)
        .takeIf { it.isFinite() && it > 0f } ?: 0.707f
    val paperWidth = if (ratio >= 1f / 1.42f) pictureWidth else nominalHeight * ratio
    val paperHeight = if (ratio >= 1f / 1.42f) pictureWidth / ratio else nominalHeight
    Column(
        Modifier.fillMaxWidth()
            .clip(shape)
            .background(if (current) c.primarySoft else Color.Transparent)
            .border(if (current) 1.5.dp else 1.dp, if (current) c.primary else Color.Transparent, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {
                contentDescription = "Page ${entry.number}"
                selected = current
                // A read-only ribbon, never a separate interactive bookmark toggle.
                if (page.bookmarked) stateDescription = "Bookmarked"
            }
            .padding(vertical = 4.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            // Large pictures of slides would leave a lot of empty room in an upright frame.
            Modifier.width(pictureWidth).height(if (wide) paperHeight else nominalHeight)
                .stylusPreview("Page ${entry.number}", enabled = previewEnabled,
                    railFingerHold = true, contentKey = previewContentKey, load = loadPreview),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.width(paperWidth).height(paperHeight)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color(page.style.paperArgb))
                    .border(0.5.dp, c.outline, RoundedCornerShape(2.dp)),
            ) {
                thumbnail?.let {
                    Image(it, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                }
                if (page.bookmarked) {
                    Canvas(Modifier.align(Alignment.TopEnd).size(width = if (wide) 14.dp else 9.dp, height = if (wide) 21.dp else 14.dp)) {
                        val ribbon = Path().apply {
                            moveTo(0f, 0f)
                            lineTo(size.width, 0f)
                            lineTo(size.width, size.height)
                            lineTo(size.width / 2f, size.height * .73f)
                            lineTo(0f, size.height)
                            close()
                        }
                        drawPath(ribbon, BookmarkRed)
                    }
                }
            }
        }
        val number: @Composable (Modifier) -> Unit = { m -> Text(
            "${entry.number}",
            m,
            style = OiType.Button.copy(
                fontSize = 11.5.sp,
                fontWeight = if (current) FontWeight.Bold else FontWeight.Medium,
            ),
            color = if (current) c.primary else c.textMuted,
            maxLines = 1,
        ) }
        if (menu == null) number(Modifier.padding(top = 4.dp))
        else Row(
            Modifier.width(pictureWidth).height(if (wide) 36.dp else 28.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            number(Modifier.padding(start = if (wide) 6.dp else 2.dp))
            menu(if (wide) 36.dp else 26.dp)
        }
    }
}
