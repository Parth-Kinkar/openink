package io.github.parthkinkar.openink.ui

import io.github.parthkinkar.openink.model.TapePattern
import io.github.parthkinkar.openink.model.TapeStyle
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AllInclusive
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FitScreen
import androidx.compose.material.icons.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.roundToIntRect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.parthkinkar.openink.canvas.ShapeOutlines
import io.github.parthkinkar.openink.canvas.ShapeColours
import io.github.parthkinkar.openink.canvas.ShapeMemory
import io.github.parthkinkar.openink.canvas.EraserMode
import io.github.parthkinkar.openink.canvas.EraserSize
import io.github.parthkinkar.openink.canvas.InkSurfaceView
import io.github.parthkinkar.openink.canvas.InfiniteCanvasView
import io.github.parthkinkar.openink.canvas.LaserMode
import io.github.parthkinkar.openink.canvas.LaserSettings
import io.github.parthkinkar.openink.canvas.FavouritePen
import io.github.parthkinkar.openink.canvas.PenType
import io.github.parthkinkar.openink.canvas.LineStyle
import io.github.parthkinkar.openink.canvas.NightMode
import io.github.parthkinkar.openink.canvas.PagedCanvasView
import io.github.parthkinkar.openink.canvas.RulerKind
import io.github.parthkinkar.openink.canvas.RulerState
import io.github.parthkinkar.openink.canvas.SelectMode
import io.github.parthkinkar.openink.model.TargetFilter
import io.github.parthkinkar.openink.model.LayerPolicy
import io.github.parthkinkar.openink.canvas.Tool
import io.github.parthkinkar.openink.canvas.WidthKind
import io.github.parthkinkar.openink.canvas.WidthPresets
import io.github.parthkinkar.openink.model.ShapeKind
import io.github.parthkinkar.openink.settings.ToolId
import io.github.parthkinkar.openink.storage.ClipEntry

/*
 * The notebook's floating bars in the 2.0 look (design file, page "Editor"): the tool dock, the
 * tool settings bar under it (one per tool, "Toolbox · Secondary Bars"), and the left and right
 * clusters. The ⚙ cards they open are in ToolCards.kt and ToolSettingsCard.kt.
 */

/** The canvas tool a toolbar button selects; null for action buttons (e.g. insert image). */
internal fun ToolId.canvasTool(): Tool? = when (this) {
    ToolId.PEN -> Tool.PEN
    ToolId.HIGHLIGHTER -> Tool.HIGHLIGHTER
    ToolId.ERASER -> Tool.ERASER
    ToolId.LASSO -> Tool.LASSO
    ToolId.TAPE -> Tool.TAPE
    ToolId.SHAPE -> Tool.SHAPE
    ToolId.TEXT -> Tool.TEXT
    ToolId.LASER -> Tool.LASER
    ToolId.STICKY -> Tool.STICKY
    ToolId.TABLE -> Tool.TABLE
    ToolId.SPACE -> Tool.SPACE
    ToolId.IMAGE, ToolId.RULER, ToolId.CLIPBOARD, ToolId.ELEMENTS -> null
}

// ---- Bar frame ----------------------------------------------------------------------------------

/**
 * A row (horizontal bar) or column (bar on the left/right edge). [dock] is the tool dock and the
 * clusters (40-dp buttons, 52 dp high); otherwise a 44-dp settings bar. [end] stays in view at the
 * end while the rest scrolls.
 */
@Composable
internal fun BarLine(vertical: Boolean, dock: Boolean = false, end: (@Composable () -> Unit)? = null, content: @Composable () -> Unit) {
    val across = if (dock) 6.dp else 5.dp
    val along = 8.dp
    val gap = Arrangement.spacedBy(if (dock) 2.dp else 4.dp, Alignment.CenterHorizontally)
    val endGap = if (dock) 2.dp else 4.dp
    // Scrolls if there are ever more tools than fit on the screen.
    if (vertical) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
                    .padding(start = across, end = across, top = along, bottom = if (end == null) along else endGap),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(if (dock) 2.dp else 4.dp, Alignment.CenterVertically),
            ) { content() }
            if (end != null) Box(Modifier.padding(bottom = along)) { end() }
        }
    } else {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f, fill = false).horizontalScroll(rememberScrollState())
                    .padding(start = along, end = if (end == null) along else endGap, top = across, bottom = across),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = gap,
            ) { content() }
            if (end != null) Box(Modifier.padding(end = along)) { end() }
        }
    }
}

@Composable
internal fun BarDivider(vertical: Boolean, dock: Boolean = false) {
    val long = if (dock) 20.dp else 18.dp
    val c = Oi.colors
    if (vertical) {
        Box(Modifier.padding(vertical = 1.dp).size(width = long, height = 1.dp).background(c.outline))
    } else {
        Box(Modifier.padding(horizontal = 1.dp).size(width = 1.dp, height = long).background(c.outline))
    }
}

/** The floating 2.0 surface: `card`, 1-dp `outline` border, pill corners, soft shadow. */
@Composable
internal fun FloatingBar(dock: Boolean = false, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val c = Oi.colors
    val shape = RoundedCornerShape(if (dock) 26.dp else 22.dp)
    Box(
        modifier
            .shadow(if (dock) 14.dp else 10.dp, shape, ambientColor = Color.Black, spotColor = Color.Black)
            .clip(shape)
            .background(c.card)
            .border(1.dp, c.outline, shape),
    ) {
        CompositionLocalProvider(LocalContentColor provides c.text) { content() }
    }
}

// ---- Clusters -----------------------------------------------------------------------------------

/** A cluster button: a Material Symbol; while [on], filled on `primarySoft` with a `primary` ring. */
@Composable
internal fun ClusterButton(sym: String, label: String, on: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val c = Oi.colors
    BarButton(onClick = onClick, enabled = enabled, name = label.substringBefore(": tap"), modifier = Modifier.spotlight(label, CircleShape).then(if (on) Modifier.background(c.primarySoft, CircleShape).border(1.dp, c.primary, CircleShape) else Modifier)) {
        SymIcon(sym, size = 20.dp, tint = when { on -> c.onPrimarySoft; enabled -> c.textMuted; else -> c.textFaint }, filled = on, contentDescription = label)
    }
}

/**
 * Controls apart from the tools, at the top-left corner: back, touch mode, page manager (page
 * notebooks only), search, summarize, settings and the note picker. In view-only mode only the
 * navigation ones show. [compact] (portrait, design "Portrait (Clusters Collapsed)"): only back and
 * a panel button; the rest is in the panel it opens ([LeftClusterPanel]).
 */
@Composable
internal fun SideCluster(
    onBack: () -> Unit,
    viewOnly: Boolean,
    stylusOnly: Boolean, onStylusOnly: (Boolean) -> Unit,
    onPages: (() -> Unit)?,
    /** The Pages bar is open: its button is lit. */
    pagesOpen: Boolean = false,
    onSettings: () -> Unit,
    onSearch: () -> Unit,
    onSummarize: () -> Unit,
    notebookId: String,
    onOpenNotebook: (String) -> Unit,
    compact: Boolean = false,
    /** "3 / 12 pages" under Pages in the portrait panel. */
    pagesLabel: String? = null,
    /** Hovering over Back shows the notebooks (null: switched off). */
    backHover: HoverOpen<Unit>? = null,
) {
    var picking by remember { mutableStateOf(false) }
    var panel by remember { mutableStateOf(false) }
    LaunchedEffect(Spotlight.names) { if (compact && Spotlight.cluster == Spotlight.Cluster.LEFT) panel = true }
    val updateWaiting = rememberUpdateWaiting()
    Box {
        FloatingBar(dock = true) {
            BarLine(vertical = false, dock = true) {
                if (backHover == null) ClusterButton(Sym.ArrowBack, "Back to library", onClick = onBack)
                else Box(Modifier.penHover(onOver = { backHover.enter(HoverArea.BAR); backHover.over(Unit) }, onLeft = { backHover.left(Unit); backHover.leave(HoverArea.BAR) })) {
                    // Without its name, which would lie over the notebooks.
                    BarButton(onClick = { backHover.close(); onBack() }) { SymIcon(Sym.ArrowBack, size = 20.dp, tint = Oi.colors.text, contentDescription = "Back to library") }
                }
                BarDivider(vertical = false, dock = true)
                if (compact) {
                    PanelTrigger(
                        Sym.Widgets, "Notebook tools", open = panel,
                        dot = (stylusOnly && !viewOnly) || (updateWaiting && !viewOnly),
                    ) { panel = !panel }
                } else {
                    if (!viewOnly) {
                        ClusterButton(
                            if (stylusOnly) Sym.DoNotTouch else Sym.TouchApp,
                            if (stylusOnly) "Stylus only: fingers scroll" else "Fingers draw",
                            on = stylusOnly,
                        ) { onStylusOnly(!stylusOnly) }
                    }
                    if (onPages != null) ClusterButton(Sym.ThumbnailBar, "Pages", on = pagesOpen, onClick = onPages)
                    ClusterButton(Sym.Search, "Search this notebook", onClick = onSearch)
                    ClusterButton(Sym.AutoAwesome, "Summarize", onClick = onSummarize)
                    if (!viewOnly) {
                        BarButton(onClick = onSettings, name = "Settings") { SettingsGearIcon() }
                    }
                    Box {
                        ClusterButton(Sym.MenuBook, "Switch notebook") { picking = true }
                        if (picking) NotebooksPicker(notebookId, onDismiss = { picking = false }, onPick = onOpenNotebook)
                    }
                }
            }
        }
        if (backHover?.shown != null) NotebooksPeek(notebookId, backHover, onOpenNotebook)
        if (compact && panel) {
            ClusterPanel(alignEnd = false, width = 296.dp, onDismiss = { panel = false }) {
                LeftClusterPanel(
                    viewOnly, stylusOnly, onStylusOnly, updateWaiting, pagesLabel,
                    onPages = onPages?.let { f -> { panel = false; f() } },
                    onSearch = { panel = false; onSearch() },
                    onSummarize = { panel = false; onSummarize() },
                    onSettings = { panel = false; onSettings() },
                    notebookId = notebookId,
                    onOpenNotebook = { panel = false; onOpenNotebook(it) },
                )
            }
        }
    }
}

