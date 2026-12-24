package io.github.parthkinkar.openink.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/** Full-bleed Graph page in the Library (FigCraft page "Graph"). */
@Composable
internal fun GraphPage(
    wide: Boolean,
    pad: Dp,
    state: GraphUiState,
    actions: GraphActions,
    folderOptions: List<Pair<String?, String>>,
    onOpenSettingsHandwriting: () -> Unit,
    onOpenSettingsAi: () -> Unit,
    onOpenNewNotebook: () -> Unit,
    /** A new number shows the whole graph again (first shown, focus or scope changed). */
    fitKey: Int = 0,
    thumbnail: @Composable (notebookId: String) -> androidx.compose.ui.graphics.ImageBitmap? = { null },
) {
    val c = Oi.colors
    var filtersOpen by remember { mutableStateOf(false) }
    var showUnconnected by remember { mutableStateOf(false) }
    var showHidden by remember { mutableStateOf(false) }
    var showFindTopics by remember { mutableStateOf(false) }
    var termMenuDot by remember { mutableStateOf<GraphDotUi?>(null) }

    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    // The free part of the screen: under the controls at the top, above the zoom bar.
    var headerHeight by remember { mutableStateOf(0) }
    val density = LocalDensity.current
    val footerHeight = with(density) { 84.dp.toPx() }
    val fitMargin = with(density) { 80.dp.toPx() }
    // A small graph has room for every name, even when it's zoomed out.
    val small = state.dots.size <= 40

    fun zoomLevelFor(z: Float): GraphZoomLevel = when {
        z < (if (small) 0.25f else 0.65f) -> GraphZoomLevel.FAR
        z >= (if (small) 0.3f else 1.4f) -> GraphZoomLevel.CLOSE
        else -> GraphZoomLevel.MEDIUM
    }

    fun zoomToFit() {
        if (state.dots.isEmpty() || canvasSize.width == 0 || canvasSize.height == 0) {
            zoom = 1f; pan = Offset.Zero; return
        }
        val minX = state.dots.minOf { it.x }
        val maxX = state.dots.maxOf { it.x }
        val minY = state.dots.minOf { it.y }
        val maxY = state.dots.maxOf { it.y }
        val spanW = (maxX - minX).coerceAtLeast(160f)
        val spanH = (maxY - minY).coerceAtLeast(160f)
        val freeW = (canvasSize.width - 2 * fitMargin).coerceAtLeast(fitMargin)
        val freeH = (canvasSize.height - headerHeight - footerHeight - fitMargin).coerceAtLeast(fitMargin)
        val fitScale = minOf(freeW / spanW, freeH / spanH).coerceIn(MIN_ZOOM, 1.2f)
        val cx = (minX + maxX) / 2f
        val cy = (minY + maxY) / 2f
        zoom = fitScale
        pan = Offset(canvasSize.width / 2f - cx * fitScale, headerHeight + fitMargin / 2 + freeH / 2 - cy * fitScale)
    }

    /** The zoom buttons: around the middle of the screen. */
    fun zoomBy(factor: Float) {
        val to = (zoom * factor).coerceIn(MIN_ZOOM, 3.0f)
        val centre = Offset(canvasSize.width / 2f, canvasSize.height / 2f)
        pan = centre - (centre - pan) * (to / zoom)
        zoom = to
    }

    // Waits for the dots and the size of the screen, then fits once per key.
    var fitted by remember { mutableStateOf(0) }
    val canFit = state.dots.isNotEmpty() && canvasSize.width > 0 && headerHeight > 0
    androidx.compose.runtime.LaunchedEffect(fitKey, canFit) {
        if (canFit && fitted != fitKey) { fitted = fitKey; zoomToFit() }
    }

    // Searching brings the first match into view, high enough to clear the keyboard.
    androidx.compose.runtime.LaunchedEffect(state.searchQuery) {
        val q = state.searchQuery.trim()
        if (q.length < 2) return@LaunchedEffect
        kotlinx.coroutines.delay(350)
        val hit = state.dots.filter { it.label.contains(q, true) }.minByOrNull { if (it.label.startsWith(q, true)) 0 else 1 } ?: return@LaunchedEffect
        pan = Offset(canvasSize.width / 2f - hit.x * zoom, headerHeight + canvasSize.height * 0.14f - hit.y * zoom)
    }

    Box(Modifier.fillMaxSize().background(c.bg).clipToBounds()) {
        // ---- Interactive Canvas -------------------------------------------------------
        if (state.availability == GraphAvailability.READY) {
            GraphCanvas(
                dots = state.dots,
                lines = state.lines,
                selectedDotId = state.selectedDotId,
                selectedLine = state.selectedLine,
                zoom = zoom,
                pan = { pan },
                zoomLevel = zoomLevelFor(zoom),
                searchQuery = state.searchQuery,
                onSizeChanged = { canvasSize = it },
                onTransform = { zDelta, panDelta, centre ->
                    // Zooms around the fingers: the point between them stays under them.
                    val to = (zoom * zDelta).coerceIn(MIN_ZOOM, 3.0f)
                    pan = centre - (centre - pan) * (to / zoom) + panDelta
                    zoom = to
                },
                onSelectDot = { actions.onSelectDot(it) },
                onLongPressDot = { dot ->
                    if (dot.kind == GraphNodeKind.KEY_TERM) termMenuDot = dot else actions.onSelectDot(dot.id)
                },
                onSelectLine = { actions.onSelectLine(it) },
                onDragDot = actions.onDragDot,
            )
        } else {
            GraphEmptyStateOverlay(
                availability = state.availability,
                onResetFilters = actions.onResetFilters,
                onOpenNewNotebook = onOpenNewNotebook,
                modifier = Modifier.align(Alignment.Center),
            )
        }

        // ---- Top floating controls & optional Focus pill / Legend ---------------------
        Column(
            Modifier.align(Alignment.TopStart).fillMaxWidth().onSizeChanged { headerHeight = it.height }.padding(start = pad, end = pad, top = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            GraphTopControls(
                wide = wide,
                searchQuery = state.searchQuery,
                onSearchQuery = actions.onSearchQuery,
                filters = state.filters,
                filtersOpen = filtersOpen,
                onToggleFilters = { filtersOpen = !filtersOpen },
                unconnectedCount = state.unconnectedNotes.size,
                onOpenUnconnected = { showUnconnected = true },
                hiddenCount = state.hiddenTerms.size,
                onOpenHidden = { showHidden = true },
                aiTopicsEnabled = state.aiTopics.enabled,
                onOpenFindTopics = { showFindTopics = true },
            )

            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (state.focusNotebookId != null) {
                    FocusModePill(
                        title = state.focusNotebookTitle ?: "Notebook",
                        steps = state.focusSteps,
                        onSteps = actions.onFocusSteps,
                        onExit = actions.onExitFocus,
                    )
                } else if (state.availability == GraphAvailability.READY) {
                    GraphLegendPill(showAiTopics = state.aiTopics.enabled, showFolders = state.filters.showFolders)
                }

                state.indexingProgress?.let { (done, total) ->
                    IndexingStatusPill(done = done, total = total)
                }
            }

            if (state.recognitionOff && state.availability == GraphAvailability.READY && !GraphMemory.noticeClosed) {
                RecognitionOffStrip(onOpenSettingsHandwriting) { GraphMemory.noticeClosed = true }
            }
        }

        // ---- Filters Popover ----------------------------------------------------------
        if (filtersOpen) {
            // A tap outside closes the card.
            Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { filtersOpen = false } })
            Box(
                Modifier
                    .align(Alignment.TopStart)
                    .padding(start = pad + if (wide) 220.dp else 0.dp, top = if (wide) 70.dp else 118.dp),
            ) {
                GraphFiltersPopover(
                    filters = state.filters,
                    aiTopicsEnabled = state.aiTopics.enabled,
                    folderOptions = folderOptions,
                    onFilterChange = actions.onFilterChange,
                    onDismiss = { filtersOpen = false },
                )
            }
        }

        // ---- Long-press term menu -----------------------------------------------------
        termMenuDot?.let { dot ->
            LinkPopoverPlacement(dot.x * zoom + pan.x, dot.y * zoom + pan.y, onDismiss = { termMenuDot = null }) {
                TermContextMenuCard(
                    term = dot.label,
                    onMakeTag = { actions.onMakeTermTag(dot.id); termMenuDot = null },
                    onHide = { actions.onHideTerm(dot.id); termMenuDot = null },
                    onFocus = { actions.onSelectDot(dot.id); termMenuDot = null },
                    onDismiss = { termMenuDot = null },
                )
            }
        }

        // ---- Tapped Line Popover ------------------------------------------------------
        state.selectedLine?.let { line ->
            TappedLinePopoverCard(
                line = line,
                onOpenNotebook = actions.onOpenNotebook,
                onClose = { actions.onSelectLine(null) },
                modifier = Modifier
                    .align(if (wide) Alignment.BottomCenter else Alignment.Center)
                    .padding(bottom = if (wide) 24.dp else 0.dp),
            )
        }

        // ---- Zoom Controls Pill -------------------------------------------------------
        val zoomAtBottom = wide || (state.selectedNotebook == null && state.selectedTerm == null)
        if (state.availability == GraphAvailability.READY) {
            ZoomBarPill(
                zoomPercent = (zoom * 100).roundToInt(),
                level = zoomLevelFor(zoom),
                onFit = ::zoomToFit,
                onZoomOut = { zoomBy(0.8f) },
                onZoomIn = { zoomBy(1.25f) },
                modifier = Modifier
                    .align(if (zoomAtBottom) Alignment.BottomStart else Alignment.BottomStart)
                    .padding(start = pad, bottom = if (wide) 24.dp else if (state.selectedNotebook == null && state.selectedTerm == null) 24.dp else 430.dp),
            )
        }

        // ---- Selected Notebook / Key Term / Tag Detail Sheet --------------------------
        state.selectedNotebook?.let { nb ->
            SelectedNotebookSheet(
                notebook = nb,
                thumbnail = thumbnail(nb.notebookId),
                wide = wide,
                onOpen = { actions.onOpenNotebook(nb.notebookId, null) },
                onOpenLink = { nid, page -> actions.onOpenNotebook(nid, page) },
                onFocus = { actions.onFocusNotebook(nb.notebookId) },
                onAcceptTopic = { topicId -> actions.onAcceptTopic(nb.notebookId, topicId) },
                onRejectTopic = { topicId -> actions.onRejectTopic(nb.notebookId, topicId) },
                onAcceptAll = { actions.onAcceptAllTopics(nb.notebookId) },
                onClose = { actions.onSelectDot(null) },
                modifier = Modifier
                    .align(if (wide) Alignment.BottomEnd else Alignment.BottomCenter)
                    .padding(
                        end = if (wide) pad else 16.dp,
                        start = if (wide) 0.dp else 16.dp,
                        bottom = if (wide) 20.dp else 16.dp,
                        top = if (wide) 76.dp else 0.dp,
                    ),
            )
        } ?: state.selectedTerm?.let { term ->
            SelectedTermOrTagSheet(
                term = term,
                wide = wide,
                onOpenMatch = { m -> actions.onOpenNotebook(m.notebookId, m.firstPage) },
                onMakeTag = { actions.onMakeTermTag(term.nodeId) },
                onHide = { actions.onHideTerm(term.nodeId) },
                onClose = { actions.onSelectDot(null) },
                modifier = Modifier
                    .align(if (wide) Alignment.BottomEnd else Alignment.BottomCenter)
                    .padding(
                        end = if (wide) pad else 16.dp,
                        start = if (wide) 0.dp else 16.dp,
                        bottom = if (wide) 20.dp else 16.dp,
                        top = if (wide) 76.dp else 0.dp,
                    ),
            )
        }
    }

    // ---- Modal Dialogs / Sheets -------------------------------------------------------
    if (showUnconnected) {
        UnconnectedNotesDialog(
            notes = state.unconnectedNotes,
            onAddTag = { showUnconnected = false; actions.onAddTagToUnconnected(it) },
            onLinkTo = { showUnconnected = false; actions.onLinkFromUnconnected(it) },
            onDismiss = { showUnconnected = false },
        )
    }
    if (showHidden) {
        HiddenTermsDialog(
            terms = state.hiddenTerms,
            onShowAgain = actions.onShowHiddenTerm,
            onDismiss = { showHidden = false },
        )
    }
    if (showFindTopics) {
        FindOrReviewTopicsDialog(
            run = state.aiTopics,
            folderOptions = folderOptions,
            onConfigChange = actions.onFindTopicsConfigChange,
            onStart = actions.onStartFindTopics,
            onCancelRun = actions.onCancelFindTopics,
            onAcceptTopic = actions.onAcceptTopic,
            onRejectTopic = actions.onRejectTopic,
            onAcceptAll = actions.onAcceptAllTopics,
            onOpenAiSettings = { showFindTopics = false; onOpenSettingsAi() },
            onDismiss = { showFindTopics = false },
        )
    }
}

