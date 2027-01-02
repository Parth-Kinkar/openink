package io.github.parthkinkar.openink.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.parthkinkar.openink.canvas.InfiniteCanvasView
import io.github.parthkinkar.openink.canvas.InkSurfaceView
import io.github.parthkinkar.openink.canvas.PagedCanvasView

/*
 * The bars beside the toolbar: at the left what's about the notebook, at the right what's about
 * reading and working, with everything else on the panel behind its ⋯. Each is a CustomBar of its
 * own: its buttons can be moved around on it, put behind its ⋯ and hidden, but don't go to another bar.
 */

/** A button of the bars beside the toolbar. */
private fun barItem(
    id: String, sym: String, label: String, title: String = label, sub: String = "", on: Boolean = false, switch: Boolean = false, group: Int = 0,
    insists: Boolean = false, stays: Boolean = false, onClick: () -> Unit,
) = BarItem(id, label, on, title = title, sub = sub, switch = switch, group = group, insists = insists, stays = stays, onClick = onClick) { SymIcon(sym, size = 20.dp, tint = it, filled = on) }

/**
 * Controls apart from the tools, at the top-left corner: back, touch mode, page manager (page
 * notebooks only), search, summarize, settings and the note picker. In view-only mode only the
 * navigation ones show. [compact] (portrait, design "Portrait (Clusters Collapsed)"): only back and
 * a panel button; the rest is on the panel it opens.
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
    layout: BarSaved,
    compact: Boolean = false,
    /** "3 / 12 pages" under Pages in the portrait panel. */
    pagesLabel: String? = null,
    /** Hovering over Back shows the notebooks (null: switched off). */
    backHover: HoverOpen<Unit>? = null,
    updateWaiting: Boolean = rememberUpdateWaiting(),
) {
    val back: @Composable () -> Unit = {
        if (backHover == null) ClusterButton(Sym.ArrowBack, "Back to library", onClick = onBack)
        else Box(Modifier.penHover(onOver = { backHover.enter(HoverArea.BAR); backHover.over(Unit) }, onLeft = { backHover.left(Unit); backHover.leave(HoverArea.BAR) })) {
            // Without its name, which would lie over the notebooks.
            BarButton(onClick = { backHover.close(); onBack() }) { SymIcon(Sym.ArrowBack, size = 20.dp, tint = Oi.colors.text, contentDescription = "Back to library") }
        }
    }
    val items = buildList {
        if (!viewOnly) add(barItem(
            "stylus", if (stylusOnly) Sym.DoNotTouch else Sym.TouchApp, if (stylusOnly) "Stylus only: fingers scroll" else "Fingers draw",
            title = "Stylus only", sub = if (stylusOnly) "Fingers scroll only" else "Fingers draw too", on = stylusOnly, switch = true, stays = true,
        ) { onStylusOnly(!stylusOnly) })
        if (onPages != null) add(barItem("pages", Sym.ThumbnailBar, "Pages", sub = pagesLabel ?: "Page manager", on = pagesOpen, onClick = onPages))
        add(barItem("search", Sym.Search, "Search this notebook", "Search", "Find in note", onClick = onSearch))
        add(barItem("summarize", Sym.AutoAwesome, "Summarize", sub = "AI summary", onClick = onSummarize))
        if (!viewOnly) add(BarItem("settings", "Settings", sub = "Screen, toolbar & pen", panelIcon = Sym.Settings, panelDot = updateWaiting, panelFoot = true, onClick = onSettings) { SettingsGearIcon(updateWaiting) })
        add(BarItem("switch", "Switch notebook", title = "Notes", sub = "Switch note", popup = { open, close -> if (open) NotebooksPicker(notebookId, onDismiss = close, onPick = onOpenNotebook) }) { SymIcon(Sym.MenuBook, size = 20.dp, tint = it) })
    }
    Box {
        if (compact) FoldedCluster(back, items, layout, dot = !viewOnly && (stylusOnly || updateWaiting))
        else CustomBar(items, LeftBarStandard, layout, BarLook.DOCK, start = back, moreStays = false)
        if (backHover?.shown != null) NotebooksPeek(notebookId, backHover, onOpenNotebook)
    }
}

