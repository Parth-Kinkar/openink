package io.github.parthkinkar.openink.ui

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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.parthkinkar.openink.canvas.EraserMode
import io.github.parthkinkar.openink.canvas.EraserSize
import io.github.parthkinkar.openink.canvas.InkSurfaceView
import io.github.parthkinkar.openink.canvas.InfiniteCanvasView
import io.github.parthkinkar.openink.canvas.LaserMode
import io.github.parthkinkar.openink.canvas.LaserSettings
import io.github.parthkinkar.openink.canvas.LineStyle
import io.github.parthkinkar.openink.canvas.NightMode
import io.github.parthkinkar.openink.canvas.PagedCanvasView
import io.github.parthkinkar.openink.canvas.RulerKind
import io.github.parthkinkar.openink.canvas.RulerState
import io.github.parthkinkar.openink.canvas.SelectMode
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
    ToolId.SHAPE -> Tool.SHAPE
    ToolId.TEXT -> Tool.TEXT
    ToolId.LASER -> Tool.LASER
    ToolId.STICKY -> Tool.STICKY
    ToolId.TABLE -> Tool.TABLE
    ToolId.SPACE -> Tool.SPACE
    ToolId.IMAGE, ToolId.RULER, ToolId.CLIPBOARD -> null
}

// ---- Bar frame ----------------------------------------------------------------------------------

/**
 * A row (horizontal bar) or column (bar on the left/right edge). [dock] is the tool dock and the
 * clusters (40-dp buttons, 52 dp high); otherwise a 44-dp settings bar.
 */
