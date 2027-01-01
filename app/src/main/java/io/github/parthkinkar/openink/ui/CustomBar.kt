package io.github.parthkinkar.openink.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider

/** A button that can be on a bar, or in its ⋯ menu. */
internal class BarItem(
    val id: String, val label: String,
    val selected: Boolean = false, val enabled: Boolean = true, val danger: Boolean = false,
    /** In the menu: one of the icons at the top, not a line of its own. */
    val small: Boolean = false,
    /** In the menu: a tap doesn't close it. */
    val stays: Boolean = false,
    /** What a tap opens beside the button. Always there, as it may have a dialog of its own. */
    val popup: (@Composable (open: Boolean, close: () -> Unit) -> Unit)? = null,
    /** A tap shows these icons to choose from: in the menu below the button, on the bar beside it. */
    val choices: List<BarChoiceItem>? = null,
    /** On a notebook's panel: its name and the line under it; null as a [live] line leaves the row out. */
    val title: String = label, val sub: String = "", val live: (() -> String?)? = null,
    /** There as a row with a switch. */
    val switch: Boolean = false,
    /** Buttons that belong together: there's a line where another group starts. */
    val group: Int = 0,
    /** Something is running, or this is the way out: it stays on the bar wherever it was put. */
    val insists: Boolean = false,
    /** On the bar: looks of its own ([open]: its popup is). */
    val own: (@Composable (open: Boolean, onClick: () -> Unit) -> Unit)? = null,
    /** On a notebook's panel: icon symbol to use in place of [icon], a dot beside the arrow, and placed after a divider at the end. */
    val panelIcon: String? = null,
    val panelDot: Boolean = false,
    val panelFoot: Boolean = false,
    /** Whether being [selected] puts a dot on the ⋯ button while in its menu. */
    val countsForDot: Boolean = true,
    /** A divider appears after this row in the ⋯ menu when it isn't the last row. */
    val dividerAfter: Boolean = false,
    /** Optional minimum row height in the ⋯ menu. */
    val minHeight: Dp = Dp.Unspecified,
    /** Optional size of each choice icon inside an expanded menu box. */
    val choiceSize: Int = 42,
    /** Something that's switched on and off, for screen readers. */
    val toggle: Boolean = false,
    /** Asked at every tap on a button with a popup: true = the second of two quick ones, which leaves it open. */
    val again: () -> Boolean = { false },
    val onClick: () -> Unit = {},
    val icon: @Composable (Color) -> Unit,
)

internal class BarChoiceItem(val label: String, val onClick: () -> Unit, val icon: @Composable (Color) -> Unit)

/** [BarItem] with a symbol. */
internal fun symItem(
    id: String, sym: String, label: String, selected: Boolean = false, danger: Boolean = false, small: Boolean = false,
    minHeight: Dp = Dp.Unspecified, onClick: () -> Unit,
) = BarItem(id, label, selected, danger = danger, small = small, minHeight = minHeight, onClick = onClick) { SymIcon(sym, size = 20.dp, tint = it) }

/** Actions that belong together behind one button, null if there are none. A group of one is that action's own button. */
internal fun groupItem(id: String, label: String, sym: String, actions: List<GroupAction>): BarItem? {
    if (actions.isEmpty()) return null
    actions.singleOrNull()?.let { only -> return symItem(id, only.sym, only.label, selected = only.active, onClick = only.onClick) }
    return menuItem(id, label, label, 240.dp, selected = actions.any { it.active }, icon = { SymIcon(sym, size = 20.dp, tint = it) }) { close ->
        actions.forEach { a -> OiMenuItem(a.label, a.sym, onClick = { close(); a.onClick() }) }
    }
}

/** [BarItem] that opens a menu. */
internal fun menuItem(
    id: String, label: String, menuLabel: String?, width: Dp, selected: Boolean = false, icon: @Composable (Color) -> Unit,
    menu: @Composable (close: () -> Unit) -> Unit,
) = BarItem(id, label, selected, icon = icon, popup = { open, close ->
    OiMenu(open, close, width = width) {
        if (menuLabel != null) OiMenuLabel(menuLabel)
        menu(close)
    }
})