/**
 * Core Graph canvas composable taking a list of [dots] (`id`, `label`, `kind`, `colorArgb`,
 * `size`, `x`, `y`) and [lines] (`from`, `to`, `kind`, `strength`) and supporting pinch zoom,
 * background pan, individual dot drag, dot tap, long-press key term, and line tap.
 */
@Composable
internal fun GraphCanvas(
    dots: List<GraphDotUi>,
    lines: List<GraphLineUi>,
    selectedDotId: String?,
    selectedLine: GraphLineUi?,
    zoom: Float,
    /** Read while drawing, so panning doesn't rebuild every dot. */
    pan: () -> Offset,
    zoomLevel: GraphZoomLevel,
    searchQuery: String,
    onSizeChanged: (IntSize) -> Unit,
    onTransform: (zoomChange: Float, panChange: Offset, centre: Offset) -> Unit,
    onSelectDot: (String?) -> Unit,
    onLongPressDot: (GraphDotUi) -> Unit,
    onSelectLine: (GraphLineUi?) -> Unit,
    onDragDot: (id: String, dx: Float, dy: Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = Oi.colors
    val density = LocalDensity.current
    val dotMap = remember(dots) { dots.associateBy { it.id } }

    // Highlighted neighbourhood when a dot or line is active.
    val neighbourIds = remember(selectedDotId, selectedLine, lines) {
        when {
            selectedDotId != null -> buildSet {
                add(selectedDotId)
                lines.forEach { l ->
                    if (l.from == selectedDotId) add(l.to)
                    if (l.to == selectedDotId) add(l.from)
                }
            }
            selectedLine != null -> setOf(selectedLine.from, selectedLine.to)
            else -> null
        }
    }

    // One handler for every gesture, reading the latest values, so a gesture isn't cut off when the
    // graph changes under the fingers.
    val nowDots by rememberUpdatedState(dots)
    val nowLines by rememberUpdatedState(lines)
    val nowZoom by rememberUpdatedState(zoom)
    val nowPan by rememberUpdatedState(pan)
    val transform by rememberUpdatedState(onTransform)
    val selectDot by rememberUpdatedState(onSelectDot)
    val selectLine by rememberUpdatedState(onSelectLine)
    val longPressDot by rememberUpdatedState(onLongPressDot)
    val dragDot by rememberUpdatedState(onDragDot)

    fun onScreen(d: GraphDotUi) = Offset(d.x, d.y) * nowZoom + nowPan()
    /** The nearest dot a finger at [pos] means (at least 24 dp around its middle). */
    fun dotAt(pos: Offset): GraphDotUi? = nowDots
        .map { it to (onScreen(it) - pos).getDistance() }
        .filter { (d, far) -> far <= maxOf(24f, dotHeight(d, false, nowZoom).value / 2 + 6f) * density.density }
        .minByOrNull { it.second }?.first

    fun lineAt(pos: Offset): GraphLineUi? {
        val byId = nowDots.associateBy { it.id }
        return nowLines.mapNotNull { l ->
            val a = onScreen(byId[l.from] ?: return@mapNotNull null)
            val b = onScreen(byId[l.to] ?: return@mapNotNull null)
            l to pointToSegmentDist(pos.x, pos.y, a.x, a.y, b.x, b.y)
        }.filter { it.second <= 14f * density.density }.minByOrNull { it.second }?.first
    }

    Box(
        modifier
            .fillMaxSize()
            .onSizeChanged(onSizeChanged)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val dot = dotAt(down.position)
                    val slop = viewConfiguration.touchSlop
                    var moved = false
                    var several = false
                    var held = false
                    val deadline = down.uptimeMillis + viewConfiguration.longPressTimeoutMillis
                    var last = down.uptimeMillis
                    while (true) {
                        val event = if (!moved && !several && !held) withTimeoutOrNull((deadline - last).coerceAtLeast(1)) { awaitPointerEvent() } else awaitPointerEvent()
                        if (event == null) {
                            held = true
                            if (dot != null) longPressDot(dot)
                            continue
                        }
                        last = event.changes.maxOf { it.uptimeMillis }
                        val pressed = event.changes.count { it.pressed }
                        if (pressed == 0) {
                            if (!moved && !several && !held) {
                                val line = if (dot == null) lineAt(down.position) else null
                                when {
                                    dot != null -> selectDot(dot.id)
                                    line != null -> selectLine(line)
                                    else -> selectDot(null)
                                }
                            }
                            break
                        }
                        if (held) { event.changes.forEach { it.consume() }; continue }
                        if (pressed > 1) several = true
                        val by = event.calculatePan()
                        if (several) transform(event.calculateZoom(), by, event.calculateCentroid(useCurrent = false).takeIf { it != Offset.Unspecified } ?: down.position)
                        else {
                            val change = event.changes.first()
                            if (!moved && (change.position - down.position).getDistance() > slop) {
                                moved = true
                                // Catch up with the finger, which went this far before it counted.
                                val start = change.position - down.position
                                if (dot != null) dragDot(dot.id, start.x / nowZoom, start.y / nowZoom) else transform(1f, start, change.position)
                            } else if (moved) {
                                if (dot != null) dragDot(dot.id, by.x / nowZoom, by.y / nowZoom) else transform(1f, by, change.position)
                            }
                        }
                        event.changes.forEach { it.consume() }
                    }
                }
            },
    ) {
        val green = aiGreen()
        val tagDotOrange = Color(0xFFFF9F43)
        val dotDash = remember(density) { with(density) { PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 5.dp.toPx())) } }
        val topicDash = remember(density) { with(density) { PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 5.dp.toPx())) } }
        val folderDash = remember(density) { with(density) { PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 4.dp.toPx())) } }

        Canvas(Modifier.fillMaxSize()) {
            val pan = pan()
            lines.forEach { l ->
                val from = dotMap[l.from] ?: return@forEach
                val to = dotMap[l.to] ?: return@forEach
                val p1 = Offset(from.x * zoom + pan.x, from.y * zoom + pan.y)
                val p2 = Offset(to.x * zoom + pan.x, to.y * zoom + pan.y)
                val isLineSelected = selectedLine == l
                val highlighted = isLineSelected || (neighbourIds == null && searchQuery.isBlank()) ||
                    (selectedDotId != null && (l.from == selectedDotId || l.to == selectedDotId))
                val alpha = if (highlighted) 0.95f else 0.18f

                val strokeColor = when {
                    isLineSelected -> c.primary
                    l.kind == GraphEdgeKind.MY_LINK -> c.primary
                    l.kind == GraphEdgeKind.TAG -> (if (from.kind == GraphNodeKind.TAG) from.colorArgb else to.colorArgb)?.let(::Color) ?: tagDotOrange
                    l.kind == GraphEdgeKind.AI_TOPIC -> green
                    l.kind == GraphEdgeKind.FOLDER -> c.outline
                    else -> c.textMuted
                }.copy(alpha = alpha)

                val strokeWidth = (if (isLineSelected) 3.dp else (1.4f + l.strength * 1.1f).dp).toPx()
                val effect = when (l.kind) {
                    GraphEdgeKind.KEY_TERM -> dotDash
                    GraphEdgeKind.AI_TOPIC -> topicDash
                    GraphEdgeKind.FOLDER -> folderDash
                    GraphEdgeKind.MY_LINK, GraphEdgeKind.TAG -> null
                }
                drawLine(strokeColor, p1, p2, strokeWidth = strokeWidth, cap = StrokeCap.Round, pathEffect = effect)

                // Directional arrowhead for My links so direction shows without colour alone.
                if (l.kind == GraphEdgeKind.MY_LINK) {
                    val angle = atan2(p2.y - p1.y, p2.x - p1.x)
                    val endRadius = (dotHeight(to, to.id == selectedDotId, zoom) / 2 + 3.dp).toPx()
                    val tip = Offset(p2.x - cos(angle) * endRadius, p2.y - sin(angle) * endRadius)
                    val arrowLen = 10.dp.toPx()
                    val wing1 = Offset(tip.x - cos(angle - PI.toFloat() / 6f) * arrowLen, tip.y - sin(angle - PI.toFloat() / 6f) * arrowLen)
                    val wing2 = Offset(tip.x - cos(angle + PI.toFloat() / 6f) * arrowLen, tip.y - sin(angle + PI.toFloat() / 6f) * arrowLen)
                    val path = Path().apply { moveTo(wing1.x, wing1.y); lineTo(tip.x, tip.y); lineTo(wing2.x, wing2.y) }
                    drawPath(path, strokeColor, style = Stroke(strokeWidth, cap = StrokeCap.Round))
                }
            }
        }

        // Render dot nodes as positioned composables so labels & distinct glyphs read sharply.
        // While searching, only the matches stand out.
        val searching = searchQuery.isNotBlank() && dots.any { it.label.contains(searchQuery.trim(), ignoreCase = true) }
        dots.forEach { d ->
            val isSelected = d.id == selectedDotId
            val isSearchHit = searchQuery.isNotBlank() && d.label.contains(searchQuery.trim(), ignoreCase = true)
            val dimmed = !isSearchHit && (if (neighbourIds != null) d.id !in neighbourIds else searching)
            val showLabel = isSelected || isSearchHit || d.isHub || zoomLevel == GraphZoomLevel.CLOSE ||
                (zoomLevel == GraphZoomLevel.MEDIUM && (d.kind != GraphNodeKind.NOTEBOOK || d.connectionCount >= 2 || (neighbourIds != null && d.id in neighbourIds)))

            GraphNodeItem(
                dot = d,
                selected = isSelected,
                searchHit = isSearchHit,
                dimmed = dimmed,
                showLabel = showLabel,
                zoom = zoom,
                onClick = { onSelectDot(d.id) },
                // The shape's middle (not the label's) sits on the dot's place.
                modifier = Modifier.layout { measurable, _ ->
                    val item = measurable.measure(androidx.compose.ui.unit.Constraints())
                    val half = dotHeight(d, isSelected, zoom).toPx() / 2
                    layout(0, 0) {
                        val at = pan()
                        item.place((d.x * zoom + at.x - item.width / 2f).roundToInt(), (d.y * zoom + at.y - half).roundToInt())
                    }
                },
            )
        }
    }
}