/** [SideCluster] on a narrow screen: its buttons on a panel. */
@Composable
private fun FoldedCluster(back: @Composable () -> Unit, items: List<BarItem>, saved: BarSaved, dot: Boolean) {
    var panel by remember { mutableStateOf(false) }
    var showHidden by remember { mutableStateOf(false) }
    var opened by remember { mutableStateOf<String?>(null) }
    val layout = remember(saved.layout) { saved.layout?.completed(LeftBarStandard) ?: LeftBarStandard }
    val byId = items.associateBy { it.id }
    val shown = (layout.bar + layout.menu).mapNotNull { byId[it] }
    val hidden = layout.hidden.mapNotNull { byId[it] }
    LaunchedEffect(Spotlight.names) {
        fun lit(l: List<BarItem>) = l.any { Spotlight.lights(it.title) || Spotlight.lights(it.label) }
        if (Spotlight.cluster == Spotlight.Cluster.LEFT || lit(items)) { panel = true; showHidden = lit(hidden) }
    }
    FloatingBar(dock = true) {
        BarLine(vertical = false, dock = true) {
            back()
            BarDivider(vertical = false, dock = true)
            PanelTrigger(Sym.Widgets, "Notebook tools", open = panel, dot = dot) { panel = !panel }
        }
    }
    if (panel) ClusterPanel(alignEnd = false, width = 296.dp, onDismiss = { panel = false }) {
        fun tap(item: BarItem) { if (item.popup != null) opened = item.id else { if (!item.stays) panel = false; item.onClick() } }
        val (switches, others) = shown.partition { it.switch }
        val (main, foot) = others.partition { !it.panelFoot }
        for (item in switches) StyledSwitchLine(item) { tap(item) }
        for (line in main.chunked(2)) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (item in line) Box(Modifier.weight(1f)) {
                if (line.size == 2) PanelTile(item) { tap(item) }
                else PanelLine(item, item.sub, Modifier) { tap(item) }
                item.popup?.invoke(opened == item.id) { opened = null; panel = false }
            }
        }
        if (foot.isNotEmpty()) {
            CardDivider()
            for (item in foot) Box {
                PanelLine(item, item.sub, Modifier) { tap(item) }
                item.popup?.invoke(opened == item.id) { opened = null; panel = false }
            }
        }
        if (hidden.isNotEmpty() || layout != LeftBarStandard) HiddenOnes(
            hidden, showHidden, { showHidden = it }, arranged = layout != LeftBarStandard, movable = false,
            onShow = { saved.onLayout(layout.moved(it.id, BarPlace.BAR).takeIf { l -> l != LeftBarStandard }) }, onReset = { showHidden = false; saved.onLayout(null) },
        ) { Modifier }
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
        Box(Modifier.size(BarButtonSize), contentAlignment = Alignment.Center) {
            SymIcon(sym, size = 20.dp, tint = if (open) c.onPrimarySoft else c.textMuted, contentDescription = label)
            if (dot && !open) {
                Box(Modifier.align(Alignment.TopStart).offset(x = 27.dp, y = 6.dp).size(7.dp).background(c.primary, CircleShape).border(1.5.dp, c.card, CircleShape))
            }
        }
    }
}

/**
 * The top-right counterpart of [SideCluster]: focus timer, recording, night mode, view-only and a ⋯
 * button; everything else is on the panel that one opens. [compact] (portrait): only the ⋯ button,
 * with all of it on the panel, except in view-only, where the toolbar leaves room for the buttons.
 */