/** What a bar looks like: beside what's picked, a tool's settings, or the toolbar and what's beside it. */
internal enum class BarLook { CONTEXT, DOCK }

/** The notebook's panel, in place of the ⋯ menu: its [width], lines above the first row of a group, and what's always at its end. */
internal class BarPanel(val width: Dp, val captions: Map<Int, String> = emptyMap(), val foot: @Composable (close: () -> Unit) -> Unit = {})

/** Where what's being dragged would go. [Menu.before] is null for its end, and the menu itself says nothing about the place. */
private sealed interface Drop {
    data class Bar(val before: String?) : Drop
    data class Menu(val before: String? = null, val placed: Boolean = false) : Drop
    data object Hide : Drop
}

private class Dragging(val item: BarItem, val from: BarPlace, val at: Offset, val drop: Drop?)

/**
 * A bar the user arranges: hold a button and drag it to another place, onto ⋯ to put it in that menu,
 * or onto Hide; what's in the menu can be dragged onto the bar. [items]: the buttons there are now,
 * [standard]: where all of them are to begin with. [start] and [end] stay where they are and in view.
 */
@Composable
internal fun CustomBar(
    items: List<BarItem>, standard: BarLayout, saved: BarSaved,
    look: BarLook = BarLook.CONTEXT, vertical: Boolean = false,
    start: (@Composable () -> Unit)? = null, end: (@Composable () -> Unit)? = null,
    /** False: ⋯ is only there with something in its menu, and while a button is dragged. */
    moreStays: Boolean = true,
    /** False: no divider before ⋯ (e.g. a shape's bar). */
    moreDivider: Boolean = true,
    /** Whether what's hidden counts as something in the menu. */
    hiddenCounts: (BarItem) -> Boolean = { true },
    /** In the ⋯ menu: show small items as a single icon row with expandable choice boxes (true) or as labelled sections (false). */
    compactMore: Boolean = false,
    /** Optional non-movable shortcut shown at the end of the compact icon row when its item is on the bar. */
    moreShortcut: BarItem? = null,
    panel: BarPanel? = null,
    /** A narrow screen: the buttons are on the panel too, and stay as they are. */
    folded: Boolean = false,
) {
    val layout = remember(saved.layout, standard) { saved.layout?.completed(standard) ?: standard }
    val byId = items.associateBy { it.id }
    fun shown(place: BarPlace) = layout.of(place).mapNotNull { byId[it] }
    val placed = shown(BarPlace.BAR)
    val forced = if (folded) items.filter { it.insists } else items.filter { it.insists && layout.placeOf(it.id) != BarPlace.BAR }
    val onBar = (if (folded) emptyList() else placed) + forced
    val inMenu = shown(BarPlace.MENU)
    val hidden = shown(BarPlace.HIDDEN)

    var menu by remember { mutableStateOf(false) }
    var showHidden by remember { mutableStateOf(false) }
    // Which button's popup is open.
    var opened by remember { mutableStateOf<String?>(null) }
    var dragging by remember { mutableStateOf<Dragging?>(null) }
    // Where things are on the screen.
    val spots = remember { mutableStateMapOf<String, Rect>() }
    val lines = remember { HashMap<String, Rect>() }
    var whole by remember { mutableStateOf(Rect.Zero) }
    var strip by remember { mutableStateOf(Rect.Zero) }
    var more by remember { mutableStateOf(Rect.Zero) }
    var hide by remember { mutableStateOf(Rect.Zero) }
    var list by remember { mutableStateOf(Rect.Zero) }
    val density = LocalDensity.current
    val near = with(density) { 22.dp.toPx() }
    val current by rememberUpdatedState(layout)
    val row by rememberUpdatedState(onBar)
    val rows by rememberUpdatedState(inMenu)
    val upright by rememberUpdatedState(vertical)

    // Someone looks for what a button in here does.
    if (look == BarLook.DOCK) LaunchedEffect(Spotlight.names) {
        fun lit(l: List<BarItem>) = l.any { Spotlight.lights(it.title) || Spotlight.lights(it.label) }
        if (lit(inMenu) || lit(hidden) || folded && lit(placed)) { menu = true; showHidden = lit(hidden) }
    }

    fun dropAt(at: Offset, item: BarItem, from: BarPlace): Drop? = when {
        hide.contains(at) -> Drop.Hide
        more.inflate(with(density) { 6.dp.toPx() }).contains(at) -> if (from == BarPlace.MENU) null else Drop.Menu()
        // Its edge too, which is closer to the bar than to the rows.
        panel != null && menu && list.inflate(with(density) { 14.dp.toPx() }).contains(at) ->
            Drop.Menu(dropBefore(at.y, rows.filter { it.id != item.id }.mapNotNull { i -> lines[i.id]?.let { i.id to it.center.y } }), placed = true)
        whole.inflate(near).contains(at) -> {
            val along = if (upright) at.y.coerceIn(strip.top, maxOf(strip.top, strip.bottom)) else at.x.coerceIn(strip.left, maxOf(strip.left, strip.right))
            Drop.Bar(dropBefore(along, row.filter { it.id != item.id && current.placeOf(it.id) == BarPlace.BAR }.mapNotNull { i -> spots[i.id]?.let { i.id to if (upright) it.center.y else it.center.x } }))
        }
        else -> null
    }
    fun save(new: BarLayout) { if (new != current) saved.onLayout(new.takeIf { it != standard }) }
    fun drop(d: Dragging) = when (val to = d.drop) {
        null -> {}
        is Drop.Bar -> { menu = false; save(current.moved(d.item.id, BarPlace.BAR, to.before)) }
        is Drop.Menu -> save(current.moved(d.item.id, BarPlace.MENU, to.before))
        Drop.Hide -> save(current.moved(d.item.id, BarPlace.HIDDEN))
    }
    @Composable
    fun Modifier.draggedFrom(place: BarPlace, item: BarItem) = if (folded) this else dragAway(
        item.id,
        canStart = { dragging == null },
        onMove = { at ->
            if (dragging == null) { opened = null; hide = Rect.Zero }
            dragging = Dragging(item, place, at, dropAt(at, item, place))
        },
        onEnd = { dropped ->
            val d = dragging
            if (d?.item?.id == item.id) {
                dragging = null
                if (dropped) drop(d)
            }
        },
    ).alpha(if (dragging?.item?.id == item.id) 0.35f else 1f)

    val c = Oi.colors
    fun open(id: String, on: Boolean) { if (on) opened = id else if (opened == id) opened = null }
    val middle: @Composable () -> Unit = {
        val before = (dragging?.drop as? Drop.Bar)?.let { it.before ?: "" }
        // The last one that stays: what's dropped at the end goes after it.
        val last = onBar.lastOrNull { it.id != dragging?.item?.id }?.id
        val starts = if (folded) onBar.indices.map { it > 0 } else groupStarts(onBar.map { it.group })
        onBar.forEachIndexed { i, item ->
            key(item.id) {
                if (starts[i]) { if (look == BarLook.CONTEXT) ContextDivider() else BarDivider(vertical, dock = look == BarLook.DOCK) }
                Box(
                    Modifier.onGloballyPositioned { spots[item.id] = it.onScreen() }
                        .marked(start = before == item.id, end = before == "" && item.id == last, c.primary, vertical)
                        .draggedFrom(BarPlace.BAR, item),
                ) {
                    val opens = item.popup != null || item.choices != null
                    val isOpen = opened == item.id
                    val tap = { if (opens) { val again = item.again(); open(item.id, again || !isOpen) } else item.onClick() }
                    when {
                        item.own != null -> item.own.invoke(isOpen, tap)
                        else -> LookButton(look, item, item.selected || isOpen, tap)
                    }
                    item.popup?.invoke(isOpen) { open(item.id, false) }
                    item.choices?.let { list -> OiMenu(isOpen, { open(item.id, false) }, width = (list.size * 42).coerceAtLeast(92).dp) { Choices(list, item.choiceSize) { open(item.id, false) } } }
                }
            }
        }
        if (end != null) {
            if (onBar.isNotEmpty()) { if (look == BarLook.CONTEXT) ContextDivider() else BarDivider(vertical, dock = look == BarLook.DOCK) }
            end()
        }
    }
    val hasMore = moreStays || folded || dragging != null || menu || inMenu.isNotEmpty() || hidden.any(hiddenCounts)
    val tail: (@Composable () -> Unit)? = if (!hasMore) null else { {
        if ((onBar.isNotEmpty() || start != null || end != null) && moreDivider) {
            if (look == BarLook.CONTEXT) ContextDivider() else BarDivider(vertical, dock = look == BarLook.DOCK)
        }
        Box(Modifier.onGloballyPositioned { more = it.onScreen() }) {
            val target = (dragging?.drop as? Drop.Menu)?.placed == false
            val on = menu || target
            MoreButton(look, on = on, name = if (panel != null) "More options" else "More") { menu = !menu }
            Box(Modifier.matchParentSize(), contentAlignment = Alignment.Center) {
                val tint = if (on) c.onPrimarySoft else c.textMuted
                val menuAll = inMenu + if (folded) placed else emptyList()
                MoreGlyph(tint, on = on, dot = look == BarLook.DOCK && menuAll.any { it.selected && it.countsForDot }, panelDot = panel != null)
            }
            fun openFromMenu(item: BarItem) { menu = false; opened = item.id }
            fun show(item: BarItem) = save(if (panel == null && look != BarLook.DOCK) current.moved(item.id, BarPlace.MENU) else current.moved(item.id, standard.placeOf(item.id)?.takeIf { it != BarPlace.HIDDEN } ?: BarPlace.BAR))
            val arranged = layout != standard
            val showFooter = arranged || hidden.isNotEmpty()
            val footer: @Composable () -> Unit = {
                HiddenOnes(hidden, showHidden, { showHidden = it }, arranged = arranged, movable = !folded, ::show, onReset = { showHidden = false; saved.onLayout(null) }) { Modifier.draggedFrom(BarPlace.HIDDEN, it) }
            }
            if (panel == null) OiMenu(menu, { menu = false }, width = 236.dp) {
                // Out of the way, to see the bar behind it.
                Column(Modifier.alpha(if (dragging?.from?.let { it != BarPlace.BAR } == true) 0.5f else 1f)) {
                    val shortcut = moreShortcut?.takeIf { sc -> onBar.any { it.id == sc.id } }
                    MoreMenu(inMenu, compactMore, shortcut, showFooter, onOpen = ::openFromMenu, onClose = { menu = false }) { Modifier.draggedFrom(BarPlace.MENU, it) }
                    if (showFooter) footer()
                }
            } else if (menu) ClusterPanel(alignEnd = true, width = panel.width, onDismiss = { menu = false }) {
                val at = (dragging?.drop as? Drop.Menu)?.takeIf { it.placed }
                if (folded && placed.isNotEmpty()) { PanelRows(placed, emptyMap(), { menu = false }, ::openFromMenu) { Modifier }; CardDivider() }
                Column(Modifier.onGloballyPositioned { list = it.onScreen() }, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val last = inMenu.lastOrNull { it.id != dragging?.item?.id }?.id
                    PanelRows(inMenu, panel.captions, { menu = false }, ::openFromMenu) { item ->
                        Modifier.onGloballyPositioned { lines[item.id] = it.onScreen() }
                            .marked(start = at != null && at.before == item.id, end = at != null && at.before == null && item.id == last, c.primary, vertical = true)
                            .draggedFrom(BarPlace.MENU, item)
                    }
                }
                if (inMenu.isNotEmpty()) CardDivider()
                panel.foot { menu = false }
                if (showFooter) footer()
            }
            for (item in inMenu + if (folded) placed.filter { !it.insists } else emptyList()) key(item.id) { item.popup?.invoke(opened == item.id) { open(item.id, false) } }
        }
    } }
    Box(Modifier.onGloballyPositioned { whole = it.onScreen() }) {
        val lead: (@Composable () -> Unit)? = start?.let { s -> { s(); if (onBar.isNotEmpty() || end != null) BarDivider(vertical, dock = look == BarLook.DOCK) } }
        BarFrame(look, vertical, lead, hasMiddle = onBar.isNotEmpty() || end != null, strip = Modifier.onGloballyPositioned { strip = it.onScreen() }, middle = middle, tail = tail)
        dragging?.takeIf { it.at != Offset.Unspecified }?.let { d ->
            Popup(popupPositionProvider = remember(density, panel != null) { HidePlace(panel != null, with(density) { 10.dp.roundToPx() }) }) {
                if (d.from != BarPlace.HIDDEN) DragPill(Sym.VisibilityOff, "Hide", d.drop == Drop.Hide, Modifier.onGloballyPositioned { hide = it.onScreen() })
            }
            Dragged(d.at, whole.topLeft) { DragPill(null, d.item.title, d.drop != null, Modifier) { d.item.icon(it) } }
        }
    }
}