@Composable
internal fun BarLine(vertical: Boolean, dock: Boolean = false, content: @Composable () -> Unit) {
    val across = if (dock) 6.dp else 5.dp
    val along = 8.dp
    val gap = Arrangement.spacedBy(if (dock) 2.dp else 4.dp, Alignment.CenterHorizontally)
    // Scrolls if there are ever more tools than fit on the screen.
    if (vertical) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = across, vertical = along),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(if (dock) 2.dp else 4.dp, Alignment.CenterVertically),
        ) { content() }
    } else {
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = along, vertical = across),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = gap,
        ) { content() }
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
internal fun FloatingBar(dock: Boolean = false, content: @Composable () -> Unit) {
    val c = Oi.colors
    val shape = RoundedCornerShape(if (dock) 26.dp else 22.dp)
    Box(
        Modifier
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
    BarButton(onClick = onClick, enabled = enabled, name = label.substringBefore(": tap"), modifier = if (on) Modifier.background(c.primarySoft, CircleShape).border(1.dp, c.primary, CircleShape) else Modifier) {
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
    onSettings: () -> Unit,
    onSearch: () -> Unit,
    onSummarize: () -> Unit,
    notebookId: String,
    onOpenNotebook: (String) -> Unit,
    compact: Boolean = false,
    /** "3 / 12 pages" under Pages in the portrait panel. */
    pagesLabel: String? = null,
) {
    var picking by remember { mutableStateOf(false) }
    var panel by remember { mutableStateOf(false) }
    val updateWaiting = rememberUpdateWaiting()
    Box {
        FloatingBar(dock = true) {
            BarLine(vertical = false, dock = true) {
                ClusterButton(Sym.ArrowBack, "Back to library", onClick = onBack)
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
                    if (onPages != null) ClusterButton(Sym.GridView, "Pages", onClick = onPages)
                    ClusterButton(Sym.Search, "Search this notebook", onClick = onSearch)
                    ClusterButton(Sym.AutoAwesome, "Summarize", onClick = onSummarize)
                    if (!viewOnly) {
                        BarButton(onClick = onSettings, name = "Settings") { SettingsGearIcon() }
                    }
                    Box {
                        ClusterButton(Sym.MenuBook, "Switch notebook") { picking = true }
                        NotePickerMenu(notebookId, expanded = picking, onDismiss = { picking = false }, onPick = onOpenNotebook)
                    }
                }
            }
        }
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
 * The top-right counterpart of [SideCluster]: night mode, view-only and the page/canvas menu. In
 * view-only mode only the moon and the eye show (the menu can change the notebook). [compact]: a
 * single ⋯ button that opens [RightClusterPanel].
 */
@Composable
internal fun RightCluster(
    viewOnly: Boolean, onViewOnly: (Boolean) -> Unit,
    night: Boolean, onNight: (Boolean) -> Unit,
    /** The page or canvas menu; given an anchor, it opens from that instead of its own button. */
    layoutMenu: @Composable (anchor: (@Composable (open: () -> Unit) -> Unit)?) -> Unit,
    compact: Boolean = false,
    /** Title, subtitle and icon of the menu's row in the portrait panel. */
    menuRow: Triple<String, String, String> = Triple("Page options", "Export, template, clear…", Sym.Description),
    /** The to-do panel: whether it's open, and its button. */
    tasksOpen: Boolean = false,
    onTasks: (() -> Unit)? = null,
    /** The Related notes panel: whether it's open, and its button. */
    relatedOpen: Boolean = false,
    onRelated: (() -> Unit)? = null,
    /** Audio recordings: the microphone button (a red timer while recording) and whether its card is open. */
    record: RecordButtonUi? = null,
    /** Focus timer chip/button and portrait panel row. */
    focus: FocusTimerUi? = null,
    focusOpen: Boolean = false,
    onFocus: (() -> Unit)? = null,
) {
    var panel by remember { mutableStateOf(false) }
    // Switching view-only from the panel closes it (the buttons move inline).
    LaunchedEffect(viewOnly) { panel = false }
    // In portrait the page/canvas menu opens under the ⋯ button (from the panel's row).
    val openMenu = remember { arrayOfNulls<() -> Unit>(1) }
    Box {
        if (compact && !viewOnly) {
            Box(Modifier.align(Alignment.BottomEnd)) { layoutMenu { open -> openMenu[0] = open; Spacer(Modifier.size(1.dp)) } }
        }
        FloatingBar(dock = true) {
            // In view-only the moon and the eye stay out of the ⋯ panel, even in portrait, so
            // leaving view-only is one tap (FigCraft "View-Only · Portrait").
            if (compact && !viewOnly) {
                val focusOn = focus != null && focus.status != FocusStatus.IDLE && onFocus != null
                if (focusOn || record?.live != null) {
                    BarLine(vertical = false, dock = true) {
                        if (record?.live != null) {
                            RecordTrigger(record)
                            BarDivider(vertical = false, dock = true)
                        }
                        if (focusOn) {
                            EditorFocusChip(focus!!, onClick = onFocus!!)
                            BarDivider(vertical = false, dock = true)
                        }
                        PanelTrigger(Sym.MoreHoriz, "Notebook view options", open = panel, dot = night || viewOnly) { panel = !panel }
                    }
                } else {
                    Box(Modifier.padding(6.dp)) {
                        PanelTrigger(Sym.MoreHoriz, "Notebook view options", open = panel, dot = night || viewOnly) { panel = !panel }
                    }
                }
            } else {
                BarLine(vertical = false, dock = true) {
                    if (onFocus != null) {
                        EditorFocusTrigger(focus ?: FocusTimerUi(), open = focusOpen, onClick = onFocus)
                        BarDivider(vertical = false, dock = true)
                    }
                    if (record != null) {
                        RecordTrigger(record)
                        BarDivider(vertical = false, dock = true)
                    }
                    if (onTasks != null) {
                        ClusterButton(Sym.Checklist, if (tasksOpen) "Close tasks" else "Tasks", on = tasksOpen, onClick = onTasks)
                        BarDivider(vertical = false, dock = true)
                    }
                    if (onRelated != null) {
                        ClusterButton(Sym.Hub, if (relatedOpen) "Close related notes" else "Related notes", on = relatedOpen, onClick = onRelated)
                        BarDivider(vertical = false, dock = true)
                    }
                    // Night mode: the document is shown dark. Also there in view-only (reading at night).
                    ClusterButton(Sym.DarkMode, if (night) "Night mode is on: tap to turn it off" else "Night mode", on = night) { onNight(!night) }
                    // View-only: highlighted while on; tapping it again brings the toolbar back.
                    ClusterButton(Sym.Visibility, if (viewOnly) "View only is on: tap to edit" else "View only", on = viewOnly) { onViewOnly(!viewOnly) }
                    if (!viewOnly) {
                        BarDivider(vertical = false, dock = true)
                        CompositionLocalProvider(LocalContentColor provides Oi.colors.textMuted) { layoutMenu(null) }
                    }
                }
            }
        }
        if (compact && !viewOnly && panel) {
            ClusterPanel(alignEnd = true, width = 264.dp, onDismiss = { panel = false }) {
                if (onFocus != null) {
                    val fSub = if (focus != null && focus.status != FocusStatus.IDLE) {
                        if (focus.status == FocusStatus.FOCUS_DONE || focus.status == FocusStatus.BREAK_OVER) focusChipLabel(focus)
                        else "${formatFocusClock(focus.remainingSeconds)} left · ${focus.phase.label}"
                    } else {
                        "Start ${focus?.focusMinutes ?: 25}-min session"
                    }
                    PanelRow(Sym.Timer, "Focus timer", fSub, chevron = true) { panel = false; onFocus() }
                    CardDivider()
                }
                if (record != null) {
                    PanelRow(Sym.Mic, "Audio recording", if (record.live != null) "Recording now" else "Linked to your writing", chevron = true) { panel = false; record.onClick() }
                    CardDivider()
                }
                if (onTasks != null) {
                    PanelRow(Sym.Checklist, "Tasks", "To-dos of this notebook", chevron = true) { panel = false; onTasks() }
                    CardDivider()
                }
                if (onRelated != null) {
                    PanelRow(Sym.Hub, "Related notes", "Links & shared terms", chevron = true) { panel = false; onRelated() }
                    CardDivider()
                }
                PanelSwitchRow(Sym.DarkMode, "Night mode", "Dark paper & ink", night, onNight)
                PanelSwitchRow(Sym.Visibility, "View only", "Lock edits & tools", viewOnly, onViewOnly)
                if (!viewOnly) {
                    CardDivider()
                    PanelRow(menuRow.third, menuRow.first, menuRow.second, chevron = true) { panel = false; openMenu[0]?.invoke() }
                }
            }
        }
    }
}

/** The portrait panel button: `primarySoft` with a `primary` ring while its panel is open; a dot when something in it is on. */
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
            Modifier.fillMaxWidth().height(58.dp).clip(shape)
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
        if (onPages != null) add { m -> PanelTile(m, Sym.GridView, "Pages", pagesLabel ?: "Page manager", onPages) }
        add { m -> PanelTile(m, Sym.Search, "Search", "Find in note", onSearch) }
        add { m -> PanelTile(m, Sym.AutoAwesome, "Summarize", "AI summary", onSummarize) }
        if (onPages != null) add { m ->
            Box(m) {
                PanelTile(Modifier.fillMaxWidth(), Sym.MenuBook, "Notes", "Switch note") { picking = true }
                NotePickerMenu(notebookId, expanded = picking, onDismiss = { picking = false }, onPick = onOpenNotebook)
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
            NotePickerMenu(notebookId, expanded = picking, onDismiss = { picking = false }, onPick = onOpenNotebook)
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
        modifier.height(82.dp).clip(RoundedCornerShape(14.dp)).background(c.field).clickable(onClick = onClick)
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
        Modifier.fillMaxWidth().height(54.dp).clip(RoundedCornerShape(14.dp)).background(c.field).clickable(onClick = onClick)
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
        Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(14.dp)).background(c.field).clickable { onChange(!on) }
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
    /** The pen's line pattern (solid, dashed, long dash, dotted). */
    val lineStyle: LineStyle, val onLineStyle: (LineStyle) -> Unit,
    /** The page on screen is shown in night mode: colour swatches show what ink will look like. */
    val night: Boolean,
    val eraserMode: EraserMode, val onEraserMode: (EraserMode) -> Unit,
    val eraserSize: EraserSize, val onEraserSize: (EraserSize) -> Unit,
    /** App settings shown on the pen and eraser cards (also in the notebook's Settings panel). */
    val scribbleToErase: Boolean, val onScribbleToErase: (Boolean) -> Unit,
    val penPressure: Boolean, val onPenPressure: (Boolean) -> Unit,
    val straightHighlighter: Boolean, val onStraightHighlighter: (Boolean) -> Unit,
    val holdToStraighten: Boolean, val onHoldToStraighten: (Boolean) -> Unit,
    /** 0 (off) to 10. */
    val penSmoothing: Int, val onPenSmoothing: (Int) -> Unit,
    val eraserBackToPen: Boolean, val onEraserBackToPen: (Boolean) -> Unit,
    /** "Clear current page" / "Clear canvas" on the eraser card (asks first). */
    val clearLabel: String, val onClear: () -> Unit,
    val selectMode: SelectMode, val onSelectMode: (SelectMode) -> Unit,
    val shapeKind: ShapeKind, val onShapeKind: (ShapeKind) -> Unit,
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
    val tableStyle: TableStyle, val onTableStyle: (TableStyle) -> Unit, val onInsertTable: () -> Unit,
    /** The clipboard card: what was copied in Openink, newest first. */
    val clipEntries: List<ClipEntry>,
    val clipThumb: (ClipEntry) -> java.io.File,
    val onClipPaste: (ClipEntry) -> Unit, val onClipDelete: (ClipEntry) -> Unit, val onClipClear: () -> Unit,
    val optionsOpen: Boolean, val onToggleOptions: () -> Unit,
    val canPaste: Boolean, val onPaste: () -> Unit,
    val canUndo: Boolean, val canRedo: Boolean,
    val onUndo: () -> Unit, val onRedo: () -> Unit,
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
) = with(state) {
    val c = Oi.colors
    FloatingBar(dock = true) {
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
                            ToolButton(id.label, selected = open, onClick = { open = !open }) { outline -> ToolGlyph(id, outline) }
                            if (open) {
                                ToolSettingsPopup("Clipboard", Sym.ContentPaste, vertical, onDismiss = { open = false }) {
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
                            ToolButton(id.label, selected = open, onClick = { open = !open }) { outline -> ToolGlyph(id, outline) }
                            if (open) {
                                ToolSettingsPopup("Insert image", Sym.AddPhotoAlternate, vertical, onDismiss = { open = false }) {
                                    ImageCardContent(
                                        canPaste = remember { canPasteImage() },
                                        onChoose = { open = false; onInsertImage() },
                                        onPaste = { open = false; onPasteImage() },
                                    )
                                }
                            }
                        }
                    }
                    // An add-on, not a tool: it's shown or put away, whatever the tool.
                    ToolId.RULER -> ToolButton(id.label, selected = ruler.on, onClick = {
                        onRuler(ruler.copy(on = !ruler.on))
                        if (!ruler.on) onRulerBar(true)
                    }) { outline -> ToolGlyph(id, outline) }
                    else -> {
                        val eraser = ToolId.ERASER in tools
                        val current = mode != null && tool == mode
                        // With the eraser hidden from the toolbar, the current tool's button shows it.
                        val selected = if (penErasing && eraser) id == ToolId.ERASER else current
                        ToolButton(id.label, selected, onClick = { if (mode != null) onTool(mode) }) { outline ->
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

/** A tool's toolbar icon; [outline] is its line colour. */
@Composable
private fun ToolbarState.ToolGlyph(id: ToolId, outline: Color) {
    when (id) {
        ToolId.PEN -> PenIcon(outline, color.inkAt(night))
        ToolId.HIGHLIGHTER -> HighlighterIcon(outline, color.inkAt(night))
        ToolId.ERASER -> EraserIcon(outline, accent = Color(0xFFF08CA0))
        ToolId.LASSO -> LassoIcon(outline)
        ToolId.SHAPE -> SymIcon(Sym.Category, size = 21.dp, tint = outline)
        ToolId.TEXT -> SymIcon(Sym.TextFields, size = 21.dp, tint = outline)
        ToolId.LASER -> LaserIcon(outline, Color(laser.colorArgb))
        ToolId.STICKY -> StickyIcon(outline, Color(sticky.fillArgb))
        ToolId.RULER -> RulerKindIcon(ruler.kind, outline)
        ToolId.CLIPBOARD -> SymIcon(Sym.ContentPaste, size = 20.dp, tint = outline)
        ToolId.TABLE -> SymIcon(Sym.TableChart, size = 20.dp, tint = outline)
        ToolId.SPACE -> SymIcon(Sym.Expand, size = 21.dp, tint = outline)
        ToolId.IMAGE -> SymIcon(Sym.AddPhotoAlternate, size = 21.dp, tint = outline)
    }
}

/** A tool in the dock: 40 dp, `primarySoft` with a `primary` ring when selected. */
@Composable
private fun ToolButton(label: String, selected: Boolean, onClick: () -> Unit, icon: @Composable (Color) -> Unit) {
    val c = Oi.colors
    val glow by animateFloatAsState(if (selected) 1f else 0f, tween(140), label = "tool")
    BarButton(
        onClick = onClick,
        name = label,
        modifier = Modifier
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
    if (!ruler.on) { CurrentToolOptions(state, vertical); return@with }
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
            CurrentToolOptions(state, vertical)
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
    FloatingBar {
        BarLine(vertical) {
            RulerKind.entries.forEach { k ->
                BarChoice(k.label, selected = ruler.kind == k, onClick = { onRuler(ruler.copy(kind = k)) }) { tint -> RulerKindIcon(k, tint) }
            }
            RulerAngleButton(rulerAngle, vertical) { onRuler(ruler.copy(angle = it)) }
            BarDivider(vertical)
            Box {
                ToolSettingsButton(open = card) { card = !card }
                if (card) ToolSettingsPopup("Ruler", Sym.Straighten, vertical, onDismiss = { card = false }) { RulerSettingsContent(ruler, onRuler) }
            }
        }
    }
}

/** Settings of the current tool (colours, sizes, modes), in their own bar next to the toolbar. */
@Composable
private fun CurrentToolOptions(state: ToolbarState, vertical: Boolean) = with(state) {
    // The colour wheel edits the pen colour, or the text colour for the text tool.
    var pickingColor by remember { mutableStateOf(false) }
    // The tool's settings card (⚙ at the end of the bar); closed when the tool changes.
    var card by remember(tool) { mutableStateOf(false) }
    val current = if (tool == Tool.TEXT) textColor else color
    val pick = if (tool == Tool.TEXT) onTextColor else onColor

    // The pencil after the colours edits the ink palette (shared by pen, highlighter, shapes and text).
    val inkEdit = remember(paletteId, tool) { PaletteEdit(paletteId) }

    @Composable
    fun colours(limit: Int = Int.MAX_VALUE) {
        // While editing, every colour shows (the text bar normally shows the first 3).
        PaletteItems(inkEdit, current, pick, size = 30.dp, dot = 18.dp, night = night, limit = limit) {
            ColorWheelButton(current.inkAt(night), custom = current !in palette) { pickingColor = true }
        }
    }

    /** The ⚙ button and its card. */
    @Composable
    fun tune(title: String, sym: String, content: @Composable () -> Unit) {
        Box {
            ToolSettingsButton(open = card) { card = !card }
            if (card) ToolSettingsPopup(title, sym, vertical, onDismiss = { card = false }) { content() }
        }
    }

    FloatingBar {
        BarLine(vertical) {
            when (tool) {
                Tool.PEN -> {
                    LineStylePill(lineStyle, vertical, onLineStyle)
                    BarDivider(vertical)
                    colours()
                    BarDivider(vertical)
                    // Keyed, so an open width slider can't carry over to the other tool.
                    key(WidthKind.PEN) { WidthDots(WidthKind.PEN, widths.getValue(WidthKind.PEN), vertical) { onWidths(WidthKind.PEN, it) } }
                    BarDivider(vertical)
                    tune("Pen", Sym.InkPen) {
                        PenCardContent(
                            color, night, palette, paletteId, onColor, widths.getValue(WidthKind.PEN), { onWidths(WidthKind.PEN, it) },
                            lineStyle, onLineStyle, penPressure, onPenPressure, scribbleToErase, onScribbleToErase,
                            holdToStraighten, onHoldToStraighten, penSmoothing, onPenSmoothing,
                        )
                    }
                }
                Tool.HIGHLIGHTER -> {
                    colours()
                    BarDivider(vertical)
                    key(WidthKind.HIGHLIGHTER) { WidthDots(WidthKind.HIGHLIGHTER, widths.getValue(WidthKind.HIGHLIGHTER), vertical) { onWidths(WidthKind.HIGHLIGHTER, it) } }
                    BarDivider(vertical)
                    tune("Highlighter", Sym.Draw) {
                        HighlighterCardContent(
                            color, night, palette, paletteId, onColor, widths.getValue(WidthKind.HIGHLIGHTER), { onWidths(WidthKind.HIGHLIGHTER, it) },
                            straightHighlighter, onStraightHighlighter, holdToStraighten, onHoldToStraighten,
                        )
                    }
                }
                Tool.ERASER -> {
                    BarSegmented(
                        listOf(if (vertical) "Part" else "Partial", if (vertical) "Whole" else "Whole stroke"),
                        if (eraserMode == EraserMode.PARTIAL) 0 else 1, vertical,
                    ) { onEraserMode(if (it == 0) EraserMode.PARTIAL else EraserMode.STROKE) }
                    BarDivider(vertical)
                    EraserSize.entries.forEach { s -> EraserSizeButton(s, selected = s == eraserSize) { onEraserSize(s) } }
                    BarDivider(vertical)
                    tune("Eraser", Sym.InkEraser) {
                        EraserCardContent(eraserMode, onEraserMode, eraserSize, onEraserSize, eraserBackToPen, onEraserBackToPen, clearLabel, onClear)
                    }
                }
                Tool.LASSO -> {
                    BarSegmented(
                        listOf(if (vertical) "Free" else "Freehand", if (vertical) "Rect" else "Rectangle"),
                        if (selectMode == SelectMode.FREEHAND) 0 else 1, vertical,
                    ) { onSelectMode(if (it == 0) SelectMode.FREEHAND else SelectMode.RECTANGLE) }
                    BarDivider(vertical)
                    BarPill(if (vertical) null else "Paste", Sym.ContentPaste, "Paste", enabled = canPaste, onClick = onPaste)
                    BarDivider(vertical)
                    // The lasso card can show the clipboard history in its place.
                    var history by remember { mutableStateOf(false) }
                    Box {
                        ToolSettingsButton(open = card) { card = !card; history = false }
                        if (card) {
                            if (history) {
                                ToolSettingsPopup("Clipboard", Sym.ContentPaste, vertical, onDismiss = { card = false }) {
                                    ClipboardCardContent(clipEntries, clipThumb, onPaste = { card = false; onClipPaste(it) }, onDelete = onClipDelete, onClear = onClipClear)
                                }
                            } else {
                                ToolSettingsPopup("Lasso select", Sym.LassoSelect, vertical, onDismiss = { card = false }) {
                                    LassoCardContent(selectMode, onSelectMode, canPaste, onPaste = { card = false; onPaste() }, onOpenClipboard = { history = true })
                                }
                            }
                        }
                    }
                }
                Tool.SHAPE -> {
                    ShapeOrder.forEach { k ->
                        BarChoice(k.shortLabel, selected = k == shapeKind, onClick = { onShapeKind(k) }) { tint -> ShapeKindIcon(k, tint) }
                    }
                    BarDivider(vertical)
                    colours()
                    BarDivider(vertical)
                    WidthDots(WidthKind.SHAPE, widths.getValue(WidthKind.SHAPE), vertical) { onWidths(WidthKind.SHAPE, it) }
                    BarDivider(vertical)
                    tune("Shapes", Sym.Category) {
                        ShapesCardContent(shapeKind, onShapeKind, color, night, palette, paletteId, onColor, widths.getValue(WidthKind.SHAPE)) { onWidths(WidthKind.SHAPE, it) }
                    }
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
                    tune("Laser pointer", Sym.Flare) { LaserSettingsContent(laser, onLaser) }
                }
                Tool.TABLE -> {
                    TableToolOptions(tableStyle, onTableStyle, vertical, onOpenCard = { card = true }, onInsert = onInsertTable)
                    BarDivider(vertical)
                    tune("Table", Sym.TableChart) { TableSettingsContent(tableStyle, onTableStyle) }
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
        ColorPickerDialog(initial = current.inkAt(night), onPick = { pick(it.pickedAt(night)) }, onDismiss = { pickingColor = false })
    }
}

// ---- Settings bar pieces ------------------------------------------------------------------------

private val BarText = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.Medium, fontSize = 12.5.sp)
private val BarTextStrong = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp)

/** A 32-dp round choice in a settings bar (shape kinds, B / I / U, laser modes, ruler kinds). */
@Composable
internal fun BarChoice(label: String, selected: Boolean, onClick: () -> Unit, icon: @Composable (Color) -> Unit) {
    val c = Oi.colors
    Box(
        Modifier.hoverName(label).size(32.dp).clip(CircleShape)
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

/** How ink, shapes and text of this colour show on the page; the colour to store for one picked there. */
internal fun Color.inkAt(night: Boolean): Color = if (night && this != Color.Unspecified) Color(NightMode.ink(toArgb())) else this
internal fun Color.pickedAt(night: Boolean): Color = if (night) Color(NightMode.pickedInk(toArgb())) else this

/** How a surface of this colour (a text box's background, a note) shows on the page. */
internal fun Color.fillAt(night: Boolean): Color = if (night) Color(NightMode.fill(toArgb())) else this

/** Text on a fill of colour [fillArgb], as the document shows it. */
internal fun Color.onFillAt(night: Boolean, fillArgb: Int): Color = if (night) Color(NightMode.onFill(toArgb(), fillArgb)) else this

/** "Fold all" and "Open all" sticky notes, each only when there is something for it to do. */
@Composable
private fun FoldNotesItems(surface: InkSurfaceView, close: () -> Unit) {
    val (open, folded) = remember { surface.stickyCounts() }
    if (open > 0) OiMenuItem("Fold all sticky notes", Sym.StickyNote2, onClick = { close(); surface.foldAllStickies(true) })
    if (folded > 0) OiMenuItem("Open all sticky notes", Sym.StickyNote2, onClick = { close(); surface.foldAllStickies(false) })
}

/** Menu for the infinite canvas: zoom to fit, background, export, clear. */
@Composable
internal fun CanvasMenu(canvas: InfiniteCanvasView, onExport: () -> Unit, onEditTemplate: () -> Unit, anchor: (@Composable (open: () -> Unit) -> Unit)? = null) {
    var open by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    Box {
        if (anchor != null) anchor { open = true } else BarButton(onClick = { open = true }, name = "Canvas options") {
            SymIcon(Sym.AllInclusive, size = 20.dp, tint = Oi.colors.textMuted, contentDescription = "Canvas options")
        }
        OiMenu(expanded = open, onDismiss = { open = false }) {
            OiMenuLabel("Canvas")
            OiMenuItem("Zoom to fit all ink", Sym.AllOut, onClick = { canvas.zoomToFit(); open = false })
            OiMenuItem("Export…", Sym.IosShare, onClick = { open = false; onExport() })
            OiMenuItem("Canvas template…", Sym.Palette, onClick = { open = false; onEditTemplate() })
            FoldNotesItems(canvas) { open = false }
            OiMenuDivider()
            OiMenuItem("Clear canvas", Sym.InkEraser, enabled = !canvas.isEmpty(), onClick = { confirmClear = true; open = false })
        }
    }
    if (confirmClear) {
        ConfirmDialog(
            title = "Clear the whole canvas?",
            message = "All ink and objects on this canvas will be removed. You can undo this.",
            confirmLabel = "Clear",
            onConfirm = { canvas.clearAll(); confirmClear = false },
            onDismiss = { confirmClear = false },
        )
    }
}

@Composable
internal fun PageMenu(canvas: PagedCanvasView, viewportTick: Int, onExport: () -> Unit, onEditTemplate: () -> Unit, anchor: (@Composable (open: () -> Unit) -> Unit)? = null) {
    val pageIndex = viewportTick.let { canvas.currentPageIndex() }
    val pageCount = canvas.pageCount()
    var open by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }

    Box {
        if (anchor != null) anchor { open = true } else BarButton(onClick = { open = true }, name = "Page options") {
            SymIcon(Sym.Description, size = 20.dp, tint = Oi.colors.textMuted, contentDescription = "Page options")
        }
        OiMenu(expanded = open, onDismiss = { open = false }) {
            OiMenuLabel("Page ${pageIndex + 1} of $pageCount")
            OiMenuItem("Export…", Sym.IosShare, onClick = { open = false; onExport() })
            OiMenuItem("Page template…", Sym.Palette, onClick = { open = false; onEditTemplate() })
            FoldNotesItems(canvas) { open = false }
            OiMenuDivider()
            OiMenuItem("Clear page", Sym.InkEraser, onClick = { confirmClear = true; open = false })
            OiMenuItem("Delete page", Sym.Delete, danger = true, enabled = pageCount > 1, onClick = { confirmDelete = true; open = false })
        }
    }

    if (confirmClear) {
        ConfirmDialog(
            title = "Clear this page?",
            message = "All ink and objects on page ${pageIndex + 1} will be removed. You can undo this.",
            confirmLabel = "Clear",
            onConfirm = { canvas.clearCurrentPage(); confirmClear = false },
            onDismiss = { confirmClear = false },
        )
    }
    if (confirmDelete) {
        ConfirmDialog(
            title = "Delete this page?",
            message = "Page ${pageIndex + 1} and everything on it will be deleted. You can undo this.",
            confirmLabel = "Delete",
            onConfirm = { canvas.deleteCurrentPage(); confirmDelete = false },
            onDismiss = { confirmDelete = false },
        )
    }
}