private const val MIN_ZOOM = 0.12f

private fun notebookDiameter(dot: GraphDotUi, zoom: Float): Dp = ((24f + dot.size * 18f) * zoom.coerceIn(0.5f, 1.3f)).coerceIn(14f, 66f).dp

/** Height of a dot's shape, without its label. */
private fun dotHeight(dot: GraphDotUi, selected: Boolean, zoom: Float): Dp = when (dot.kind) {
    GraphNodeKind.NOTEBOOK -> notebookDiameter(dot, zoom) + if (selected) 14.dp else 0.dp
    GraphNodeKind.TAG, GraphNodeKind.AI_TOPIC -> 32.dp
    GraphNodeKind.KEY_TERM, GraphNodeKind.FOLDER -> 30.dp
}

/** One line saying that writing and PDFs aren't read, so they give no key terms. */
@Composable
private fun RecognitionOffStrip(onOpenSettings: () -> Unit, onClose: () -> Unit) {
    val c = Oi.colors
    Row(
        Modifier.clip(RoundedCornerShape(22.dp)).background(c.field).border(1.dp, c.outline, RoundedCornerShape(22.dp)).padding(start = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SymIcon(Sym.Info, size = 18.dp, tint = aiOrange())
        Text("Handwriting recognition is off, so key terms come from typed text only", style = OiType.Meta.copy(fontSize = 12.5.sp), color = c.text, modifier = Modifier.weight(1f, fill = false))
        Text("Turn on", style = OiType.Button.copy(fontSize = 12.5.sp), color = c.primary, modifier = Modifier.clip(RoundedCornerShape(22.dp)).clickable(onClick = onOpenSettings).padding(horizontal = 12.dp, vertical = 13.dp))
        OiIconButton(Sym.Close, "Close", onClose, size = 44.dp, iconSize = 18.dp)
    }
}

@Composable
private fun GraphNodeItem(
    dot: GraphDotUi,
    selected: Boolean,
    searchHit: Boolean,
    dimmed: Boolean,
    showLabel: Boolean,
    zoom: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = Oi.colors
    val green = aiGreen()
    val alpha = if (dimmed) 0.25f else 1f
    val dotColor = dot.colorArgb?.let(::Color) ?: c.primary

    Column(
        modifier.alpha(alpha).widthIn(max = 190.dp).semantics(mergeDescendants = true) {
            contentDescription = dot.label
            onClick { onClick(); true }
        },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        when (dot.kind) {
            GraphNodeKind.NOTEBOOK -> {
                val diameter = notebookDiameter(dot, zoom)
                Box(
                    Modifier
                        .size(if (selected) diameter + 14.dp else diameter)
                        .then(if (selected || searchHit) Modifier.clip(CircleShape).background(c.primarySoft).border(2.dp, c.primary, CircleShape) else Modifier),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .size(diameter)
                            .clip(CircleShape)
                            .background(dotColor)
                            .border(2.dp, if (selected) Color.White else c.card, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (diameter >= 34.dp) {
                            SymIcon(Sym.Description, size = (diameter * 0.45f), tint = Color.White, filled = selected)
                        }
                    }
                }
                if (showLabel) {
                    Text(
                        dot.label,
                        style = OiType.Meta.copy(fontSize = if (selected) 13.sp else 11.5.sp),
                        color = c.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = if (selected) {
                            Modifier.clip(RoundedCornerShape(12.dp)).background(c.card).border(1.2.dp, c.primary, RoundedCornerShape(12.dp)).padding(horizontal = 8.dp, vertical = 2.dp)
                        } else Modifier,
                    )
                }
            }
            GraphNodeKind.TAG -> {
                Box(
                    Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(if (selected) c.primarySoft else c.card)
                        .border(2.dp, if (selected) c.primary else dotColor, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    SymIcon(Sym.Sell, size = 15.dp, tint = dotColor, filled = true)
                }
                if (showLabel) {
                    Text(dot.label, style = OiType.Meta.copy(fontSize = 11.5.sp), color = c.text, maxLines = 1)
                }
            }
            GraphNodeKind.KEY_TERM -> {
                Row(
                    Modifier
                        .height(30.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (selected) c.primarySoft else c.card)
                        .border(1.5.dp, if (selected) c.primary else c.outline, RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text("#", style = OiType.Button.copy(fontSize = 12.sp), color = if (selected) c.onPrimarySoft else c.primary)
                    if (showLabel || selected) {
                        Text(dot.label, style = OiType.Meta.copy(fontSize = 12.sp), color = if (selected) c.onPrimarySoft else c.text, maxLines = 1)
                    }
                }
            }
            GraphNodeKind.AI_TOPIC -> {
                Row(
                    Modifier
                        .height(32.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(c.card)
                        .drawDashedBorder(if (selected) c.primary else green, 16f)
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    SymIcon(Sym.AutoAwesome, size = 14.dp, tint = green)
                    if (showLabel || selected) {
                        Text(dot.label, style = OiType.Meta.copy(fontSize = 12.sp), color = c.text, maxLines = 1)
                        Text("Suggested", style = OiType.Meta.copy(fontSize = 10.sp), color = c.textMuted)
                    }
                }
            }
            GraphNodeKind.FOLDER -> {
                Row(
                    Modifier
                        .height(30.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(c.field)
                        .drawDashedBorder(dotColor, 10f)
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    SymIcon(Sym.Folder, size = 15.dp, tint = dotColor, filled = true)
                    if (showLabel) Text(dot.label, style = OiType.Meta.copy(fontSize = 11.5.sp), color = c.text, maxLines = 1)
                }
            }
        }
    }
}

private fun pointToSegmentDist(px: Float, py: Float, x1: Float, y1: Float, x2: Float, y2: Float): Float {
    val dx = x2 - x1
    val dy = y2 - y1
    val lenSq = dx * dx + dy * dy
    if (lenSq == 0f) return hypot(px - x1, py - y1)
    val t = (((px - x1) * dx + (py - y1) * dy) / lenSq).coerceIn(0f, 1f)
    return hypot(px - (x1 + t * dx), py - (y1 + t * dy))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GraphTopControls(
    wide: Boolean,
    searchQuery: String,
    onSearchQuery: (String) -> Unit,
    filters: GraphFilterState,
    filtersOpen: Boolean,
    onToggleFilters: () -> Unit,
    unconnectedCount: Int,
    onOpenUnconnected: () -> Unit,
    hiddenCount: Int,
    onOpenHidden: () -> Unit,
    aiTopicsEnabled: Boolean,
    onOpenFindTopics: () -> Unit,
) {
    val c = Oi.colors
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OiSearchField(
            query = searchQuery,
            onQuery = onSearchQuery,
            placeholder = "Search dot or note…",
            height = 40.dp,
            modifier = Modifier.width(if (wide) 224.dp else 210.dp),
        )
        Row(
            Modifier
                .height(40.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(if (filtersOpen) c.primarySoft else c.field)
                .border(1.dp, if (filtersOpen) c.primary else c.outline, RoundedCornerShape(20.dp))
                .clickable(onClick = onToggleFilters)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            SymIcon(Sym.Tune, size = 18.dp, tint = if (filtersOpen) c.onPrimarySoft else c.primary)
            Text("Filters · ${filters.activeKindCount} on", style = OiType.Button.copy(fontSize = 13.sp), color = if (filtersOpen) c.onPrimarySoft else c.text)
            SymIcon(Sym.ExpandMore, size = 18.dp, tint = if (filtersOpen) c.onPrimarySoft else c.textMuted)
        }
        Row(
            Modifier
                .height(40.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(c.field)
                .border(1.dp, c.outline, RoundedCornerShape(20.dp))
                .clickable(onClick = onOpenUnconnected)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            SymIcon(Sym.LinkOff, size = 18.dp, tint = c.textMuted)
            Text("Unconnected ($unconnectedCount)", style = OiType.Button.copy(fontSize = 13.sp), color = c.text)
        }
        Row(
            Modifier
                .height(40.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(c.field)
                .border(1.dp, c.outline, RoundedCornerShape(20.dp))
                .clickable(onClick = onOpenHidden)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            SymIcon(Sym.VisibilityOff, size = 18.dp, tint = c.textMuted)
            Text("Hidden ($hiddenCount)", style = OiType.Button.copy(fontSize = 13.sp), color = c.text)
        }
        if (aiTopicsEnabled) {
            Row(
                Modifier
                    .height(40.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(c.primarySoft)
                    .border(1.dp, c.primary, RoundedCornerShape(20.dp))
                    .clickable(onClick = onOpenFindTopics)
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SymIcon(Sym.AutoAwesome, size = 18.dp, tint = c.onPrimarySoft)
                Text("Find topics", style = OiType.Button.copy(fontSize = 13.sp), color = c.onPrimarySoft)
            }
        }
    }
}

@Composable
private fun GraphLegendPill(showAiTopics: Boolean, showFolders: Boolean) {
    val c = Oi.colors
    Row(
        Modifier
            .height(28.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(c.card)
            .border(1.dp, c.outline, RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("→", style = OiType.Button.copy(fontSize = 12.sp), color = c.primary)
        Text("My link", style = OiType.Meta, color = c.textMuted)
        SymIcon(Sym.Sell, size = 13.dp, tint = Color(0xFFFF9F43), filled = true)
        Text("Tag", style = OiType.Meta, color = c.textMuted)
        Text("⋯", style = OiType.Button.copy(fontSize = 12.sp), color = c.textMuted)
        Text("Key term", style = OiType.Meta, color = c.textMuted)
        if (showAiTopics) {
            Text("- -", style = OiType.Button.copy(fontSize = 12.sp), color = aiGreen())
            Text("AI topic", style = OiType.Meta, color = c.textMuted)
        }
        if (showFolders) {
            SymIcon(Sym.Folder, size = 13.dp, tint = c.textMuted)
            Text("Folder", style = OiType.Meta, color = c.textMuted)
        }
    }
}

@Composable
private fun IndexingStatusPill(done: Int, total: Int) {
    val c = Oi.colors
    Row(
        Modifier
            .height(28.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(c.card)
            .border(1.dp, c.outline, RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        SymIcon(Sym.Refresh, size = 14.dp, tint = c.primary)
        Text("Reading notes ($done of $total)…", style = OiType.Meta, color = c.textMuted)
    }
}

@Composable
private fun FocusModePill(title: String, steps: Int, onSteps: (Int) -> Unit, onExit: () -> Unit) {
    val c = Oi.colors
    Row(
        Modifier
            .height(40.dp)
            .shadow(8.dp, RoundedCornerShape(20.dp), ambientColor = Color.Black, spotColor = Color.Black)
            .clip(RoundedCornerShape(20.dp))
            .background(c.card)
            .border(1.2.dp, c.primary, RoundedCornerShape(20.dp))
            .padding(start = 12.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SymIcon(Sym.Hub, size = 17.dp, tint = c.primary)
        Text("Focused: $title", style = OiType.Button.copy(fontSize = 13.sp), color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(
            Modifier.height(28.dp).clip(RoundedCornerShape(14.dp)).background(c.field).padding(2.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            listOf(1 to "1 step", 2 to "2 steps").forEach { (s, label) ->
                val on = steps == s
                Box(
                    Modifier.height(24.dp).clip(RoundedCornerShape(12.dp)).background(if (on) c.primarySoft else Color.Transparent)
                        .clickable { onSteps(s) }.padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(label, style = OiType.Meta.copy(fontSize = 12.sp), color = if (on) c.onPrimarySoft else c.textMuted)
                }
            }
        }
        Box(
            Modifier.height(28.dp).clip(RoundedCornerShape(14.dp)).background(c.field).clickable(onClick = onExit).padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text("Whole graph", style = OiType.Button.copy(fontSize = 12.sp), color = c.primary)
        }
    }
}

@Composable
private fun ZoomBarPill(
    zoomPercent: Int,
    level: GraphZoomLevel,
    onFit: () -> Unit,
    onZoomOut: () -> Unit,
    onZoomIn: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = Oi.colors
    val shape = RoundedCornerShape(20.dp)
    Row(
        modifier
            .height(40.dp)
            .shadow(10.dp, shape, ambientColor = Color.Black, spotColor = Color.Black)
            .blockTouches()
            .clip(shape)
            .background(c.card)
            .border(1.dp, c.outline, shape)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onFit).padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            SymIcon(Sym.FitScreen, size = 18.dp, tint = c.textMuted)
            Text("Fit", style = OiType.Button.copy(fontSize = 12.5.sp), color = c.text)
        }
        Box(Modifier.size(1.dp, 16.dp).background(c.outline))
        OiIconButton(Sym.Remove, "Zoom out", onZoomOut, size = 28.dp, iconSize = 17.dp, background = Color.Transparent, tint = c.textMuted)
        Text("$zoomPercent%", style = OiType.Button.copy(fontSize = 12.5.sp), color = c.text)
        OiIconButton(Sym.Add, "Zoom in", onZoomIn, size = 28.dp, iconSize = 17.dp, background = Color.Transparent, tint = c.textMuted)
    }
}

@Composable
private fun GraphFiltersPopover(
    filters: GraphFilterState,
    aiTopicsEnabled: Boolean,
    folderOptions: List<Pair<String?, String>>,
    onFilterChange: (GraphFilterState) -> Unit,
    onDismiss: () -> Unit,
) {
    val c = Oi.colors
    var scopeExpanded by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(20.dp)
    Column(
        Modifier
            .width(324.dp)
            .shadow(16.dp, shape, ambientColor = Color.Black, spotColor = Color.Black)
            .blockTouches()
            .clip(shape)
            .background(c.card)
            .border(1.dp, c.outline, shape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("SHOW CONNECTIONS", style = OiType.Caps, color = c.textMuted, modifier = Modifier.weight(1f))
            OiIconButton(Sym.Close, "Close filters", onDismiss, size = 28.dp, iconSize = 16.dp)
        }
        FilterSwitchRow(Sym.ArrowForward, c.primary, "My links · Solid arrow", filters.showMyLinks) { onFilterChange(filters.copy(showMyLinks = it)) }
        FilterSwitchRow(Sym.Sell, Color(0xFFFF9F43), "Tags · Solid line", filters.showTags) { onFilterChange(filters.copy(showTags = it)) }
        FilterSwitchRow(Sym.TagGlyphPlaceholder, c.primary, "Key terms · Dotted line", filters.showKeyTerms, glyphText = "#") { onFilterChange(filters.copy(showKeyTerms = it)) }
        if (aiTopicsEnabled) {
            FilterSwitchRow(Sym.AutoAwesome, aiGreen(), "AI topics · Dashed", filters.showAiTopics) { onFilterChange(filters.copy(showAiTopics = it)) }
        }
        FilterSwitchRow(Sym.Folder, c.textMuted, "Folders · Grouping", filters.showFolders) { onFilterChange(filters.copy(showFolders = it)) }
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.outline))

        Box {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Scope", style = OiType.Label, color = c.textMuted, modifier = Modifier.weight(1f))
                Row(
                    Modifier
                        .height(32.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(c.field)
                        .clickable { scopeExpanded = true }
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(filters.folderScopeName, style = OiType.Button.copy(fontSize = 12.5.sp), color = c.text, maxLines = 1)
                    SymIcon(Sym.ExpandMore, size = 16.dp, tint = c.textMuted)
                }
            }
            OiMenu(expanded = scopeExpanded, onDismiss = { scopeExpanded = false }, width = 220.dp) {
                folderOptions.forEach { (id, name) ->
                    OiMenuItem(
                        label = name,
                        sym = Sym.Folder,
                        onClick = {
                            scopeExpanded = false
                            onFilterChange(filters.copy(folderScopeId = id, folderScopeName = name))
                        },
                        selected = id == filters.folderScopeId,
                    )
                }
            }
        }

        Box(Modifier.fillMaxWidth().height(1.dp).background(c.outline))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(Modifier.fillMaxWidth()) {
                Text("Key terms", style = OiType.LabelStrong.copy(fontSize = 13.sp), color = c.text, modifier = Modifier.weight(1f))
                Text(
                    if (filters.shownTermCount > 0) "${filters.shownTermCount} shown" else "${(filters.keyTermLevel * 100).roundToInt()}%",
                    style = OiType.Meta,
                    color = c.primary,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Fewer", style = OiType.Meta.copy(fontSize = 11.sp), color = c.textMuted)
                Slider(
                    value = filters.keyTermLevel,
                    onValueChange = { onFilterChange(filters.copy(keyTermLevel = it)) },
                    modifier = Modifier.weight(1f),
                    colors = SliderDefaults.colors(thumbColor = c.primary, activeTrackColor = c.primary, inactiveTrackColor = c.field),
                )
                Text("More", style = OiType.Meta.copy(fontSize = 11.sp), color = c.textMuted)
            }
        }
    }
}

private object FilterGlyph { const val Hash = "#" }
private val Sym.TagGlyphPlaceholder get() = FilterGlyph.Hash

@Composable
private fun FilterSwitchRow(
    sym: String,
    tint: Color,
    label: String,
    checked: Boolean,
    glyphText: String? = null,
    onChecked: (Boolean) -> Unit,
) {
    val c = Oi.colors
    Row(
        Modifier.fillMaxWidth().height(36.dp).clip(RoundedCornerShape(10.dp)).clickable { onChecked(!checked) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (glyphText != null) {
            Text(glyphText, style = OiType.Button.copy(fontSize = 14.sp), color = tint, modifier = Modifier.width(18.dp))
        } else {
            SymIcon(sym, size = 18.dp, tint = tint)
        }
        Text(label, style = OiType.Label.copy(fontSize = 13.5.sp), color = c.text, modifier = Modifier.weight(1f), maxLines = 1)
        OiSwitch(on = checked, onChange = onChecked)
    }
}

@Composable
private fun TappedLinePopoverCard(
    line: GraphLineUi,
    onOpenNotebook: (String, Int?) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = Oi.colors
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier
            .width(300.dp)
            .shadow(14.dp, shape, ambientColor = Color.Black, spotColor = Color.Black)
            .blockTouches()
            .clip(shape)
            .background(c.card)
            .border(1.5.dp, c.primary, shape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(line.reason ?: "Connected notes", style = OiType.CardTitle.copy(fontSize = 14.sp), color = c.text, modifier = Modifier.weight(1f))
            OiIconButton(Sym.Close, "Close", onClose, size = 26.dp, iconSize = 16.dp)
        }
        line.fromNotebookId?.let { nid ->
            val label = line.fromPage?.let { "${line.fromLabel ?: "Notebook"} · p. ${it + 1}" } ?: (line.fromLabel ?: "Open note")
            Row(
                Modifier.fillMaxWidth().height(36.dp).clip(RoundedCornerShape(10.dp)).background(c.field)
                    .clickable { onOpenNotebook(nid, line.fromPage) }.padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(label, style = OiType.LabelStrong.copy(fontSize = 13.sp), color = c.text, modifier = Modifier.weight(1f), maxLines = 1)
                SymIcon(Sym.OpenInNew, size = 16.dp, tint = c.primary)
            }
        }
        line.toNotebookId?.let { nid ->
            val label = line.toPage?.let { "${line.toLabel ?: "Notebook"} · p. ${it + 1}" } ?: (line.toLabel ?: "Open note")
            Row(
                Modifier.fillMaxWidth().height(36.dp).clip(RoundedCornerShape(10.dp)).background(c.field)
                    .clickable { onOpenNotebook(nid, line.toPage) }.padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(label, style = OiType.LabelStrong.copy(fontSize = 13.sp), color = c.text, modifier = Modifier.weight(1f), maxLines = 1)
                SymIcon(Sym.OpenInNew, size = 16.dp, tint = c.primary)
            }
        }
    }
}

@Composable
private fun TermContextMenuCard(
    term: String,
    onMakeTag: () -> Unit,
    onHide: () -> Unit,
    onFocus: () -> Unit,
    onDismiss: () -> Unit,
) {
    val c = Oi.colors
    val shape = RoundedCornerShape(16.dp)
    Column(
        Modifier
            .width(220.dp)
            .shadow(14.dp, shape, ambientColor = Color.Black, spotColor = Color.Black)
            .blockTouches()
            .clip(shape)
            .background(c.card)
            .border(1.dp, c.outline, shape)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("TERM · ${term.uppercase()}", style = OiType.Caps.copy(fontSize = 11.sp), color = c.textMuted, modifier = Modifier.weight(1f), maxLines = 1)
            OiIconButton(Sym.Close, "Close", onDismiss, size = 24.dp, iconSize = 14.dp, background = Color.Transparent)
        }
        OiMenuItem("Make it a tag", Sym.Sell, onClick = onMakeTag)
        OiMenuItem("Hide this term", Sym.VisibilityOff, onClick = onHide)
        OiMenuItem("View matches", Sym.Hub, onClick = onFocus)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SelectedNotebookSheet(
    notebook: GraphSelectedNotebookUi,
    thumbnail: androidx.compose.ui.graphics.ImageBitmap?,
    wide: Boolean,
    onOpen: () -> Unit,
    onOpenLink: (String, Int?) -> Unit,
    onFocus: () -> Unit,
    onAcceptTopic: (String) -> Unit,
    onRejectTopic: (String) -> Unit,
    onAcceptAll: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = Oi.colors
    val shape = RoundedCornerShape(22.dp)
    Column(
        modifier
            .then(if (wide) Modifier.width(344.dp).heightIn(max = 760.dp) else Modifier.fillMaxWidth().heightIn(max = 420.dp))
            .shadow(16.dp, shape, ambientColor = Color.Black, spotColor = Color.Black)
            .blockTouches()
            .clip(shape)
            .background(c.card)
            .border(1.dp, c.outline, shape)
            .padding(16.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (!wide) {
            Box(Modifier.align(Alignment.CenterHorizontally).size(42.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(c.outline))
        }
        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(46.dp, 60.dp).clip(RoundedCornerShape(8.dp)).background(c.desk).border(1.dp, c.outline, RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
                if (thumbnail != null) androidx.compose.foundation.Image(thumbnail, null, contentScale = androidx.compose.ui.layout.ContentScale.Crop, alignment = Alignment.TopCenter, modifier = Modifier.size(46.dp, 60.dp))
                else SymIcon(Sym.Description, size = 22.dp, tint = c.primary)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(notebook.title, style = OiType.Section.copy(fontSize = 17.sp), color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("${notebook.folderName} · ${notebook.pageSummary}", style = OiType.Meta, color = c.textMuted, maxLines = 1)
                if (notebook.tags.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        notebook.tags.forEach { (name, argb) ->
                            Row(
                                Modifier.height(22.dp).clip(RoundedCornerShape(11.dp)).background(c.field).padding(horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Box(Modifier.size(7.dp).clip(CircleShape).background(argb?.let(::Color) ?: c.primary))
                                Text(name, style = OiType.Meta.copy(fontSize = 11.5.sp), color = c.text)
                            }
                        }
                    }
                }
            }
            OiIconButton(Sym.Close, "Close", onClose, size = 32.dp, iconSize = 18.dp)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OiButton("Open", onClick = onOpen, sym = Sym.OpenInNew, modifier = Modifier.weight(1f))
            OiButton("Focus on this", onClick = onFocus, kind = OiButtonKind.Secondary, sym = Sym.Hub, modifier = Modifier.weight(1f))
        }

        if (notebook.myLinks.isNotEmpty()) {
            Text("MY LINKS (${notebook.myLinks.size})", style = OiType.Caps.copy(fontSize = 11.sp), color = c.textMuted)
            notebook.myLinks.forEach { l ->
                val text = l.pageNumber?.let { "${l.title} · p. ${it + 1}" } ?: l.title
                Row(
                    Modifier.fillMaxWidth().height(38.dp).clip(RoundedCornerShape(10.dp)).background(c.field)
                        .clickable { onOpenLink(l.notebookId, l.pageNumber) }.padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SymIcon(if (l.isOutgoing) Sym.ArrowForward else Sym.ArrowBack, size = 16.dp, tint = c.primary)
                    Text(text, style = OiType.Label.copy(fontSize = 13.sp), color = c.text, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (l.isOutgoing) "Out" else "In", style = OiType.Meta, color = c.textMuted)
                }
            }
        }

        if (notebook.tagConnections.isNotEmpty()) {
            Text("TAGS (${notebook.tagConnections.size})", style = OiType.Caps.copy(fontSize = 11.sp), color = c.textMuted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                notebook.tagConnections.forEach { (name, count) ->
                    Row(Modifier.height(28.dp).clip(RoundedCornerShape(14.dp)).background(c.field).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("$name · $count notes", style = OiType.Meta.copy(fontSize = 12.sp), color = c.text)
                    }
                }
            }
        }

        if (notebook.keyTerms.isNotEmpty()) {
            Text("KEY TERMS (${notebook.keyTerms.size})", style = OiType.Caps.copy(fontSize = 11.sp), color = c.textMuted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                notebook.keyTerms.forEach { k ->
                    Row(
                        Modifier.height(28.dp).clip(RoundedCornerShape(9.dp)).background(c.field).border(1.dp, c.outline, RoundedCornerShape(9.dp)).padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text("#", style = OiType.Button.copy(fontSize = 11.5.sp), color = c.primary)
                        Text(if (k.pagesLabel.isNotEmpty()) "${k.term} · ${k.pagesLabel}" else k.term, style = OiType.Meta.copy(fontSize = 12.sp), color = c.text)
                    }
                }
            }
        }

        if (notebook.suggestedTopics.isNotEmpty()) {
            SuggestedTopicsDashedCard(
                topics = notebook.suggestedTopics,
                onAccept = onAcceptTopic,
                onReject = onRejectTopic,
                onAcceptAll = onAcceptAll,
            )
        }
    }
}

@Composable
private fun SelectedTermOrTagSheet(
    term: GraphSelectedTermUi,
    wide: Boolean,
    onOpenMatch: (TermNotebookMatchUi) -> Unit,
    onMakeTag: () -> Unit,
    onHide: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = Oi.colors
    val shape = RoundedCornerShape(22.dp)
    Column(
        modifier
            .then(if (wide) Modifier.width(344.dp).heightIn(max = 600.dp) else Modifier.fillMaxWidth().heightIn(max = 420.dp))
            .shadow(16.dp, shape, ambientColor = Color.Black, spotColor = Color.Black)
            .blockTouches()
            .clip(shape)
            .background(c.card)
            .border(1.dp, c.outline, shape)
            .padding(16.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(c.primarySoft), contentAlignment = Alignment.Center) {
                if (term.kind == GraphNodeKind.KEY_TERM) {
                    Text("#", style = OiType.Section.copy(fontSize = 18.sp), color = c.onPrimarySoft)
                } else {
                    SymIcon(when (term.kind) { GraphNodeKind.AI_TOPIC -> Sym.AutoAwesome; GraphNodeKind.FOLDER -> Sym.Folder; else -> Sym.Sell }, size = 20.dp, tint = term.colorArgb?.let(::Color) ?: c.onPrimarySoft, filled = true)
                }
            }
            Column(Modifier.weight(1f)) {
                Text(term.title, style = OiType.Section.copy(fontSize = 17.sp), color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(term.subtitle, style = OiType.Meta, color = c.textMuted, maxLines = 1)
            }
            OiIconButton(Sym.Close, "Close", onClose, size = 32.dp, iconSize = 18.dp)
        }

        if (term.kind == GraphNodeKind.KEY_TERM) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OiButton("Make a tag", onClick = onMakeTag, sym = Sym.Sell, modifier = Modifier.weight(1f))
                OiButton("Hide term", onClick = onHide, kind = OiButtonKind.Secondary, sym = Sym.VisibilityOff, modifier = Modifier.weight(1f))
            }
        }

        Text("NOTEBOOKS & PAGES (${term.matches.size})", style = OiType.Caps.copy(fontSize = 11.sp), color = c.textMuted)
        term.matches.forEach { m ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.field).clickable { onOpenMatch(m) }.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(Modifier.size(9.dp).clip(CircleShape).background(m.colorArgb?.let(::Color) ?: c.primary))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    val title = if (m.pagesLabel.isNotEmpty()) "${m.title} · ${m.pagesLabel}" else m.title
                    Text(title, style = OiType.LabelStrong.copy(fontSize = 13.5.sp), color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(m.folderName, style = OiType.Meta, color = c.textMuted, maxLines = 1)
                }
                SymIcon(Sym.OpenInNew, size = 17.dp, tint = c.primary)
            }
        }
    }
}

@Composable
private fun GraphEmptyStateOverlay(
    availability: GraphAvailability,
    onResetFilters: () -> Unit,
    onOpenNewNotebook: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = Oi.colors
    when (availability) {
        GraphAvailability.EMPTY_LIBRARY -> EmptyBlock(
            sym = Sym.Hub,
            iconBg = c.primarySoft,
            iconTint = c.onPrimarySoft,
            title = "No notes in your library yet",
            hint = "Create your first notebook or canvas to see how your ideas connect here.",
            modifier = modifier,
        ) {
            OiButton("New notebook", onOpenNewNotebook, sym = Sym.Add)
        }
        GraphAvailability.NO_CONNECTIONS -> EmptyBlock(
            sym = Sym.Link,
            iconBg = c.field,
            iconTint = c.primary,
            title = "No connections yet",
            hint = "Link notes from the lasso or text bar, add tags to notebooks, or enable handwriting recognition to surface shared key terms.",
            modifier = modifier,
        )
        GraphAvailability.ALL_FILTERS_OFF -> EmptyBlock(
            sym = Sym.Tune,
            iconBg = c.field,
            iconTint = c.textMuted,
            title = "All filters are off",
            hint = "Turn on My links, Tags, Key terms, AI topics or Folders in Filters to show connections.",
            modifier = modifier,
        ) {
            OiButton("Reset filters", onResetFilters, kind = OiButtonKind.Secondary)
        }
        GraphAvailability.READY -> {}
    }
}

@Composable
private fun UnconnectedNotesDialog(
    notes: List<UnconnectedNotebookUi>,
    onAddTag: (String) -> Unit,
    onLinkTo: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val c = Oi.colors
    OiDialog(onDismiss = onDismiss, width = 500.dp, gap = 14.dp) {
        DlgTitle("Unconnected notes (${notes.size})", Sym.LinkOff)
        if (notes.isEmpty()) {
            Text("Every notebook in your library has at least one connection.", style = OiType.Body, color = c.textMuted)
        } else {
            Column(Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                notes.forEach { n ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.field).padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(n.title, style = OiType.LabelStrong.copy(fontSize = 13.5.sp), color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(n.subtitle, style = OiType.Meta, color = c.textMuted, maxLines = 1)
                        }
                        OiPill(onClick = { onAddTag(n.notebookId) }, background = c.card, height = 30.dp, padding = PaddingValues(horizontal = 10.dp)) {
                            Text("Add tag", style = OiType.Button.copy(fontSize = 12.sp), color = c.text)
                        }
                        OiPill(onClick = { onLinkTo(n.notebookId) }, background = c.primarySoft, height = 30.dp, padding = PaddingValues(horizontal = 10.dp)) {
                            Text("Link to…", style = OiType.Button.copy(fontSize = 12.sp), color = c.onPrimarySoft)
                        }
                    }
                }
            }
        }
        DlgActions { DlgButton("Done", onDismiss, kind = DlgKind.Primary) }
    }
}

@Composable
private fun HiddenTermsDialog(
    terms: List<HiddenTermUi>,
    onShowAgain: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val c = Oi.colors
    OiDialog(onDismiss = onDismiss, width = 460.dp, gap = 14.dp) {
        DlgTitle("Hidden key terms (${terms.size})", Sym.VisibilityOff)
        Text("Hidden terms stay out of the graph until you show them again.", style = OiType.Body, color = c.textMuted)
        if (terms.isEmpty()) {
            Text("No hidden key terms right now.", style = OiType.Body, color = c.textMuted)
        } else {
            Column(Modifier.fillMaxWidth().heightIn(max = 320.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                terms.forEach { t ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.field).padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            if (t.noteCount > 0) "# ${t.term} (${t.noteCount} notes)" else "# ${t.term}",
                            style = OiType.LabelStrong.copy(fontSize = 13.5.sp),
                            color = c.text,
                            modifier = Modifier.weight(1f),
                        )
                        OiPill(onClick = { onShowAgain(t.term) }, background = c.primarySoft, height = 32.dp, padding = PaddingValues(horizontal = 12.dp)) {
                            Text("Show again", style = OiType.Button.copy(fontSize = 12.sp), color = c.onPrimarySoft)
                        }
                    }
                }
            }
        }
        DlgActions { DlgButton("Done", onDismiss, kind = DlgKind.Primary) }
    }
}

@Composable
internal fun FindOrReviewTopicsDialog(
    run: AiTopicsRunUi,
    folderOptions: List<Pair<String?, String>>,
    onConfigChange: (AiTopicsScope, String?, AiTopicsProvider, Boolean) -> Unit,
    onStart: () -> Unit,
    onCancelRun: () -> Unit,
    onAcceptTopic: (String, String) -> Unit,
    onRejectTopic: (String, String) -> Unit,
    onAcceptAll: (String?) -> Unit,
    onOpenAiSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    val c = Oi.colors
    var folderMenu by remember { mutableStateOf(false) }

    OiDialog(onDismiss = onDismiss, width = 540.dp, gap = 14.dp) {
        when (run.phase) {
            AiTopicsPhase.IDLE -> {
                DlgTitle("Find AI topics", Sym.AutoAwesome)
                Text("Runs only when tapped. Suggests dashed topic tags you can accept into your real tags or dismiss.", style = OiType.Body, color = c.textMuted)
                Text("SCOPE", style = OiType.Caps, color = c.textMuted)
                Row(Modifier.fillMaxWidth().height(42.dp).clip(RoundedCornerShape(21.dp)).background(c.field).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    AiTopicsScope.entries.forEach { s ->
                        val on = run.scope == s
                        Box(
                            Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(17.dp))
                                .background(if (on) c.primarySoft else Color.Transparent)
                                .clickable {
                                    if (s == AiTopicsScope.FOLDER) folderMenu = true
                                    onConfigChange(s, run.folderId, run.provider, run.readAllAgain)
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            val label = if (s == AiTopicsScope.FOLDER && run.scope == AiTopicsScope.FOLDER) run.folderName else s.label
                            Text(label, style = OiType.Button.copy(fontSize = 12.5.sp), color = if (on) c.onPrimarySoft else c.textMuted, maxLines = 1)
                        }
                    }
                }
                if (folderMenu) {
                    OiMenu(expanded = true, onDismiss = { folderMenu = false }, width = 240.dp) {
                        folderOptions.filter { it.first != null }.forEach { (id, name) ->
                            OiMenuItem(
                                label = name,
                                sym = Sym.Folder,
                                onClick = {
                                    folderMenu = false
                                    onConfigChange(AiTopicsScope.FOLDER, id, run.provider, run.readAllAgain)
                                },
                                selected = id == run.folderId,
                            )
                        }
                    }
                }

                DlgSwitchRow(
                    title = "Read all again",
                    hint = "Off: skips notebooks already scanned and unchanged",
                    checked = run.readAllAgain,
                    onChange = { onConfigChange(run.scope, run.folderId, run.provider, it) },
                )

                Text("USE MODEL OR CLOUD AI", style = OiType.Caps, color = c.textMuted)
                Row(Modifier.fillMaxWidth().height(42.dp).clip(RoundedCornerShape(21.dp)).background(c.field).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    AiTopicsProvider.entries.forEach { p ->
                        val on = run.provider == p
                        Box(
                            Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(17.dp))
                                .background(if (on) c.primarySoft else Color.Transparent)
                                .clickable { onConfigChange(run.scope, run.folderId, p, run.readAllAgain) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(p.label, style = OiType.Button.copy(fontSize = 12.5.sp), color = if (on) c.onPrimarySoft else c.textMuted, maxLines = 1)
                        }
                    }
                }

                run.providerNotice?.let { notice ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.field).border(1.dp, c.outline, RoundedCornerShape(12.dp)).padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SymIcon(Sym.Info, size = 18.dp, tint = aiOrange())
                        Text(notice, style = OiType.Meta.copy(fontSize = 12.sp), color = c.text)
                    }
                }

                DlgActions {
                    DlgButton("Cancel", onDismiss, kind = DlgKind.Quiet)
                    val startLabel = if (run.targetNoteCount > 0) "Find topics (${run.targetNoteCount} notes)" else "Find topics"
                    DlgButton(startLabel, onStart, kind = DlgKind.Primary, sym = Sym.AutoAwesome)
                }
            }

            AiTopicsPhase.RUNNING -> {
                DlgTitle("Reading ${run.readCount} of ${run.totalCount}…", Sym.AutoAwesome)
                LinearProgressIndicator(
                    progress = { if (run.totalCount > 0) run.readCount.toFloat() / run.totalCount else 0f },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                    color = c.primary,
                    trackColor = c.field,
                )
                Text("Cancelling keeps topics already found.", style = OiType.Body, color = c.textMuted)
                DlgActions { DlgButton("Cancel", onCancelRun, kind = DlgKind.Secondary) }
            }

            AiTopicsPhase.NO_MODEL_OR_KEY -> {
                DlgTitle("No model and no key", Sym.AutoAwesome)
                Text("Download an on-device summary model or add a Claude / Gemini API key in Settings → AI models.", style = OiType.Body, color = c.textMuted)
                DlgActions {
                    DlgButton("Cancel", onDismiss, kind = DlgKind.Quiet)
                    DlgButton("Settings → AI models", onOpenAiSettings, kind = DlgKind.Primary)
                }
            }

            AiTopicsPhase.FAILED -> {
                DlgTitle("Couldn't finish finding topics", Sym.Error)
                DlgError(run.errorMessage ?: "Please check your model or connection and try again.")
                DlgActions {
                    DlgButton("Close", onDismiss, kind = DlgKind.Quiet)
                    DlgButton("Try again", onStart, kind = DlgKind.Primary)
                }
            }

            AiTopicsPhase.REVIEW -> {
                val totalSuggestions = run.reviewGroups.sumOf { it.topics.size }
                DlgTitle("Review suggested AI topics ($totalSuggestions)", Sym.AutoAwesome)
                Text("Suggested topics remain dashed until accepted into real tags or dismissed.", style = OiType.Meta, color = c.textMuted)
                Column(Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    run.reviewGroups.forEach { group ->
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.field).border(1.dp, c.outline, RoundedCornerShape(14.dp)).padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("${group.title} · ${group.subtitle}", style = OiType.LabelStrong.copy(fontSize = 13.5.sp), color = c.text, modifier = Modifier.weight(1f))
                                Text(
                                    "Accept (${group.topics.size})",
                                    style = OiType.Button.copy(fontSize = 12.sp),
                                    color = c.primary,
                                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { onAcceptAll(group.notebookId) }.padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                            group.topics.forEach { t ->
                                SuggestedTopicsDashedCardRow(
                                    topic = t,
                                    onAccept = { onAcceptTopic(group.notebookId, t.id) },
                                    onReject = { onRejectTopic(group.notebookId, t.id) },
                                )
                            }
                        }
                    }
                }
                DlgActions {
                    DlgButton("Done", onDismiss, kind = DlgKind.Quiet)
                    if (totalSuggestions > 0) {
                        DlgButton("Accept all ($totalSuggestions)", { onAcceptAll(null) }, kind = DlgKind.Primary, sym = Sym.Check)
                    }
                }
            }
        }
    }
}

@Composable
private fun SuggestedTopicsDashedCardRow(topic: SuggestedTopicUi, onAccept: () -> Unit, onReject: () -> Unit) {
    val c = Oi.colors
    val green = aiGreen()
    val borderColor = if (topic.isExistingTag) c.primary else green
    Row(
        Modifier.fillMaxWidth().height(36.dp).clip(RoundedCornerShape(18.dp)).background(c.card).drawDashedBorder(borderColor, 18f).padding(start = 12.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (topic.isExistingTag) Box(Modifier.size(8.dp).clip(CircleShape).background(topic.existingColorArgb?.let(::Color) ?: c.primary))
        Text(topic.name, style = OiType.Label.copy(fontSize = 13.sp), color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(if (topic.isExistingTag) "Existing tag" else "+ New tag", style = OiType.Meta.copy(fontSize = 11.sp), color = if (topic.isExistingTag) c.primary else green, modifier = Modifier.weight(1f))
        SymIcon(Sym.Check, size = 18.dp, tint = green, modifier = Modifier.clip(CircleShape).clickable(onClick = onAccept).padding(2.dp))
        SymIcon(Sym.Close, size = 18.dp, tint = c.textMuted, modifier = Modifier.clip(CircleShape).clickable(onClick = onReject).padding(2.dp))
    }
}