/**
 * The top-right counterpart of [SideCluster]: focus timer, recording, night mode, view-only and a ⋯
 * button; everything else is in the panel that one opens. [compact] (portrait): only the ⋯ button,
 * with all of it in the panel, except in view-only, where the toolbar leaves room for the buttons.
 */
@Composable
internal fun RightCluster(
    viewOnly: Boolean, onViewOnly: (Boolean) -> Unit,
    night: Boolean, onNight: (Boolean) -> Unit,
    onExport: () -> Unit,
    /** The PDF file the writing is saved into, or what to say instead; null = no row. */
    original: String? = null,
    onOriginal: () -> Unit = {},
    /** The panel's last part: [PageActions] of the page on screen, or of the canvas. */
    pageActions: @Composable (close: () -> Unit) -> Unit,
    compact: Boolean = false,
    /** The to-do panel: whether it's open, and its button. */
    tasksOpen: Boolean = false,
    onTasks: (() -> Unit)? = null,
    /** The Related notes panel: whether it's open, and its button. */
    relatedOpen: Boolean = false,
    onRelated: (() -> Unit)? = null,
    /** The list of highlights, notes and bookmarks: whether it's open, and its button. */
    marksOpen: Boolean = false,
    onMarks: (() -> Unit)? = null,
    /** Audio recordings: the microphone button (a red timer while recording) and whether its card is open. */
    record: RecordButtonUi? = null,
    /** Focus timer chip/button and portrait panel row. */
    focus: FocusTimerUi? = null,
    focusOpen: Boolean = false,
    onFocus: (() -> Unit)? = null,
    /** Side by side: another notebook (or side notes) next to this one. */
    splitOpen: Boolean = false,
    onSplit: () -> Unit = {},
    /** Hide my notes (PDFs only; null = no button). */
    notesHidden: Boolean = false,
    onNotesHidden: ((Boolean) -> Unit)? = null,
    /** "Find a feature": the list of what Openink can do. */
    onFeatures: () -> Unit = {},
    onLayers: (() -> Unit)? = null,
    /** The active layer or a prompt to create another. */
    layerSummary: String = "Organize your writing",
) {
    var panel by remember { mutableStateOf(false) }
    // Switching view-only from the panel closes it (the buttons move inline).
    LaunchedEffect(viewOnly) { panel = false }
    // Leaving view-only is one tap, also in portrait: there the buttons show too.
    val buttons = !compact || viewOnly
    LaunchedEffect(Spotlight.names) {
        if (Spotlight.cluster == Spotlight.Cluster.MORE || Spotlight.cluster == Spotlight.Cluster.RIGHT && !buttons) panel = true
    }
    val dot = splitOpen || notesHidden || tasksOpen || relatedOpen || marksOpen || (!buttons && night)
    Box {
        FloatingBar(dock = true) {
            BarLine(vertical = false, dock = true) {
                if (buttons) {
                    if (onFocus != null) EditorFocusTrigger(focus ?: FocusTimerUi(), open = focusOpen, onClick = onFocus)
                    if (record != null) RecordTrigger(record)
                    // Night mode: the document is shown dark. Also there in view-only (reading at night).
                    ClusterButton(Sym.DarkMode, if (night) "Night mode is on: tap to turn it off" else "Night mode", on = night) { onNight(!night) }
                    // View-only: highlighted while on; tapping it again brings the toolbar back.
                    ClusterButton(Sym.Visibility, if (viewOnly) "View only is on: tap to edit" else "View only", on = viewOnly) { onViewOnly(!viewOnly) }
                    BarDivider(vertical = false, dock = true)
                } else {
                    // What is running stays in sight.
                    if (record?.live != null) {
                        RecordTrigger(record)
                        BarDivider(vertical = false, dock = true)
                    }
                    if (focus != null && focus.status != FocusStatus.IDLE && onFocus != null) {
                        EditorFocusChip(focus, onClick = onFocus)
                        BarDivider(vertical = false, dock = true)
                    }
                }
                PanelTrigger(Sym.MoreHoriz, "More options", open = panel, dot = dot) { panel = !panel }
            }
        }
        if (panel) {
            ClusterPanel(alignEnd = true, width = 264.dp, onDismiss = { panel = false }) {
                if (!buttons) {
                    if (onFocus != null) {
                        val fSub = if (focus != null && focus.status != FocusStatus.IDLE) {
                            if (focus.status == FocusStatus.FOCUS_DONE || focus.status == FocusStatus.BREAK_OVER) focusChipLabel(focus)
                            else "${formatFocusClock(focus.remainingSeconds)} left · ${focus.phase.label}"
                        } else {
                            "Start ${focus?.focusMinutes ?: 25}-min session"
                        }
                        PanelRow(Sym.Timer, "Focus timer", fSub, chevron = true) { panel = false; onFocus() }
                    }
                    if (record != null) {
                        PanelRow(Sym.Mic, "Audio recording", if (record.live?.paused == true) "Paused" else if (record.live != null) "Recording now" else "Linked to your writing", chevron = true) { panel = false; record.onClick() }
                    }
                    PanelSwitchRow(Sym.DarkMode, "Night mode", "Dark paper & ink", night, onNight)
                    PanelSwitchRow(Sym.Visibility, "View only", "Lock edits & tools", viewOnly, onViewOnly)
                    CardDivider()
                }
                PanelSwitchRow(Sym.SplitscreenRight, "Side by side", "Notes or a notebook", splitOpen) { panel = false; onSplit() }
                if (onNotesHidden != null) PanelSwitchRow(Sym.Layers, "Hide my notes", "Show only the PDF", notesHidden) { panel = false; onNotesHidden(it) }
                CardDivider()
                if (onMarks != null) PanelRow(Sym.InkHighlighter, "Highlights & notes", "With bookmarks, in one list", chevron = true, dot = marksOpen) { panel = false; onMarks() }
                if (onTasks != null) PanelRow(Sym.Checklist, "Tasks", "To-dos of this notebook", chevron = true, dot = tasksOpen) { panel = false; onTasks() }
                if (onRelated != null) PanelRow(Sym.Hub, "Related notes", "Links & shared terms", chevron = true, dot = relatedOpen) { panel = false; onRelated() }
                // The page actions change the notebook, so view-only has none.
                if (!viewOnly) {
                    if (onLayers != null) PanelRow(Sym.Layers, "Layers", layerSummary, chevron = true) { panel = false; onLayers() }
                    PanelRow(Sym.IosShare, "Export", "PDF or pictures", chevron = true) { panel = false; onExport() }
                    if (original != null) PanelRow(Sym.PictureAsPdf, "Original PDF", original, chevron = true) { panel = false; onOriginal() }
                    CardDivider()
                    pageActions { panel = false }
                }
                CardDivider()
                PanelRow(Sym.TravelExplore, "Find a feature", "What Openink can do", chevron = true) { panel = false; onFeatures() }
            }
        }
    }
}

/** A cluster's panel button: `primarySoft` with a `primary` ring while its panel is open; a dot when something in it is on. */
@Composable
private fun PanelTrigger(sym: String, label: String, open: Boolean, dot: Boolean, onClick: () -> Unit) {
    val c = Oi.colors
    BarButton(
        onClick = onClick,
        name = label,
        modifier = if (open) Modifier.background(c.primarySoft, CircleShape).border(1.dp, c.primary, CircleShape) else Modifier,
    ) {
        Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
            SymIcon(sym, size = 20.dp, tint = if (open) c.onPrimarySoft else c.textMuted, contentDescription = label)
            if (dot && !open) {
                Box(Modifier.align(Alignment.TopStart).offset(x = 27.dp, y = 6.dp).size(7.dp).background(c.primary, CircleShape).border(1.5.dp, c.card, CircleShape))
            }
        }
    }
}

/** A cluster's panel: a 2.0 card just below the cluster, lined up with its outer edge. */
@Composable
internal fun ClusterPanel(alignEnd: Boolean, width: Dp, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val density = LocalDensity.current
    val room = 24.dp
    val provider = remember(alignEnd, density) {
        BelowCluster(alignEnd, gap = with(density) { 8.dp.roundToPx() }, pad = with(density) { room.roundToPx() })
    }
    val c = Oi.colors
    val shape = RoundedCornerShape(24.dp)
    Popup(popupPositionProvider = provider, onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
        Column(
            Modifier.padding(room).width(width)
                .shadow(18.dp, shape, ambientColor = Color.Black, spotColor = Color.Black)
                .clip(shape).background(c.card).border(1.dp, c.outline, shape)
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content,
        )
    }
}