/** The surface of a bar: [middle] scrolls when there's too little room, [start] and [tail] stay in view. */
@Composable
private fun BarFrame(look: BarLook, vertical: Boolean, start: (@Composable () -> Unit)?, hasMiddle: Boolean, strip: Modifier, middle: @Composable () -> Unit, tail: (@Composable () -> Unit)?) {
    if (look == BarLook.CONTEXT) {
        ContextBar {
            start?.invoke()
            Row(Modifier.weight(1f, fill = false).then(strip).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) { middle() }
            tail?.invoke()
        }
        return
    }
    val across = 6.dp
    val along = 8.dp
    val edgeGap = 2.dp
    FloatingBar(dock = true) {
        if (vertical) Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (start != null) Column(
                Modifier.padding(start = across, end = across, top = along, bottom = if (hasMiddle || tail != null) edgeGap else along),
                Arrangement.spacedBy(edgeGap), Alignment.CenterHorizontally,
            ) { start() }
            if (hasMiddle) Column(
                Modifier.weight(1f, fill = false).then(strip).verticalScroll(rememberScrollState())
                    .padding(start = across, end = across, top = if (start == null) along else 0.dp, bottom = if (tail == null) along else edgeGap),
                Arrangement.spacedBy(edgeGap, Alignment.CenterVertically), Alignment.CenterHorizontally,
            ) { middle() }
            if (tail != null) Column(
                Modifier.padding(start = across, end = across, top = if (start == null && !hasMiddle) along else 0.dp, bottom = along),
                Arrangement.spacedBy(edgeGap), Alignment.CenterHorizontally,
            ) { tail() }
        } else Row(verticalAlignment = Alignment.CenterVertically) {
            if (start != null) Row(
                Modifier.padding(start = along, top = across, bottom = across, end = if (hasMiddle || tail != null) edgeGap else along),
                Arrangement.spacedBy(edgeGap), Alignment.CenterVertically,
            ) { start() }
            if (hasMiddle) Row(
                Modifier.weight(1f, fill = false).then(strip).horizontalScroll(rememberScrollState())
                    .padding(start = if (start == null) along else 0.dp, end = if (tail == null) along else edgeGap, top = across, bottom = across),
                Arrangement.spacedBy(edgeGap, Alignment.CenterHorizontally), Alignment.CenterVertically,
            ) { middle() }
            if (tail != null) Row(
                Modifier.padding(start = if (start == null && !hasMiddle) along else 0.dp, end = along, top = across, bottom = across),
                Arrangement.spacedBy(edgeGap), Alignment.CenterVertically,
            ) { tail() }
        }
    }
}