@Composable
internal fun RightCluster(
    viewOnly: Boolean, onViewOnly: (Boolean) -> Unit,
    night: Boolean, onNight: (Boolean) -> Unit,
    onExport: () -> Unit,
    layout: BarSaved,
    /** The PDF file the writing is saved into, or what to say instead; null = no row. */
    original: String? = null,
    onOriginal: () -> Unit = {},
    /** What can be done to the page on screen, or to the canvas ([pageItems]), and which one that is. */
    pageActions: List<BarItem> = emptyList(), pageCaption: String? = null,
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
    val folded = compact && !viewOnly
    val timing = focus != null && focus.status != FocusStatus.IDLE
    val focusItem = onFocus?.let { click ->
        BarItem(
            "focus", "Focus timer", focusOpen, insists = timing, countsForDot = false, onClick = click,
            sub = when {
                focus == null || !timing -> "Start ${focus?.focusMinutes ?: 25}-min session"
                focus.status == FocusStatus.FOCUS_DONE || focus.status == FocusStatus.BREAK_OVER -> focusChipLabel(focus)
                else -> "${formatFocusClock(focus.remainingSeconds)} left · ${focus.phase.label}"
            },
            own = { _, onClick -> EditorFocusTrigger(focus ?: FocusTimerUi(), open = focusOpen, onClick = onClick) },
        ) { SymIcon(Sym.Timer, size = 20.dp, tint = it) }
    }
    val recordItem = record?.let { rec ->
        BarItem(
            "record", "Audio recording", rec.open, insists = rec.live != null, countsForDot = false, onClick = rec.onClick,
            sub = if (rec.live?.paused == true) "Paused" else if (rec.live != null) "Recording now" else "Linked to your writing",
            own = { _, _ -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) { RecordTrigger(rec) } },
        ) { SymIcon(Sym.Mic, size = 20.dp, tint = it) }
    }
    val items = buildList {
        // What is running stays in sight; folded keeps recording before the focus timer.
        if (folded) {
            recordItem?.let(::add)
            focusItem?.let(::add)
        } else {
            focusItem?.let(::add)
            recordItem?.let(::add)
        }
        // Night mode: the document is shown dark. Also there in view-only (reading at night).
        add(barItem("night", Sym.DarkMode, if (night) "Night mode is on: tap to turn it off" else "Night mode", "Night mode", "Dark paper & ink", night, switch = true, stays = true) { onNight(!night) })
        // View-only: highlighted while on; tapping it again brings the toolbar back, so then it's always there.
        add(barItem("view", Sym.Visibility, if (viewOnly) "View only is on: tap to edit" else "View only", "View only", "Lock edits & tools", viewOnly, switch = true, insists = viewOnly, stays = true) { onViewOnly(!viewOnly) })
        add(barItem("split", Sym.SplitscreenRight, "Side by side", sub = "Notes or a notebook", on = splitOpen, switch = true, group = READ, onClick = onSplit))
        if (onNotesHidden != null) add(barItem("hidenotes", Sym.Layers, "Hide my notes", sub = "Show only the PDF", on = notesHidden, switch = true, group = READ) { onNotesHidden(!notesHidden) })
        if (onMarks != null) add(barItem("marks", Sym.InkHighlighter, "Highlights & notes", sub = "With bookmarks, in one list", on = marksOpen, group = LISTS, onClick = onMarks))
        if (onTasks != null) add(barItem("tasks", Sym.Checklist, "Tasks", sub = "To-dos of this notebook", on = tasksOpen, group = LISTS, onClick = onTasks))
        if (onRelated != null) add(barItem("related", Sym.Hub, "Related notes", sub = "Links & shared terms", on = relatedOpen, group = LISTS, onClick = onRelated))
        // The page actions change the notebook, so view-only has none.
        if (!viewOnly) {
            if (onLayers != null) add(barItem("layers", Sym.Layers, "Layers", sub = layerSummary, group = LISTS, onClick = onLayers))
            add(barItem("export", Sym.IosShare, "Export", sub = "PDF or pictures", group = LISTS, onClick = onExport))
            if (original != null) add(barItem("original", Sym.PictureAsPdf, "Original PDF", sub = original, group = LISTS, onClick = onOriginal))
            addAll(pageActions)
        }
    }
    // Reset the panel and popups when view-only changes, since its buttons move between bar and panel.
    key(viewOnly) {
        CustomBar(
            items, RightBarStandard, layout, BarLook.DOCK, folded = folded,
            panel = BarPanel(264.dp, pageCaption?.let { mapOf(PAGE to it) }.orEmpty()) { close ->
                PanelLine(barItem("features", Sym.TravelExplore, "Find a feature") {}, "What Openink can do", Modifier) { close(); onFeatures() }
            },
        )
    }
}

private const val READ = 1
private const val LISTS = 2
private const val PAGE = 3

/** What can be done to the page on screen, or to the canvas. [onConfirm] asks first ([PageConfirmDialog]). */
internal fun pageItems(surface: InkSurfaceView, onTemplate: () -> Unit, onSaveTemplate: (pageId: String) -> Unit, onResize: (pageId: String) -> Unit, onConfirm: (PageConfirm) -> Unit): List<BarItem> = buildList {
    val paged = surface as? PagedCanvasView
    add(barItem("template", Sym.Palette, if (paged != null) "Page template" else "Canvas template", sub = if (paged != null) "Size, paper colour, lines" else "Paper colour, lines", group = PAGE, onClick = onTemplate))
    // Asked when the panel opens: not on PDF pages and layouts such as planners, whose paper can't grow yet.
    if (paged != null) add(BarItem("resize", "Resize page", group = PAGE,
        live = { if (paged.currentPageId()?.let(paged::canResizePage) == true) "More space at its edges" else null },
        onClick = { paged.currentPageId()?.takeIf(paged::canResizePage)?.let(onResize) }) { SymIcon(Sym.CropFree, size = 20.dp, tint = it) })
    if (paged != null) add(barItem("savetemplate", Sym.NoteAdd, "Save page as template", sub = "Reuse it for other pages", group = PAGE) { paged.currentPageId()?.let(onSaveTemplate) })
    fun sticky(id: String, label: String, fold: Boolean, live: () -> String?) =
        BarItem(id, label, live = live, group = PAGE, onClick = { surface.foldAllStickies(fold) }) { SymIcon(Sym.StickyNote2, size = 20.dp, tint = it, filled = fold) }
    // On the panel only when there are any.
    add(sticky("fold", "Fold all sticky notes", true) { if (surface.stickyCounts().first > 0) "Into small markers" else null })
    add(sticky("unfold", "Open all sticky notes", false) { surface.stickyCounts().second.let { n -> if (n == 0) null else if (n == 1) "1 is folded" else "$n are folded" } })
    add(BarItem("clear", if (paged != null) "Clear page" else "Clear canvas", small = true, enabled = (surface as? InfiniteCanvasView)?.isEmpty() != true, group = PAGE, onClick = { onConfirm(PageConfirm.CLEAR) }) { SymIcon(Sym.InkEraser, size = 17.dp, tint = it) })
    if (paged != null) add(BarItem("deletepage", "Delete page", small = true, danger = true, enabled = paged.pageCount() > 1, group = PAGE, onClick = { onConfirm(PageConfirm.DELETE) }) { SymIcon(Sym.Delete, size = 17.dp, tint = it) })
}