private class BelowCluster(val alignEnd: Boolean, val gap: Int, val pad: Int) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val w = popupContentSize.width - 2 * pad
        val x = if (alignEnd) anchorBounds.right - w else anchorBounds.left
        return IntOffset(x.coerceIn(0, maxOf(0, windowSize.width - w)) - pad, anchorBounds.bottom + gap - pad)
    }
}

private val PanelTitle = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
private val TileTitle = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.Medium, fontSize = 13.sp)
private val PanelSub = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.Normal, fontSize = 11.sp)

/** Left panel: Stylus only (not in view-only), Pages / Search / Summarize / Notes tiles, Settings. */
@Composable
private fun LeftClusterPanel(
    viewOnly: Boolean, stylusOnly: Boolean, onStylusOnly: (Boolean) -> Unit, updateWaiting: Boolean, pagesLabel: String?,
    onPages: (() -> Unit)?, onSearch: () -> Unit, onSummarize: () -> Unit, onSettings: () -> Unit,
    notebookId: String, onOpenNotebook: (String) -> Unit,
) {
    val c = Oi.colors
    if (!viewOnly) {
        val shape = RoundedCornerShape(16.dp)
        Row(
            Modifier.spotlight("Stylus only", shape).fillMaxWidth().height(58.dp).clip(shape)
                .background(if (stylusOnly) c.primarySoft else c.field)
                .then(if (stylusOnly) Modifier.border(1.dp, c.primary, shape) else Modifier)
                .clickable { onStylusOnly(!stylusOnly) }
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(c.card), contentAlignment = Alignment.Center) {
                SymIcon(if (stylusOnly) Sym.DoNotTouch else Sym.TouchApp, size = 20.dp, tint = if (stylusOnly) c.onPrimarySoft else c.textMuted)
            }
            Column(Modifier.weight(1f)) {
                Text("Stylus only", style = PanelTitle, color = if (stylusOnly) c.onPrimarySoft else c.text)
                Text(if (stylusOnly) "Fingers scroll only" else "Fingers draw too", style = PanelSub.copy(fontSize = 11.5.sp), color = if (stylusOnly) c.onPrimarySoft else c.textMuted)
            }
            OiSwitch(stylusOnly, onStylusOnly)
        }
    }
    var picking by remember { mutableStateOf(false) }
    val tiles = buildList<@Composable (Modifier) -> Unit> {
        if (onPages != null) add { m -> PanelTile(m, Sym.ThumbnailBar, "Pages", pagesLabel ?: "Page manager", onPages) }
        add { m -> PanelTile(m, Sym.Search, "Search", "Find in note", onSearch) }
        add { m -> PanelTile(m, Sym.AutoAwesome, "Summarize", "AI summary", onSummarize) }
        if (onPages != null) add { m ->
            Box(m) {
                PanelTile(Modifier.fillMaxWidth(), Sym.MenuBook, "Notes", "Switch note") { picking = true }
                if (picking) NotebooksPicker(notebookId, onDismiss = { picking = false }, onPick = onOpenNotebook)
            }
        }
    }
    tiles.chunked(2).forEach { row ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { it(Modifier.weight(1f)) }
            if (row.size == 1) Spacer(Modifier.weight(1f))
        }
    }
    if (onPages == null) {
        // Canvas (no Pages): Search + Summarize side by side, Notes as a full row under them.
        Box {
            PanelRow(Sym.MenuBook, "Notes", "Switch note", chevron = true) { picking = true }
            if (picking) NotebooksPicker(notebookId, onDismiss = { picking = false }, onPick = onOpenNotebook)
        }
    }
    if (!viewOnly) {
        CardDivider()
        PanelRow(Sym.Settings, "Settings", "Screen, toolbar & pen", chevron = true, dot = updateWaiting, onClick = onSettings)
    }
}