@Composable
private fun LookButton(look: BarLook, item: BarItem, on: Boolean, onClick: () -> Unit) {
    val c = Oi.colors
    val icon: @Composable (Color) -> Unit = { tint -> item.icon(if (item.danger && item.enabled) c.danger else tint) }
    val says = Modifier.toggles(item)
    when (look) {
        BarLook.CONTEXT -> ContextButton(item.label, selected = on, enabled = item.enabled, onClick = onClick, icon = icon)
        BarLook.DOCK -> BarButton(
            onClick = onClick, enabled = item.enabled, name = item.label.substringBefore(": tap"),
            modifier = Modifier.spotlight(item.label, CircleShape).then(if (on) Modifier.background(c.primarySoft, CircleShape).border(1.dp, c.primary, CircleShape) else Modifier)
                .semantics { contentDescription = item.label }.then(says),
        ) { icon(if (!item.enabled) c.textFaint else if (on) c.onPrimarySoft else c.textMuted) }
    }
}

private fun Modifier.toggles(item: BarItem) = if (!item.toggle) this else semantics { role = Role.Switch; toggleableState = ToggleableState(item.selected) }

/** The ⋯ button without its icon. */
@Composable
private fun MoreButton(look: BarLook, on: Boolean, name: String, onClick: () -> Unit) {
    val c = Oi.colors
    val size = if (look == BarLook.CONTEXT) 38.dp else BarButtonSize
    Box(
        Modifier.hoverName(name).size(size).clip(CircleShape)
            .then(if (on) Modifier.background(c.primarySoft).border(1.dp, c.primary, CircleShape) else Modifier)
            .clickable(onClick = onClick).semantics { contentDescription = name },
    )
}