// ---- The panel's pieces -------------------------------------------------------------------------

private val PanelTitle = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
private val TileTitle = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.Medium, fontSize = 13.sp)
private val PanelSub = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.Normal, fontSize = 11.sp)

/** Styled switch row used in the left portrait panel ("Stylus only"). */
@Composable
private fun StyledSwitchLine(item: BarItem, onClick: () -> Unit) {
    val c = Oi.colors
    val shape = RoundedCornerShape(16.dp)
    val on = item.selected
    Row(
        Modifier.spotlight(item.title, shape).fillMaxWidth().height(58.dp).clip(shape)
            .background(if (on) c.primarySoft else c.field)
            .then(if (on) Modifier.border(1.dp, c.primary, shape) else Modifier)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(c.card), contentAlignment = Alignment.Center) {
            item.icon(if (on) c.onPrimarySoft else c.textMuted)
        }
        Column(Modifier.weight(1f)) {
            Text(item.title, style = PanelTitle, color = if (on) c.onPrimarySoft else c.text)
            Text(item.sub, style = PanelSub.copy(fontSize = 11.5.sp), color = if (on) c.onPrimarySoft else c.textMuted)
        }
        OiSwitch(on) { onClick() }
    }
}

/** A square-ish quick tile: icon, title, one line under it. */
@Composable
private fun PanelTile(item: BarItem, onClick: () -> Unit) {
    val c = Oi.colors
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier.fillMaxWidth().spotlight(item.title, shape).height(82.dp).clip(shape).background(c.field).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item.icon(c.textMuted)
        Column {
            Text(item.title, style = TileTitle, color = c.text, maxLines = 1)
            Text(item.sub, style = PanelSub, color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A full-width row: icon, title and [sub], then a switch, or a dot while it's on and an arrow. */
@Composable
internal fun PanelLine(item: BarItem, sub: String, modifier: Modifier, onClick: () -> Unit) {
    val c = Oi.colors
    val shape = RoundedCornerShape(14.dp)
    val on = item.switch && item.selected
    Row(
        modifier.spotlight(item.title, shape).fillMaxWidth().height(if (item.switch) 56.dp else 54.dp).clip(shape).background(c.field)
            .clickable(enabled = item.enabled, onClick = onClick).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (item.panelIcon != null) SymIcon(item.panelIcon, size = 20.dp, tint = if (on) c.primary else c.textMuted)
        else item.icon(if (on) c.primary else c.textMuted)
        Column(Modifier.weight(1f)) {
            Text(item.title, style = if (item.switch) PanelTitle else TileTitle, color = c.text, maxLines = 1)
            if (sub.isNotEmpty()) {
                if (item.switch) Text(sub, style = PanelSub.copy(fontSize = 11.5.sp), color = c.textMuted)
                else Text(sub, style = PanelSub, color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (item.switch) OiSwitch(item.selected) { onClick() }
        else {
            if (item.selected || item.panelDot) Box(Modifier.size(7.dp).background(c.primary, CircleShape))
            SymIcon(Sym.ChevronRight, size = 18.dp, tint = c.textFaint)
        }
    }
}

/** A small action, two of which fit beside each other. */
@Composable
internal fun PanelAction(item: BarItem, modifier: Modifier, onClick: () -> Unit) {
    val c = Oi.colors
    val shape = RoundedCornerShape(14.dp)
    val tint = if (!item.enabled) c.textFaint else if (item.danger) c.danger else c.text
    Row(
        modifier.spotlight(item.title, shape).height(44.dp).clip(shape).background(c.field).clickable(enabled = item.enabled, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        item.icon(tint)
        Text(item.title, style = TileTitle.copy(fontSize = 12.5.sp), color = tint, maxLines = 1)
    }
}