/** A square-ish quick tile: icon, title, one line under it. */
@Composable
private fun PanelTile(modifier: Modifier, sym: String, title: String, sub: String, onClick: () -> Unit) {
    val c = Oi.colors
    Column(
        modifier.spotlight(title, RoundedCornerShape(14.dp)).height(82.dp).clip(RoundedCornerShape(14.dp)).background(c.field).clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SymIcon(sym, size = 20.dp, tint = c.textMuted)
        Column {
            Text(title, style = TileTitle, color = c.text, maxLines = 1)
            Text(sub, style = PanelSub, color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A full-width row: icon, title and line, then a dot and/or chevron. */
@Composable
private fun PanelRow(sym: String, title: String, sub: String, chevron: Boolean, dot: Boolean = false, onClick: () -> Unit) {
    val c = Oi.colors
    Row(
        Modifier.spotlight(title, RoundedCornerShape(14.dp)).fillMaxWidth().height(54.dp).clip(RoundedCornerShape(14.dp)).background(c.field).clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SymIcon(sym, size = 20.dp, tint = c.textMuted)
        Column(Modifier.weight(1f)) {
            Text(title, style = TileTitle, color = c.text, maxLines = 1)
            Text(sub, style = PanelSub, color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (dot) Box(Modifier.size(7.dp).background(c.primary, CircleShape))
        if (chevron) SymIcon(Sym.ChevronRight, size = 18.dp, tint = c.textFaint)
    }
}

/** A row with a switch (night mode, view only). */
@Composable
private fun PanelSwitchRow(sym: String, title: String, sub: String, on: Boolean, onChange: (Boolean) -> Unit) {
    val c = Oi.colors
    Row(
        Modifier.spotlight(title, RoundedCornerShape(14.dp)).fillMaxWidth().height(56.dp).clip(RoundedCornerShape(14.dp)).background(c.field).clickable { onChange(!on) }
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SymIcon(sym, size = 20.dp, tint = if (on) c.primary else c.textMuted)
        Column(Modifier.weight(1f)) {
            Text(title, style = PanelTitle, color = c.text)
            Text(sub, style = PanelSub.copy(fontSize = 11.5.sp), color = c.textMuted)
        }
        OiSwitch(on, onChange)
    }
}

// ---- Toolbar state ------------------------------------------------------------------------------

/** State and actions the toolbar needs. Grouped so the call site stays readable. */
internal class ToolbarState(
    val tool: Tool, val onTool: (Tool) -> Unit,
    /** The pen's button (or eraser end) is erasing right now: the eraser lights up, the tool stays picked. */
    val penErasing: Boolean,
    val color: Color, val onColor: (Color) -> Unit,
    /** Preset pen colours; they follow the paper colour (light inks on dark paper). */
    val palette: List<Color>,
    /** Which of the user's ink palettes [palette] is (light or dark paper), for its pencil (edit) button. */
    val paletteId: PaletteId,
    val widths: Map<WidthKind, WidthPresets>, val onWidths: (WidthKind, WidthPresets) -> Unit,
    /** Which pen the pen tool draws with, each with its own colour and widths, and the calligraphy pen's nib. */
    val penType: PenType, val onPenType: (PenType) -> Unit,
    val penColor: (PenType) -> Color,
    val nibAngle: Int, val onNibAngle: (Int) -> Unit,
    /** Saved pens: the list and changing it, switching to one, and its colour on this paper. */
    val favouritePens: List<FavouritePen>, val onFavouritePens: (List<FavouritePen>) -> Unit,
    val onFavouritePen: (FavouritePen) -> Unit, val favouriteColor: (FavouritePen) -> Color,
    /** The pen as it is now, the way it would be saved. */
    val penInUse: FavouritePen,
    /** The ballpoint's line pattern (solid, dashed, long dash, dotted). */
    val lineStyle: LineStyle, val onLineStyle: (LineStyle) -> Unit,
    /** The page on screen is shown in night mode: colour swatches show what ink will look like. */
    val night: Boolean,
    val eraserMode: EraserMode, val onEraserMode: (EraserMode) -> Unit,
    val eraserSize: EraserSize, val onEraserSize: (EraserSize) -> Unit,
    /** App settings shown on the pen and eraser cards (also in the notebook's Settings panel). */
    val scribbleToErase: Boolean, val onScribbleToErase: (Boolean) -> Unit,
    /** How much the pen in use follows pressure (see [io.github.parthkinkar.openink.canvas.PenPressure]). */
    val onPenPressure: (Int) -> Unit,
    /** For the pen card's test sheet: the page's zoom now, and whether fingers draw. */
    val pixelsPerPoint: () -> Float, val fingersDraw: Boolean,
    val straightHighlighter: Boolean, val onStraightHighlighter: (Boolean) -> Unit,
    val holdToStraighten: Boolean, val onHoldToStraighten: (Boolean) -> Unit,
    /** 0 (off) to 10. */
    val penSmoothing: Int, val onPenSmoothing: (Int) -> Unit,
    val eraserBackToPen: Boolean, val onEraserBackToPen: (Boolean) -> Unit,
    val eraserGrows: Boolean, val onEraserGrows: (Boolean) -> Unit,
    /** "Clear current page" / "Clear canvas" on the eraser card (asks first). */
    val clearLabel: String, val onClear: () -> Unit,
    val selectMode: SelectMode, val onSelectMode: (SelectMode) -> Unit,
    /** What the eraser takes and the lasso picks up. */
    val eraserFilter: TargetFilter, val onEraserFilter: (TargetFilter) -> Unit,
    val lassoFilter: TargetFilter, val onLassoFilter: (TargetFilter) -> Unit,
    /** The lasso picks everything it touches. */
    val lassoTouch: Boolean, val onLassoTouch: (Boolean) -> Unit,
    /** Shared layer scope, null for the ordinary Notes-only editing path. */
    val layerScope: io.github.parthkinkar.openink.model.LayerScope? = null,
    val onLayerScope: (io.github.parthkinkar.openink.model.LayerScope) -> Unit = {},
    /** The lasso's next loop takes a picture. */
    val shotMode: Boolean, val onShotMode: (Boolean) -> Unit,
    /** The lasso picks up locked things too. */
    val lassoLocked: Boolean, val onLassoLocked: (Boolean) -> Unit,
    /** Two quick taps on a tool ([onToolSettings]) open its settings card; [settingsFor] is the tool until the card is there. */
    val settingsFor: ToolId?, val onSettingsShown: () -> Unit, val onToolSettings: (ToolId, IntRect?) -> Unit,
    /** Where that tool's button is in the window: its card opens right there. */
    val settingsAt: IntRect?,
    val shapeKind: ShapeKind, val onShapeKind: (ShapeKind) -> Unit,
    /** The last one picked that isn't pinned; it stays after the pinned shapes in the bar. */
    val recentShape: ShapeKind?,
    val shapeLineStyle: LineStyle, val onShapeLineStyle: (LineStyle) -> Unit,
    val shapeFill: Int?, val shapeBorder: Boolean, val onShapeColours: (ShapeColours) -> Unit,
    /** The pinned shapes on the bar in the user's order, and which shapes keep their own look. */
    val shapePins: List<ShapeKind>, val onShapePins: (List<ShapeKind>) -> Unit,
    val shapeMemory: ShapeMemory, val onShapeMemory: (ShapeMemory) -> Unit,
    val textStyle: TextStyleChoice, val onTextStyle: (TextStyleChoice) -> Unit,
    /** Checkbox lines for the text box being typed in (null when none is open). */
    val onTextChecklist: (() -> Unit)? = null, val textChecklist: Boolean = false,
    /** Link the active text box to another note or page. */
    val onTextLink: (() -> Unit)? = null,
    /** Text has its own colour, so typing in red doesn't turn the pen red. */
    val textColor: Color, val onTextColor: (Color) -> Unit,
    /** The laser pointer's mode, size and colour (its own colour, not the pen's). */
    val laser: LaserSettings, val onLaser: (LaserSettings) -> Unit,
    /** How new sticky notes look (and the note being typed in). */
    val sticky: StickyStyle, val onSticky: (StickyStyle) -> Unit,
    /** The ruler (an add-on to any tool), its live angle, and whether the options bar shows its settings. */
    val ruler: RulerState, val onRuler: (RulerState) -> Unit,
    val rulerAngle: Float,
    val rulerBar: Boolean, val onRulerBar: (Boolean) -> Unit,
    /** How new tables look; Insert puts one in the middle of the screen. */
    val tape: TapeStyle, val onTape: (TapeStyle) -> Unit,
    val tableStyle: TableStyle, val onTableStyle: (TableStyle) -> Unit, val onInsertTable: () -> Unit,
    /** The clipboard card: what was copied in Openink, newest first. */
    val clipEntries: List<ClipEntry>,
    val clipThumb: (ClipEntry) -> java.io.File,
    val onClipPaste: (ClipEntry) -> Unit, val onClipDelete: (ClipEntry) -> Unit, val onClipClear: () -> Unit,
    val optionsOpen: Boolean, val onToggleOptions: () -> Unit,
    val canPaste: Boolean, val onPaste: () -> Unit,
    val canUndo: Boolean, val canRedo: Boolean,
    val onUndo: () -> Unit, val onRedo: () -> Unit,
    /** Stickers and saved elements: their bar or panel is open. A tap shows or hides the bar, a second quick one opens the panel. */
    val elementsOpen: Boolean, val onElements: () -> Unit, val onElementsPanel: () -> Unit,
    /** The library's bar, in place of the tool's settings (null: not open). Gets whether it's vertical. */
    val elementsBar: (@Composable (Boolean) -> Unit)?,
    /** The Image card: Android's photo picker, or the picture on Android's clipboard. */
    val onInsertImage: () -> Unit,
    val canPasteImage: () -> Boolean, val onPasteImage: () -> Unit,
)

// ---- Tool dock ----------------------------------------------------------------------------------

@Composable
internal fun Toolbar(
    state: ToolbarState,
    tools: List<ToolId>,
    vertical: Boolean,
    /** Arrow icons ([Sym]) for the settings bar: shown while it's closed / open (they point where it opens). */
    arrowClosed: String,
    arrowOpen: String,
    /** Hovering over a tool shows its settings (null: switched off). */
    toolHover: HoverOpen<Tool>? = null,
) = with(state) {
    val c = Oi.colors
    val taps = remember { DoubleTap() }
    val spots = remember { HashMap<ToolId, LayoutCoordinates>() }
    fun spot(id: ToolId) = spots[id]?.takeIf { it.isAttached }?.boundsInWindow()?.roundToIntRect()
    val area = if (toolHover == null) Modifier else Modifier.penHover(onOver = { toolHover.enter(HoverArea.BAR) }, onLeft = { toolHover.leave(HoverArea.BAR) })
    FloatingBar(dock = true, area) {
        BarLine(vertical, dock = true) {
            BarButton(onClick = onUndo, enabled = canUndo, name = "Undo") {
                SymIcon(Sym.Undo, size = 20.dp, tint = if (canUndo) c.textMuted else c.textFaint, contentDescription = "Undo")
            }
            BarButton(onClick = onRedo, enabled = canRedo, name = "Redo") {
                SymIcon(Sym.Redo, size = 20.dp, tint = if (canRedo) c.textMuted else c.textFaint, contentDescription = "Redo")
            }
            BarDivider(vertical, dock = true)

            // Tools in the user's order (Settings → Toolbar), hidden ones left out.
            for (id in tools) {
                val mode = id.canvasTool()
                when (id) {
                    ToolId.CLIPBOARD -> {
                        var open by remember { mutableStateOf(false) }
                        Box {
                            ToolButton(id.label, selected = open, onClick = { open = taps.isSecond(id) || !open }) { outline -> ToolGlyph(id, outline) }
                            if (open) {
                                // The second of two quick taps on the button lands beside the card: that doesn't close it.
                                ToolSettingsPopup("Clipboard", Sym.ContentPaste, vertical, onDismiss = { if (!taps.isSecond(id)) open = false }) {
                                    ClipboardCardContent(
                                        clipEntries, clipThumb,
                                        onPaste = { open = false; onClipPaste(it) },
                                        onDelete = onClipDelete, onClear = onClipClear,
                                    )
                                }
                            }
                        }
                    }
                    ToolId.IMAGE -> {
                        var open by remember { mutableStateOf(false) }
                        Box {
                            ToolButton(id.label, selected = open, onClick = { open = taps.isSecond(id) || !open }) { outline -> ToolGlyph(id, outline) }
                            if (open) {
                                ToolSettingsPopup("Insert image", Sym.AddPhotoAlternate, vertical, onDismiss = { if (!taps.isSecond(id)) open = false }) {
                                    ImageCardContent(
                                        canPaste = remember { canPasteImage() },
                                        onChoose = { open = false; onInsertImage() },
                                        onPaste = { open = false; onPasteImage() },
                                    )
                                }
                            }
                        }
                    }
                    ToolId.ELEMENTS -> ToolButton(id.label, selected = elementsOpen, onClick = { if (taps.isSecond(id)) onElementsPanel() else onElements() }) { outline -> ToolGlyph(id, outline) }
                    // An add-on, not a tool: it's shown or put away, whatever the tool.
                    ToolId.RULER -> ToolButton(id.label, selected = ruler.on, modifier = Modifier.onGloballyPositioned { spots[id] = it }, onClick = {
                        if (taps.isSecond(id)) { onToolSettings(id, spot(id)); return@ToolButton }
                        onRuler(ruler.copy(on = !ruler.on))
                        if (!ruler.on) onRulerBar(true)
                    }) { outline -> ToolGlyph(id, outline) }
                    else -> {
                        val eraser = ToolId.ERASER in tools
                        val current = mode != null && tool == mode
                        // With the eraser hidden from the toolbar, the current tool's button shows it.
                        val selected = if (penErasing && eraser) id == ToolId.ERASER else current
                        ToolButton(
                            id.label, selected, onClick = {
                                val second = taps.isSecond(id)
                                if (mode != null) { onTool(mode); if (second) onToolSettings(id, spot(id)) }
                            },
                            peeked = mode != null && toolHover?.shown == mode,
                            // Without its name, which would lie over the settings.
                            showName = toolHover == null,
                            modifier = if (toolHover == null || mode == null) Modifier.onGloballyPositioned { spots[id] = it }
                            else Modifier.onGloballyPositioned { spots[id] = it }.penHover(onOver = { toolHover.over(mode) }, onLeft = { toolHover.left(mode) }),
                        ) { outline ->
                            ToolGlyph(if (penErasing && !eraser && current) ToolId.ERASER else id, outline)
                        }
                    }
                }
            }
            BarDivider(vertical, dock = true)
            // The current tool's settings live in a second bar, opened with this arrow.
            BarButton(onClick = onToggleOptions, name = if (optionsOpen) "Hide tool settings" else "Show tool settings") {
                Box(
                    Modifier.size(32.dp).clip(CircleShape).background(if (optionsOpen) c.primarySoft else Color.Transparent),
                    contentAlignment = Alignment.Center,
                ) {
                    SymIcon(
                        if (optionsOpen) arrowOpen else arrowClosed, size = 20.dp,
                        tint = if (optionsOpen) c.onPrimarySoft else c.textMuted,
                        contentDescription = if (optionsOpen) "Hide tool settings" else "Show tool settings",
                    )
                }
            }
        }
    }
}

/** Tells the second of two quick taps on the same tool. The first one isn't held up: it picks the tool at once. */
internal class DoubleTap(private val now: () -> Long = android.os.SystemClock::uptimeMillis) {
    private var tool: ToolId? = null
    private var at = 0L

    fun isSecond(id: ToolId): Boolean {
        val t = now()
        val second = id == tool && t - at <= WITHIN_MS
        tool = if (second) null else id // a third tap starts anew
        at = t
        return second
    }

    private companion object { const val WITHIN_MS = 400L }
}

/** A small patterned tape strip, not an eye/visibility icon. */
@Composable
internal fun TapeGlyph(outline: Color, fill: Color, glyphSize: Dp = 23.dp) {
    Canvas(Modifier.size(glyphSize)) {
        val w = size.width
        val h = size.height
        val tape = androidx.compose.ui.graphics.Path().apply {
            moveTo(w * .08f, h * .25f); lineTo(w * .22f, h * .33f)
            lineTo(w * .36f, h * .25f); lineTo(w * .50f, h * .33f)
            lineTo(w * .64f, h * .25f); lineTo(w * .78f, h * .33f)
            lineTo(w * .92f, h * .25f); lineTo(w * .92f, h * .75f)
            lineTo(w * .78f, h * .67f); lineTo(w * .64f, h * .75f)
            lineTo(w * .50f, h * .67f); lineTo(w * .36f, h * .75f)
            lineTo(w * .22f, h * .67f); lineTo(w * .08f, h * .75f); close()
        }
        drawPath(tape, fill)
        drawPath(tape, outline, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.3.dp.toPx()))
        for (x in listOf(.26f, .50f, .74f)) {
            val cx = w * x
            val cy = h * .50f
            val d = w * .065f
            drawLine(outline, androidx.compose.ui.geometry.Offset(cx - d, cy), androidx.compose.ui.geometry.Offset(cx + d, cy), 1.dp.toPx())
            drawLine(outline, androidx.compose.ui.geometry.Offset(cx, cy - d), androidx.compose.ui.geometry.Offset(cx, cy + d), 1.dp.toPx())
        }
    }
}

/** A tool's toolbar icon; [outline] is its line colour. */
@Composable
private fun ToolbarState.ToolGlyph(id: ToolId, outline: Color) {
    when (id) {
        ToolId.PEN -> PenTypeIcon(penType, outline, color.inkAt(night))
        ToolId.HIGHLIGHTER -> HighlighterIcon(outline, color.inkAt(night))
        ToolId.ERASER -> FilterDot(eraserFilter != TargetFilter.ERASER_START && eraserFilter != TargetFilter.ERASER_DEFAULT, warn = eraserFilter.mask and TargetFilter.PROTECTED.mask != 0) {
            EraserIcon(outline, accent = Color(0xFFF08CA0))
        }
        ToolId.LASSO -> FilterDot(!lassoFilter.isAll, warn = false) { LassoIcon(outline) }
        ToolId.TAPE -> TapeGlyph(outline, Color(tape.color or 0xFF000000.toInt()).fillAt(night))
        ToolId.SHAPE -> SymIcon(Sym.Category, size = 21.dp, tint = outline)
        ToolId.TEXT -> SymIcon(Sym.TextFields, size = 21.dp, tint = outline)
        ToolId.LASER -> LaserIcon(outline, Color(laser.colorArgb))
        ToolId.STICKY -> StickyIcon(outline, Color(sticky.fillArgb))
        ToolId.RULER -> RulerKindIcon(ruler.kind, outline)
        ToolId.CLIPBOARD -> SymIcon(Sym.ContentPaste, size = 20.dp, tint = outline)
        ToolId.TABLE -> SymIcon(Sym.TableChart, size = 20.dp, tint = outline)
        ToolId.SPACE -> SymIcon(Sym.Expand, size = 21.dp, tint = outline)
        ToolId.ELEMENTS -> SymIcon(Sym.Widgets, size = 21.dp, tint = outline)
        ToolId.IMAGE -> SymIcon(Sym.AddPhotoAlternate, size = 21.dp, tint = outline)
    }
}

/** A tool in the dock: 40 dp, `primarySoft` with a `primary` ring when selected. */
@Composable
private fun ToolButton(
    label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier,
    /** The pen hovers over it and its settings show. */
    peeked: Boolean = false, showName: Boolean = true,
    icon: @Composable (Color) -> Unit,
) {
    val c = Oi.colors
    val glow by animateFloatAsState(if (selected) 1f else 0f, tween(140), label = "tool")
    BarButton(
        onClick = onClick,
        name = label.takeIf { showName },
        modifier = modifier
            .spotlight(label, CircleShape)
            .then(if (peeked && !selected) Modifier.background(c.field, CircleShape) else Modifier)
            .then(if (glow > 0f) Modifier.background(c.primarySoft.copy(alpha = glow), CircleShape).border(1.dp, c.primary.copy(alpha = glow), CircleShape) else Modifier)
            .semantics { contentDescription = label },
    ) {
        icon(if (selected) c.onPrimarySoft else c.text)
    }
}

// ---- Settings bar -------------------------------------------------------------------------------

/**
 * The bar next to the toolbar. With the ruler out, it shows either the ruler's settings, with a
 * round button showing the current tool (tap: that tool's settings), or the tool's settings with
 * a round ruler button (tap: back to the ruler's).
 */
@Composable
internal fun ToolOptionsBar(state: ToolbarState, vertical: Boolean) = with(state) {
    if (elementsBar != null) { elementsBar.invoke(vertical); return@with }
    val toolOptions: @Composable () -> Unit = {
        BoxWithConstraints { CurrentToolOptions(state, vertical, room = if (vertical) maxHeight else maxWidth) }
    }
    if (!ruler.on) { toolOptions(); return@with }
    val content: @Composable () -> Unit = {
        if (rulerBar) {
            val current = ToolId.entries.firstOrNull { it.canvasTool() == tool }
            RoundBarButton("Show ${current?.label ?: "tool"} settings", onClick = { onRulerBar(false) }) {
                if (current != null) ToolGlyph(current, Oi.colors.text)
            }
            if (vertical) Spacer(Modifier.height(6.dp)) else Spacer(Modifier.width(6.dp))
            RulerOptions(state, vertical)
        } else {
            RoundBarButton("Show ruler settings", onClick = { onRulerBar(true) }) {
                RulerKindIcon(ruler.kind, Oi.colors.text)
            }
            if (vertical) Spacer(Modifier.height(6.dp)) else Spacer(Modifier.width(6.dp))
            toolOptions()
        }
    }
    if (vertical) Column(horizontalAlignment = Alignment.CenterHorizontally) { content() }
    else Row(verticalAlignment = Alignment.CenterVertically) { content() }
}

/** The ruler's "satellite": a round 44-dp bubble beside its bar. */
@Composable
private fun RoundBarButton(label: String, onClick: () -> Unit, icon: @Composable () -> Unit) {
    val c = Oi.colors
    Box(
        Modifier.hoverName(label).size(44.dp).shadow(10.dp, CircleShape, ambientColor = Color.Black, spotColor = Color.Black)
            .clip(CircleShape).background(c.card).border(1.dp, c.outline, CircleShape)
            .clickable(onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { icon() }
}

/** The ruler's settings bar: kind, live angle (tap for exact angles), ⚙ card. */
@Composable
private fun RulerOptions(state: ToolbarState, vertical: Boolean) = with(state) {
    var card by remember { mutableStateOf(false) }
    var near by remember { mutableStateOf<IntRect?>(null) }
    LaunchedEffect(settingsFor) { if (settingsFor == ToolId.RULER) { near = settingsAt; card = true; onSettingsShown() } }
    FloatingBar {
        BarLine(vertical) {
            RulerKind.entries.forEach { k ->
                BarChoice(k.label, selected = ruler.kind == k, onClick = { onRuler(ruler.copy(kind = k)) }) { tint -> RulerKindIcon(k, tint) }
            }
            RulerAngleButton(rulerAngle, vertical) { onRuler(ruler.copy(angle = it)) }
            BarDivider(vertical)
            Box {
                ToolSettingsButton(open = card) { near = null; card = !card }
                if (card) ToolSettingsPopup("Ruler", Sym.Straighten, vertical, onDismiss = { card = false }, near = near) { RulerSettingsContent(ruler, onRuler) }
            }
        }
    }
}

/** Settings of the current tool (colours, sizes, modes), in their own bar next to the toolbar, which can be [room] long. */
@Composable
private fun CurrentToolOptions(state: ToolbarState, vertical: Boolean, room: Dp) = with(state) {
    // The colour wheel edits the pen colour, or the text colour for the text tool.
    var pickingColor by remember { mutableStateOf(false) }
    // The tool's settings card (⚙ at the end of the bar); closed when the tool changes.
    var card by remember(tool) { mutableStateOf(false) }
    // Or by two quick taps on the tool: then it's beside that button.
    var near by remember(tool) { mutableStateOf<IntRect?>(null) }
    LaunchedEffect(settingsFor, tool) { if (settingsFor != null && settingsFor.canvasTool() == tool) { near = settingsAt; card = true; onSettingsShown() } }
    val current = if (tool == Tool.TEXT) textColor else color
    val pick = if (tool == Tool.TEXT) onTextColor else onColor

    // The pencil after the colours edits the ink palette (shared by pen, highlighter, shapes and text).
    val inkEdit = remember(paletteId, tool) { PaletteEdit(paletteId) }

    @Composable
    fun colours(limit: Int = Int.MAX_VALUE) {
        // While editing, every colour shows (the text bar normally shows the first 3).
        // No colour is picked while new shapes have no border.
        val picked = current.takeIf { tool != Tool.SHAPE || shapeBorder || !ShapeOutlines.fillable(shapeKind) }
        PaletteItems(inkEdit, picked, pick, size = 30.dp, dot = 18.dp, night = night, limit = limit) {
            ColorWheelButton(current.inkAt(night), custom = picked != null && picked !in palette.take(limit)) { pickingColor = true }
        }
    }

    /** The ⚙ button and its card. */
    @Composable
    fun tune(title: String, sym: String, pinned: (@Composable () -> Unit)? = null, content: @Composable () -> Unit) {
        Box {
            ToolSettingsButton(open = card) { near = null; card = !card }
            if (card) ToolSettingsPopup(title, sym, vertical, onDismiss = { card = false }, pinned = pinned, near = near) { content() }
        }
    }

    // For the cards' test sheets: the page on screen looks dark.
    val darkPaper = night || paletteId == PaletteId.INK_DARK
    FloatingBar {
        val penSettings: (@Composable () -> Unit)? = if (tool != Tool.PEN) null else {
            {
                val kind = penType.kind
                tune(penType.label, Sym.InkPen, pinned = {
                    PenTestSheet(penInUse, color.inkAt(night), darkPaper, remember { pixelsPerPoint() }, fingersDraw, penSmoothing, holdToStraighten, scribbleToErase)
                }) {
                    PenCardContent(
                        penInUse, onNibAngle, onPenPressure,
                        color, night, palette, paletteId, onColor, widths.getValue(kind), { onWidths(kind, it) },
                        lineStyle, onLineStyle, scribbleToErase, onScribbleToErase,
                        holdToStraighten, onHoldToStraighten, penSmoothing, onPenSmoothing,
                    )
                }
            }
        }
        val shapeSettings: (@Composable () -> Unit)? = if (tool != Tool.SHAPE) null else {
            {
                tune("Shapes", Sym.Category) {
                    ShapesCardContent(
                        shapeKind, onShapeKind, color, night, palette, paletteId, onColor, widths.getValue(WidthKind.SHAPE), { onWidths(WidthKind.SHAPE, it) },
                        shapeLineStyle, onShapeLineStyle, shapeFill, shapeBorder, onShapeColours,
                        shapePins, onShapePins, shapeMemory, onShapeMemory,
                    )
                }
            }
        }
        BarLine(vertical, end = penSettings ?: shapeSettings) {
            when (tool) {
                Tool.PEN -> {
                    val kind = penType.kind
                    PenPill(state, vertical)
                    if (penType == PenType.BALLPOINT) LineStylePill(lineStyle, vertical, onLineStyle)
                    BarDivider(vertical)
                    colours()
                    BarDivider(vertical)
                    // Keyed, so an open width slider can't carry over to the other tool or pen.
                    key(kind) { WidthDots(kind, widths.getValue(kind), vertical) { onWidths(kind, it) } }
                    BarDivider(vertical)
                    if (favouritePens.isNotEmpty()) {
                        FavouritePens(state)
                        BarDivider(vertical)
                    }
                }
                Tool.HIGHLIGHTER -> {
                    colours()
                    BarDivider(vertical)
                    key(WidthKind.HIGHLIGHTER) { WidthDots(WidthKind.HIGHLIGHTER, widths.getValue(WidthKind.HIGHLIGHTER), vertical) { onWidths(WidthKind.HIGHLIGHTER, it) } }
                    BarDivider(vertical)
                    tune("Highlighter", Sym.Draw, pinned = {
                        HighlighterTestSheet(color.inkAt(night), widths.getValue(WidthKind.HIGHLIGHTER).current, darkPaper, remember { pixelsPerPoint() }, fingersDraw, straightHighlighter, holdToStraighten)
                    }) {
                        HighlighterCardContent(
                            color, night, palette, paletteId, onColor, widths.getValue(WidthKind.HIGHLIGHTER), { onWidths(WidthKind.HIGHLIGHTER, it) },
                            straightHighlighter, onStraightHighlighter, holdToStraighten, onHoldToStraighten,
                        )
                    }
                }
                Tool.ERASER -> {
                    val places = placesInBar(room, barLength(buttons = 6, dividers = 4, listOf(segmentedLength("Partial", "Whole stroke", vertical))))
                    val short = vertical || places == 0
                    BarSegmented(
                        listOf(if (short) "Part" else "Partial", if (short) "Whole" else "Whole stroke"),
                        if (eraserMode == EraserMode.PARTIAL) 0 else 1, vertical,
                    ) { onEraserMode(if (it == 0) EraserMode.PARTIAL else EraserMode.STROKE) }
                    BarDivider(vertical)
                    EraserSize.entries.forEach { s -> EraserSizeButton(s, selected = s == eraserSize) { onEraserSize(s) } }
                    BarDivider(vertical)
                    BarSymChoice(Sym.InkPen, "Ink only", eraserFilter == TargetFilter.INK_ONLY, { onEraserFilter(eraserFilter.eraserMode(TargetFilter.INK_ONLY)) })
                    BarSymChoice(Sym.InkHighlighter, "Highlighter only", eraserFilter == TargetFilter.HIGHLIGHTER_ONLY, { onEraserFilter(eraserFilter.eraserMode(TargetFilter.HIGHLIGHTER_ONLY)) })
                    BarDivider(vertical)
                    TargetIcons("Eraser", eraserFilter, onEraserFilter, TargetFilter.ERASER_DEFAULT, places)
                    BarDivider(vertical)
                    tune("Eraser", Sym.InkEraser) {
                        EraserCardContent(eraserMode, onEraserMode, eraserSize, onEraserSize, eraserGrows, onEraserGrows, eraserBackToPen, onEraserBackToPen, eraserFilter, onEraserFilter, clearLabel, onClear, layerScope, onLayerScope)
                    }
                }
                Tool.LASSO -> {
                    val paste = if (vertical) 32.dp else 44.dp + textWidth("Paste")
                    val places = placesInBar(room, barLength(buttons = 4, dividers = 4, listOf(segmentedLength("Freehand", "Rectangle", vertical), paste)))
                    val short = vertical || places == 0
                    BarSegmented(
                        listOf(if (short) "Free" else "Freehand", if (short) "Rect" else "Rectangle"),
                        if (selectMode == SelectMode.FREEHAND) 0 else 1, vertical,
                    ) { onSelectMode(if (it == 0) SelectMode.FREEHAND else SelectMode.RECTANGLE) }
                    BarDivider(vertical)
                    BarSymChoice(Sym.TouchApp, "Select on touch", lassoTouch, { onLassoTouch(!lassoTouch) })
                    BarSymChoice(Sym.Lock, "Pick up locked things", lassoLocked, { onLassoLocked(!lassoLocked) })
                    BarSymChoice(Sym.Screenshot, "Screenshot", shotMode, { onShotMode(!shotMode) })
                    BarDivider(vertical)
                    BarPill(if (vertical) null else "Paste", Sym.ContentPaste, "Paste", enabled = canPaste, onClick = onPaste)
                    BarDivider(vertical)
                    TargetIcons("Lasso", lassoFilter, onLassoFilter, TargetFilter.LASSO_DEFAULT, places)
                    BarDivider(vertical)
                    // The lasso card can show the clipboard history in its place.
                    var history by remember { mutableStateOf(false) }
                    Box {
                        ToolSettingsButton(open = card) { near = null; card = !card; history = false }
                        if (card) {
                            if (history) {
                                ToolSettingsPopup("Clipboard", Sym.ContentPaste, vertical, onDismiss = { card = false }, near = near) {
                                    ClipboardCardContent(clipEntries, clipThumb, onPaste = { card = false; onClipPaste(it) }, onDelete = onClipDelete, onClear = onClipClear)
                                }
                            } else {
                                ToolSettingsPopup("Lasso select", Sym.LassoSelect, vertical, onDismiss = { card = false }, near = near) {
                                    LassoCardContent(selectMode, onSelectMode, lassoTouch, onLassoTouch, lassoLocked, onLassoLocked, lassoFilter, onLassoFilter, canPaste, onPaste = { card = false; onPaste() }, onOpenClipboard = { history = true }, layerScope = layerScope, onLayerScope = onLayerScope)
                                }
                            }
                        }
                    }
                }
                Tool.SHAPE -> {
                    val shapes = shapesInBar(recentShape, shapePins)
                    val shapeSpots = remember { HashMap<ShapeKind, LayoutCoordinates>() }
                    fun shapeSpot(k: ShapeKind) = shapeSpots[k]?.takeIf { it.isAttached }?.boundsInWindow()?.roundToIntRect()
                    fun pickOrToggle(k: ShapeKind) {
                        if (k == shapeKind) {
                            if (card) card = false else { near = shapeSpot(k); card = true }
                        } else {
                            onShapeKind(k)
                            card = false
                        }
                    }
                    ReorderItems(shapePins, vertical, onShapePins) { _, k ->
                        BarChoice(
                            k.label, selected = k == shapeKind,
                            modifier = Modifier.onGloballyPositioned { shapeSpots[k] = it },
                            onClick = { pickOrToggle(k) },
                        ) { tint -> ShapeKindIcon(k, tint) }
                    }
                    val extra = shapes.lastOrNull()?.takeIf { it !in shapePins }
                    if (extra != null) {
                        BarChoice(
                            extra.label, selected = extra == shapeKind,
                            modifier = Modifier.onGloballyPositioned { shapeSpots[extra] = it },
                            onClick = { pickOrToggle(extra) },
                        ) { tint -> ShapeKindIcon(extra, tint) }
                    }
                    BarDivider(vertical)
                    colours(limit = coloursInShapeBar(room, shapes.size))
                    BarDivider(vertical)
                    WidthDots(WidthKind.SHAPE, widths.getValue(WidthKind.SHAPE), vertical) { onWidths(WidthKind.SHAPE, it) }
                    BarDivider(vertical)
                }
                Tool.TEXT -> {
                    TextOptions(textStyle, onTextStyle, colours = { colours(limit = 3) }, vertical = vertical, onChecklist = onTextChecklist, checklist = textChecklist, onLinkToNote = onTextLink)
                    BarDivider(vertical)
                    tune("Text box", Sym.TextFields) { TextCardContent(textStyle, onTextStyle, textColor, night, palette, paletteId, onTextColor) }
                }
                Tool.LASER -> {
                    // Laser colours are bright and never follow night mode: it's light, not ink.
                    ColorDot(Color(laser.colorArgb), selected = false) { card = true }
                    BarDivider(vertical)
                    LaserMode.entries.forEach { m ->
                        BarChoice("Laser: ${m.label}", selected = laser.mode == m, onClick = { onLaser(laser.copy(mode = m)) }) { tint ->
                            LaserModeIcon(m, tint)
                        }
                    }
                    BarDivider(vertical)
                    tune("Laser pointer", Sym.Flare, pinned = { LaserTestSheet(laser, darkPaper, fingersDraw) }) { LaserSettingsContent(laser, onLaser) }
                }
                Tool.TABLE -> {
                    TableToolOptions(tableStyle, onTableStyle, vertical, onOpenCard = { card = true }, onInsert = onInsertTable)
                    BarDivider(vertical)
                    tune("Table", Sym.TableChart) { TableSettingsContent(tableStyle, onTableStyle) }
                }
                Tool.TAPE -> {
                    val colors = listOf(0xFFF2C94C, 0xFFF08CA0, 0xFF92C9F4, 0xFF8ED1A6, 0xFF303046).map { it.toInt() }
                    colors.forEach { argb ->
                        ColorDot(Color(argb).fillAt(night), tape.color == argb) { onTape(tape.copy(color = argb)) }
                    }
                    ColorWheelButton(Color(tape.color).fillAt(night), custom = tape.color !in colors) { pickingColor = true }
                    BarDivider(vertical)
                    BarSegmented(TapePattern.entries.map { it.label }, tape.pattern.ordinal, vertical) {
                        onTape(tape.copy(pattern = TapePattern.entries[it]))
                    }
                    BarDivider(vertical)
                    tune("Tape", Sym.VisibilityOff) {
                        Text("Thickness  ${tape.thickness.toInt()} pt", color = Oi.colors.text, style = BarTextStrong)
                        OiSlider((tape.thickness - 4f) / 68f, { onTape(tape.copy(thickness = 4f + 68f * it)) }, Modifier.fillMaxWidth())
                        Text("Drag to cover. Tap or hover to fade and reveal the answer. Exports keep the cover but still contain the answer.", color = Oi.colors.textMuted, style = BarText)
                    }
                }
                Tool.SPACE -> {
                    // Nothing to set: only how it works.
                    if (vertical) SymIcon(Sym.SwapVert, size = 20.dp, tint = Oi.colors.textMuted, contentDescription = "Drag down to add space, up to close a gap")
                    else Text("Drag down to add space, up to close a gap", style = BarText, color = Oi.colors.textMuted, modifier = Modifier.padding(horizontal = 10.dp))
                }
                Tool.STICKY -> {
                    StickyOptions(sticky, onSticky, vertical, onOpenCard = { card = true })
                    BarDivider(vertical)
                    tune("Sticky note", Sym.StickyNote2) { StickySettingsContent(sticky, onSticky) }
                }
            }
        }
    }
    if (pickingColor) {
        if (tool == Tool.TAPE) ColorPickerDialog(
            initial = Color(tape.color),
            onPick = { onTape(tape.copy(color = it.toArgb() or 0xFF000000.toInt())) },
            onDismiss = { pickingColor = false },
        ) else ColorPickerDialog(initial = current.inkAt(night), onPick = { pick(it.pickedAt(night)) }, onDismiss = { pickingColor = false })
    }
}

// ---- Settings bar pieces ------------------------------------------------------------------------

private val BarText = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.Medium, fontSize = 12.5.sp)
private val BarTextStrong = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp)

/** A 32-dp round choice in a settings bar (shape kinds, B / I / U, laser modes, ruler kinds). */
@Composable
internal fun BarChoice(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, icon: @Composable (Color) -> Unit) {
    val c = Oi.colors
    Box(
        modifier.hoverName(label).size(32.dp).clip(CircleShape)
            .then(if (selected) Modifier.background(c.primarySoft).border(1.dp, c.primary, CircleShape) else Modifier)
            .clickable(onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { icon(if (selected) c.onPrimarySoft else c.text) }
}

/** [BarChoice] with a Material Symbol. */
@Composable
internal fun BarSymChoice(sym: String, label: String, selected: Boolean, onClick: () -> Unit) {
    BarChoice(label, selected, onClick) { tint -> SymIcon(sym, size = 18.dp, tint = tint) }
}

/** A `field` pill with an icon and/or text ("Paste", "Insert", "1 pt"). */
@Composable
internal fun BarPill(
    text: String?, sym: String?, label: String, enabled: Boolean = true, onClick: () -> Unit,
    leading: (@Composable () -> Unit)? = null, trailingSym: String? = null,
) {
    val c = Oi.colors
    Row(
        Modifier.hoverName(label).height(32.dp).clip(RoundedCornerShape(16.dp)).background(c.field)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(start = if (text == null) 7.dp else 10.dp, end = if (text == null) 7.dp else 12.dp)
            .semantics { contentDescription = label },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val tint = if (enabled) c.text else c.textFaint
        leading?.invoke()
        if (sym != null) SymIcon(sym, size = 16.dp, tint = tint)
        if (text != null) Text(text, style = BarText, color = tint)
        if (trailingSym != null) SymIcon(trailingSym, size = 16.dp, tint = c.textMuted)
    }
}

/** Two or three text choices in one `field` pill (Partial | Whole stroke). Stacked in a vertical bar. */
@Composable
private fun BarSegmented(labels: List<String>, selected: Int, vertical: Boolean, onPick: (Int) -> Unit) {
    val c = Oi.colors
    val item: @Composable (Int, String) -> Unit = { i, l ->
        val on = i == selected
        Box(
            Modifier.height(26.dp).clip(RoundedCornerShape(13.dp)).background(if (on) c.primarySoft else Color.Transparent)
                .clickable { onPick(i) }.padding(horizontal = if (vertical) 6.dp else 12.dp),
            contentAlignment = Alignment.Center,
        ) { Text(l, style = if (on) BarTextStrong else BarText, color = if (on) c.onPrimarySoft else c.textMuted, fontSize = if (vertical) 11.sp else 12.5.sp) }
    }
    if (vertical) {
        Column(Modifier.clip(RoundedCornerShape(16.dp)).background(c.field).padding(3.dp), verticalArrangement = Arrangement.spacedBy(2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            labels.forEachIndexed { i, l -> item(i, l) }
        }
    } else {
        Row(Modifier.height(32.dp).clip(RoundedCornerShape(16.dp)).background(c.field).padding(3.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            labels.forEachIndexed { i, l -> item(i, l) }
        }
    }
}

/** How long [BarSegmented] is with two choices. */
@Composable
private fun segmentedLength(first: String, second: String, vertical: Boolean): Dp =
    if (vertical) 60.dp else 56.dp + textWidth(first) + textWidth(second)

@Composable
private fun textWidth(text: String): Dp {
    val width = rememberTextMeasurer().measure(text, BarTextStrong).size.width
    return with(LocalDensity.current) { width.toDp() }
}

/** The shape bar without its shapes and colours: wheel, pencil, widths, ⚙ and what's between them. */
private val ShapeBarRest = 245.dp
private const val FEWEST_COLOURS = 3

/** How many colours the bar shows beside this many [shapes], so that it fits in [room] where that's possible. */
internal fun coloursInShapeBar(room: Dp, shapes: Int): Int =
    ((room - ShapeBarRest - 36.dp * shapes) / 34.dp).toInt().coerceAtLeast(FEWEST_COLOURS)

/** The pen's line style: "— Solid" pill (just the sample in a vertical bar); tap for the four styles. */
@Composable
private fun LineStylePill(style: LineStyle, vertical: Boolean, onStyle: (LineStyle) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val c = Oi.colors
    Box {
        BarPill(
            if (vertical) null else style.label, null, "Line style: ${style.label}", onClick = { menu = true },
            leading = { LineStyleSample(style, c.text, width = if (vertical) 20.dp else 24.dp) },
        )
        OiMenu(expanded = menu, onDismiss = { menu = false }, width = 200.dp) {
            LineStyle.entries.forEach { s ->
                val on = s == style
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (on) c.primarySoft else Color.Transparent)
                        .clickable { onStyle(s); menu = false }.padding(horizontal = 12.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LineStyleSample(s, if (on) c.onPrimarySoft else c.text, width = 36.dp)
                    Spacer(Modifier.width(12.dp))
                    Text(s.label, style = OiType.Label.copy(fontSize = 14.5.sp), color = if (on) c.onPrimarySoft else c.text)
                }
            }
        }
    }
}

@Composable
private fun EraserSizeButton(size: EraserSize, selected: Boolean, onClick: () -> Unit) {
    val d = when (size) {
        EraserSize.SMALL -> 7.dp
        EraserSize.MEDIUM -> 14.dp
        EraserSize.LARGE -> 20.dp
    }
    BarChoice("${size.name.lowercase()} eraser", selected, onClick) { tint ->
        Box(Modifier.size(d).border(1.5.dp, tint, CircleShape))
    }
}

/** Opens the current tool's settings card; `primarySoft` while it's open. */
@Composable
private fun ToolSettingsButton(open: Boolean, onClick: () -> Unit) {
    val c = Oi.colors
    Box(
        Modifier.hoverName("Tool settings").size(32.dp).clip(CircleShape).background(if (open) c.primarySoft else c.field)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { SymIcon(Sym.Tune, size = 18.dp, tint = if (open) c.onPrimarySoft else c.textMuted, contentDescription = "Tool settings") }
}

/**
 * A colour swatch. [size] is the touch area (30 in bars, 28 on cards), [dot] the colour inside
 * it (default 60% of it). Picked: `primarySoft` with a `primary` ring and a white-edged dot.
 */
@Composable
internal fun ColorDot(color: Color, selected: Boolean, size: Dp = 30.dp, dot: Dp? = null, onClick: () -> Unit) {
    val c = Oi.colors
    val d = dot ?: (size * 0.6f)
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .then(if (selected) Modifier.background(c.primarySoft).border(1.5.dp, c.primary, CircleShape) else Modifier)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Box(Modifier.size(size * 0.68f).background(color, CircleShape).border(1.5.dp, Color.White, CircleShape))
        } else {
            // Thin ring so black ink stays visible on a dark bar.
            Box(
                Modifier.size(d).background(color, CircleShape)
                    .then(if (color.luminance() < 0.1f || color.luminance() > 0.9f) Modifier.border(1.dp, c.textFaint, CircleShape) else Modifier),
            )
        }
    }
}

/** Makes what shows night colours follow the settings of [NightMode], which the page itself is told about. */
internal object NightLook {
    var changes by mutableIntStateOf(0)
    inline fun <T> of(colour: () -> T): T { changes; return colour() }
}

/** How ink, shapes and text of this colour show on the page; the colour to store for one picked there. */
internal fun Color.inkAt(night: Boolean): Color = if (night && this != Color.Unspecified) NightLook.of { Color(NightMode.ink(toArgb())) } else this
internal fun Color.pickedAt(night: Boolean): Color = if (night) Color(NightMode.pickedInk(toArgb())) else this

/** How a surface of this colour (a text box's background, a note) shows on the page. */
internal fun Color.fillAt(night: Boolean): Color = if (night) NightLook.of { Color(NightMode.fill(toArgb())) } else this

/** Text on a fill of colour [fillArgb], as the document shows it. */
internal fun Color.onFillAt(night: Boolean, fillArgb: Int): Color = if (night) Color(NightMode.onFill(toArgb(), fillArgb)) else this

/** Asked before a page (or the canvas) is cleared or a page deleted. */
internal enum class PageConfirm { CLEAR, DELETE }

/**
 * The end of the ⋯ panel: template, folding of sticky notes, and small Clear and Delete buttons under
 * the number of the page they act on. [onConfirm] asks first ([PageConfirmDialog]).
 */
@Composable
internal fun PageActions(surface: InkSurfaceView, viewportTick: Int, close: () -> Unit, onTemplate: () -> Unit, onSaveTemplate: (pageId: String) -> Unit, onConfirm: (PageConfirm) -> Unit) {
    val c = Oi.colors
    val paged = surface as? PagedCanvasView
    val pages = paged?.pageCount() ?: 0
    Text(
        if (paged != null) "PAGE ${viewportTick.let { paged.currentPageIndex() + 1 }} OF $pages" else "CANVAS",
        style = OiType.Caps, color = c.textFaint, modifier = Modifier.padding(start = 4.dp),
    )
    PanelRow(Sym.Palette, if (paged != null) "Page template" else "Canvas template", if (paged != null) "Size, paper colour, lines" else "Paper colour, lines", chevron = true) { close(); onTemplate() }
    if (paged != null) PanelRow(Sym.NoteAdd, "Save page as template", "Reuse it for other pages", chevron = false) { close(); paged.currentPageId()?.let(onSaveTemplate) }
    val (open, folded) = remember { surface.stickyCounts() }
    if (open > 0) PanelRow(Sym.StickyNote2, "Fold all sticky notes", "Into small markers", chevron = false) { close(); surface.foldAllStickies(true) }
    if (folded > 0) PanelRow(Sym.StickyNote2, "Open all sticky notes", if (folded == 1) "1 is folded" else "$folded are folded", chevron = false) { close(); surface.foldAllStickies(false) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SmallAction(Sym.InkEraser, if (paged != null) "Clear page" else "Clear canvas", c.text, (surface as? InfiniteCanvasView)?.isEmpty() != true) { close(); onConfirm(PageConfirm.CLEAR) }
        if (paged != null) SmallAction(Sym.Delete, "Delete page", c.danger, pages > 1) { close(); onConfirm(PageConfirm.DELETE) }
    }
}

@Composable
private fun RowScope.SmallAction(sym: String, label: String, color: Color, enabled: Boolean, onClick: () -> Unit) {
    val c = Oi.colors
    val tint = if (enabled) color else c.textFaint
    Row(
        Modifier.weight(1f).spotlight(label, RoundedCornerShape(14.dp)).height(44.dp).clip(RoundedCornerShape(14.dp)).background(c.field).clickable(enabled = enabled, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        SymIcon(sym, size = 17.dp, tint = tint)
        Text(label, style = TileTitle.copy(fontSize = 12.5.sp), color = tint, maxLines = 1)
    }
}

@Composable
internal fun PageConfirmDialog(surface: InkSurfaceView, what: PageConfirm, onDismiss: () -> Unit) {
    val hasLayerControls = !LayerPolicy(surface.layerRegistry).notesOnly
    when (surface) {
        is InfiniteCanvasView -> ConfirmDialog(
            title = "Clear the whole canvas?",
            message = if (hasLayerControls) "Ink and objects on every visible, unlocked layer of this canvas will be removed, regardless of eraser scope. Hidden and locked layers are kept. You can undo this."
                else "All ink and objects on this canvas will be removed. You can undo this.",
            confirmLabel = "Clear",
            onConfirm = { surface.clearAll(); onDismiss() },
            onDismiss = onDismiss,
        )
        is PagedCanvasView -> {
            val number = surface.currentPageIndex() + 1
            if (what == PageConfirm.CLEAR) ConfirmDialog(
                title = "Clear this page?",
                message = if (hasLayerControls) "Ink and objects on every visible, unlocked layer on page $number will be removed, regardless of eraser scope. Hidden and locked layers are kept. You can undo this."
                    else "All ink and objects on page $number will be removed. You can undo this.",
                confirmLabel = "Clear",
                onConfirm = { surface.clearCurrentPage(); onDismiss() },
                onDismiss = onDismiss,
            ) else ConfirmDialog(
                title = "Delete this page?",
                message = "Page $number and everything on it will be deleted. You can undo this.",
                confirmLabel = "Delete",
                onConfirm = { surface.deleteCurrentPage(); onDismiss() },
                onDismiss = onDismiss,
            )
        }
    }
}