@Composable
private fun MoreGlyph(tint: Color, on: Boolean, dot: Boolean, panelDot: Boolean) {
    if (!panelDot) {
        SymIcon(Sym.MoreHoriz, size = 20.dp, tint = tint)
        return
    }
    val c = Oi.colors
    Box(Modifier.size(BarButtonSize), contentAlignment = Alignment.Center) {
        SymIcon(Sym.MoreHoriz, size = 20.dp, tint = tint)
        if (dot && !on) {
            Box(Modifier.align(Alignment.TopStart).offset(x = 27.dp, y = 6.dp).size(7.dp).background(c.primary, CircleShape).border(1.5.dp, c.card, CircleShape))
        }
    }
}

/** The rows of a notebook's panel; two [BarItem.small] ones after each other share a line. */
@Composable
internal fun PanelRows(items: List<BarItem>, captions: Map<Int, String>, close: () -> Unit, onOpen: (BarItem) -> Unit, drag: @Composable (BarItem) -> Modifier) {
    val subs = remember { HashMap<String, String?>() }
    val here = items.filter { i -> i.live == null || subs.getOrPut(i.id) { i.live.invoke() } != null }
    val starts = groupStarts(here.map { it.group })
    val sorted = starts.count { it } + 1 == here.map { it.group }.toSet().size
    fun tap(item: BarItem) { if (item.popup != null) onOpen(item) else { if (!item.stays) close(); item.onClick() } }
    var i = 0
    while (i < here.size) {
        val item = here[i]
        val pair = here.getOrNull(i + 1)?.takeIf { item.small && it.small }
        if (starts[i]) CardDivider()
        // Only while the page's own things are together.
        if (sorted && (i == 0 || starts[i])) captions[item.group]?.let { Text(it, style = OiType.Caps, color = Oi.colors.textFaint, modifier = Modifier.padding(start = 4.dp)) }
        if (item.small) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (one in listOfNotNull(item, pair)) key(one.id) { PanelAction(one, drag(one).weight(1f)) { tap(one) } }
        } else key(item.id) { PanelLine(item, subs[item.id] ?: item.sub, drag(item)) { tap(item) } }
        i += if (pair != null) 2 else 1
    }
}

/** What the user hid, and Reset. */
@Composable
internal fun HiddenOnes(
    hidden: List<BarItem>, open: Boolean, onOpen: (Boolean) -> Unit, arranged: Boolean, movable: Boolean, onShow: (BarItem) -> Unit, onReset: () -> Unit,
    drag: @Composable (BarItem) -> Modifier,
) {
    val c = Oi.colors
    Column {
        if (hidden.isNotEmpty()) {
            OiMenuRow("Hidden (${hidden.size})", selected = false, onClick = { onOpen(!open) }) { SymIcon(if (open) Sym.Visibility else Sym.VisibilityOff, size = 20.dp, tint = it) }
            // A tap puts one back.
            if (open) for (line in hidden.chunked(ICONS)) IconLine(line, drag = drag, selected = { false }, onShow, prefix = "Show ")
        }
        if (movable || arranged) Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (movable) "Hold and drag to rearrange" else "", style = OiType.Meta, color = c.textFaint, modifier = Modifier.weight(1f).padding(vertical = 8.dp))
            if (arranged) Text(
                "Reset", style = OiType.Meta, color = c.primary,
                modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onReset).padding(horizontal = 8.dp, vertical = 8.dp),
            )
        }
    }
}

/** What's behind ⋯: either a row of icons or labelled icon sections, then the rest below them. */
@Composable
private fun MoreMenu(
    items: List<BarItem>, compact: Boolean, shortcut: BarItem?, footerDivider: Boolean,
    onOpen: (BarItem) -> Unit, onClose: () -> Unit, drag: @Composable (BarItem) -> Modifier,
) {
    var choosing by remember { mutableStateOf<String?>(null) }
    fun tap(item: BarItem) = when {
        item.choices != null -> choosing = if (choosing == item.id) null else item.id
        item.popup != null -> onOpen(item)
        else -> { if (!item.stays) onClose(); item.onClick() }
    }
    val (small, rows) = items.partition { it.small }
    if (compact) {
        val rowItems = if (shortcut != null && small.size < ICONS) small + shortcut else small
        for (line in rowItems.chunked(ICONS)) {
            val extra = if (shortcut != null && line.any { it === shortcut }) shortcut else null
            IconLine(line, drag, selected = { it.selected || it.id == choosing }, onClick = { if (it === extra) { onClose(); it.onClick() } else tap(it) }, fixed = extra)
            line.firstOrNull { it.id == choosing }?.choices?.let { list ->
                Box(Modifier.fillMaxWidth().padding(vertical = 2.dp).clip(RoundedCornerShape(12.dp)).background(Oi.colors.field)) {
                    Choices(list, line.first { it.id == choosing }.choiceSize, onClose)
                }
            }
        }
    } else {
        for (item in small) key(item.id) {
            if (item.enabled && item.choices != null) {
                OiMenuLabel(item.title)
                Box(drag(item).fillMaxWidth().padding(vertical = 2.dp).clip(RoundedCornerShape(12.dp)).background(Oi.colors.field)) {
                    Choices(item.choices, item.choiceSize, onClose)
                }
            }
        }
    }
    val hasSmall = if (compact) small.isNotEmpty() || shortcut != null else small.any { it.enabled && it.choices != null }
    if (hasSmall && rows.isNotEmpty()) OiMenuDivider()
    rows.forEachIndexed { idx, item ->
        key(item.id) {
            Box(drag(item)) {
                if (item.minHeight != Dp.Unspecified) OiMenuRow(item.title, item.selected, onClick = { tap(item) }, enabled = item.enabled, danger = item.danger, minHeight = item.minHeight, leading = item.icon)
                else OiMenuRow(item.title, item.selected, onClick = { tap(item) }, enabled = item.enabled, danger = item.danger, leading = item.icon)
            }
            if (item.dividerAfter && idx < rows.lastIndex) OiMenuDivider()
        }
    }
    if (footerDivider && (hasSmall || rows.isNotEmpty())) OiMenuDivider()
}

@Composable
private fun IconLine(
    line: List<BarItem>, drag: @Composable (BarItem) -> Modifier, selected: (BarItem) -> Boolean,
    onClick: (BarItem) -> Unit, prefix: String = "", fixed: BarItem? = null,
) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        for (item in line) key(item.id) {
            val m = if (item === fixed) Modifier else drag(item)
            Box(m) {
                MoreIcon(
                    prefix + item.label, selected(item), item.enabled || prefix.isNotEmpty(), { onClick(item) },
                    modifier = Modifier.spotlight(item.title, RoundedCornerShape(12.dp)).toggles(item),
                ) { item.icon(if (item.danger) Oi.colors.danger else it) }
            }
        }
        // They keep their places when there are fewer.
        repeat(ICONS - line.size) { Spacer(Modifier.size(42.dp)) }
    }
}

@Composable
private fun Choices(list: List<BarChoiceItem>, size: Int, close: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        for (o in list) MoreIcon(o.label, onClick = { close(); o.onClick() }, size = size) { o.icon(it) }
    }
}

@Composable
private fun MoreIcon(label: String, selected: Boolean = false, enabled: Boolean = true, onClick: () -> Unit, size: Int = 42, modifier: Modifier = Modifier, icon: @Composable (Color) -> Unit) {
    val c = Oi.colors
    Box(
        modifier.hoverName(label).size(size.dp).clip(RoundedCornerShape(12.dp)).background(if (selected) c.primarySoft else Color.Transparent)
            .clickable(enabled = enabled, onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { icon(if (!enabled) c.textFaint else if (selected) c.onPrimarySoft else c.textMuted) }
}

/** What's being dragged, or a place to drop it; highlighted while letting go would do something. */
@Composable
private fun DragPill(sym: String?, text: String, on: Boolean, modifier: Modifier, icon: @Composable (Color) -> Unit = {}) {
    val c = Oi.colors
    val shape = RoundedCornerShape(20.dp)
    val ink = if (on) c.onPrimarySoft else c.text
    Row(
        modifier.shadow(8.dp, shape).clip(shape).background(if (on) c.primarySoft else c.card).border(1.dp, if (on) c.primary else c.outline, shape)
            .height(40.dp).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (sym != null) SymIcon(sym, size = 18.dp, tint = ink) else icon(ink)
        Text(text, style = SmallStrong, color = ink, maxLines = 1)
    }
}

/** A line beside a button, or over or under it: what's dragged would go there. */
private fun Modifier.marked(start: Boolean, end: Boolean, color: Color, vertical: Boolean = false) = if (!start && !end) this else drawWithContent {
    drawContent()
    val w = 3.dp.toPx()
    val inset = 4.dp.toPx()
    if (vertical) drawRoundRect(color, Offset(inset, if (start) 0f else size.height - w), Size(size.width - 2 * inset, w), CornerRadius(w / 2))
    else drawRoundRect(color, Offset(if (start) 0f else size.width - w, inset), Size(w, size.height - 2 * inset), CornerRadius(w / 2))
}

/** Above the bar's start, or below it when there's no room. [left]: at the left of it instead, clear of the panel below it. */
private class HidePlace(private val left: Boolean, private val gap: Int) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        if (left) return IntOffset((anchorBounds.left - gap - popupContentSize.width).coerceAtLeast(0), anchorBounds.bottom + gap)
        val above = anchorBounds.top - gap - popupContentSize.height
        return IntOffset(anchorBounds.left, if (above >= 0) above else anchorBounds.bottom + gap)
    }
}

/** So many icons are in a row of the menu. */
private const val ICONS = 5
