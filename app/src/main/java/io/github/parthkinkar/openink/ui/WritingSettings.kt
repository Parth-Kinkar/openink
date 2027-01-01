package io.github.parthkinkar.openink.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import io.github.parthkinkar.openink.canvas.FastScroll
import io.github.parthkinkar.openink.settings.AppSettings
import io.github.parthkinkar.openink.settings.SettingsRepository
import io.github.parthkinkar.openink.settings.TapAction
import io.github.parthkinkar.openink.settings.ThemeMode
import io.github.parthkinkar.openink.settings.ToolId
import io.github.parthkinkar.openink.settings.ToolbarPosition

/**
 * The settings of one of the [InNotebookCategories]: the same page in the library's Settings
 * ([LibrarySettingsScreen]) and in the panel inside a notebook ([SettingsPanel]). The row called
 * [highlightedId] (an id of [settingsSearchIndex]) scrolls into view and lights up. Every change is
 * saved at once.
 */
@Composable
internal fun WritingSettings(category: SettingsCategory, settings: AppSettings, repo: SettingsRepository, highlightedId: String?) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        when (category) {
            SettingsCategory.APPEARANCE -> AppearanceSettings(settings, repo, highlightedId)
            SettingsCategory.TOOLBAR -> ToolbarSettings(settings, repo, highlightedId)
            SettingsCategory.PEN_ERASER -> PenEraserSettings(settings, repo, highlightedId)
            SettingsCategory.HOVER_TAPS -> HoverTapsSettings(settings, repo, highlightedId)
            SettingsCategory.TABS_SCROLLING -> TabsScrollingSettings(settings, repo, highlightedId)
            SettingsCategory.FONTS -> FontsSettings(highlightedId)
            SettingsCategory.HANDWRITING -> {
                Box(Modifier.flashScrollTarget(highlightedId?.startsWith("hw_") == true)) { HandwritingSettingsCard(settings) }
                // Switched off, the card itself says what switching it on does.
                if (settings.handwritingOn) SettingsNote("Your writing is read on this tablet and never uploaded. Google's ML Kit sends Google diagnostic data about itself.")
            }
            else -> {}
        }
    }
}

@Composable
private fun AppearanceSettings(settings: AppSettings, repo: SettingsRepository, lit: String?) {
    SettingsGroup {
        Box(Modifier.flashScrollTarget(lit == "appearance_theme")) {
            SettingsSegmentedRow(
                title = "Theme",
                options = ThemeMode.entries.map { it.label },
                selected = ThemeMode.entries.indexOf(settings.theme),
                fontSize = 13.5f,
                hint = "Paper keeps its colour. The moon button in a notebook darkens it.",
                highlighted = lit == "appearance_theme",
                onSelect = { repo.setTheme(ThemeMode.entries[it]) },
            )
        }
        SettingsInsetRule()
        SwitchRow("appearance_pure_black", lit, "Pure black", "The dark theme in true black. Saves power on OLED screens.", settings.pureBlack, repo::setPureBlack)
        SettingsInsetRule()
        SwitchRow("appearance_awake", lit, "Keep the screen awake", "While a notebook is open. Uses more battery.", settings.keepScreenOn, repo::setKeepScreenOn)
    }
    Section("Night mode") {
        SwitchRow("appearance_night_black", lit, "Pure black night mode", "Black pages and background instead of dark grey.", settings.nightBlackPaper, repo::setNightBlackPaper)
        SettingsInsetRule()
        SwitchRow("appearance_darken_pics", lit, "Darken pictures in night mode", "Imported PDFs always darken with the page.", settings.nightInvertPictures, repo::setNightInvertPictures)
    }
}

@Composable
private fun ToolbarSettings(settings: AppSettings, repo: SettingsRepository, lit: String?) {
    val c = Oi.colors
    val shown = settings.toolOrder.count { it !in settings.hiddenTools }
    SettingsGroup {
        Box(Modifier.flashScrollTarget(lit == "notebooks_position")) {
            Row(
                Modifier.fillMaxWidth().background(settingsHighlightBackground(lit == "notebooks_position")).padding(horizontal = 20.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Position", style = aiText(14.5f, FontWeight.Medium), color = c.text, modifier = Modifier.weight(1f))
                PositionPill(settings.toolbarPosition, repo::setToolbarPosition)
            }
        }
        SettingsInsetRule()
        Box(Modifier.flashScrollTarget(lit == "notebooks_tools")) {
            Row(
                Modifier.fillMaxWidth().background(settingsHighlightBackground(lit == "notebooks_tools")).padding(horizontal = 20.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("$shown of ${settings.toolOrder.size} tools shown", style = aiText(14.5f, FontWeight.Medium), color = c.text)
                    Text("Drag to reorder, switch off to hide.", style = aiText(12.5f, lineHeight = 17f), color = c.textMuted)
                }
                SmallPill(onClick = repo::resetToolbar, height = 36.dp, padding = PaddingValues(start = 10.dp, end = 14.dp)) {
                    SymIcon(Sym.RestartAlt, size = 16.dp, tint = c.textMuted)
                    Text("Reset", style = aiText(13f, FontWeight.SemiBold), color = c.text)
                }
            }
        }
        SettingsInsetRule()
        SettingsToolList(settings, repo)
    }
}

@Composable
private fun PenEraserSettings(settings: AppSettings, repo: SettingsRepository, lit: String?) {
    SettingsGroup {
        SwitchRow("notebooks_pressure", lit, "Pressure", "The ballpoint pen draws thicker when pressed. Set how much on its card.", settings.penPressure, repo::setPenPressure)
        SettingsInsetRule()
        SwitchRow("notebooks_hold_straight", lit, "Hold to draw shapes", "Keep the pen still at the end: a line turns straight, and a rough circle, box, triangle, hexagon or arrow turns neat.", settings.holdToStraighten, repo::setHoldToStraighten)
        SettingsInsetRule()
        SwitchRow("notebooks_scribble_erase", lit, "Scribble to erase", "Scribble over writing with the pen to erase it.", settings.scribbleToErase, repo::setScribbleToErase)
        SettingsInsetRule()
        SwitchRow("notebooks_back_to_pen", lit, "Back to the pen after erasing", "Or to the highlighter, after one stroke with the eraser tool.", settings.eraserBackToPen, repo::setEraserBackToPen)
        SettingsInsetRule()
        SwitchRow("notebooks_eraser_grows", lit, "Eraser grows when moving fast", "For the Partial eraser. May lag on older tablets.", settings.eraserGrows, repo::setEraserGrows)
        SettingsInsetRule()
        SwitchRow("notebooks_tap_links", lit, "Open your links with one tap", "Tap anything you linked to go there. Hold it to change or remove the link. Off: a tap on the badge shows the link first.", settings.tapOpensLinks, repo::setTapOpensLinks)
        SettingsInsetRule()
        SwitchRow("notebooks_pdf_links", lit, "Open PDF links with the pen", "Off: links open with a finger, or with the pen in View only.", settings.penOpensLinks, repo::setPenOpensLinks)
        // Only there once something was marked "Not a link".
        if (settings.ignoredLinks.isNotEmpty()) {
            SettingsInsetRule()
            SettingsValueChevronRow(
                title = "Treat them as links again",
                hint = "Marked \"Not a link\": " + settings.ignoredLinks.joinToString(", "),
                onClick = repo::clearIgnoredLinks,
            )
        }
    }
}

@Composable
private fun HoverTapsSettings(settings: AppSettings, repo: SettingsRepository, lit: String?) {
    Section("Hovering pen", "For pens the tablet notices just above the screen.") {
        SwitchRow("appearance_hover_dot", lit, "Dot under the pen", "Shows the ink's colour and width, or the eraser's size.", settings.hoverDot, repo::setHoverDot)
        SettingsInsetRule()
        SwitchRow("appearance_hover_tools", lit, "Tool settings", "Hold the pen above a tool to see its settings.", settings.hoverTools, repo::setHoverTools)
        SettingsInsetRule()
        SwitchRow("appearance_hover_notebooks", lit, "Notebooks on the Back button", "Hold the pen above Back to open another notebook.", settings.hoverNotebooks, repo::setHoverNotebooks)
        SettingsInsetRule()
        SwitchRow("appearance_hover_previews", lit, "Previews of notebooks and pages", "Hold the pen above one to see it larger.", settings.hoverPreviews, repo::setHoverPreviews)
        SettingsInsetRule()
        Box(Modifier.flashScrollTarget(lit == "appearance_hover_delay")) {
            SettingsSliderRow(
                title = "Wait before something opens",
                valueLabel = hoverDelayLabel(settings.hoverDelayMs),
                value = settings.hoverDelayMs, range = 100..1500, step = 100,
                highlighted = lit == "appearance_hover_delay",
                onChange = repo::setHoverDelay,
            )
        }
    }
    Section("Finger taps") {
        SwitchRow("notebooks_double_tap", lit, "Double tap to zoom", "Two quick taps show the whole page, two more fit it to the screen's width. Works while fingers scroll (Stylus only or view only).", settings.doubleTapZoom, repo::setDoubleTapZoom)
        SettingsInsetRule()
        SwitchRow("notebooks_finger_taps", lit, "Tap with two or three fingers", "A quick tap on the page, without moving the fingers.", settings.fingerTaps, repo::setFingerTaps)
        if (settings.fingerTaps) {
            SettingsInsetRule()
            TapActionRow("Two fingers", settings.twoFingerTap, repo::setTwoFingerTap)
            SettingsInsetRule()
            // Some tablets (Motorola, Xiaomi…) keep three-finger touches for themselves: apps never get them.
            TapActionRow("Three fingers", settings.threeFingerTap, repo::setThreeFingerTap, "Nothing happens? Turn off the tablet's own three-finger gestures.")
        }
    }
}

@Composable
private fun TabsScrollingSettings(settings: AppSettings, repo: SettingsRepository, lit: String?) {
    SettingsGroup {
        SwitchRow("notebooks_tabs", lit, "Notebook tabs", "From two open notebooks on. Hold a tab for more.", settings.notebookTabs, repo::setNotebookTabs)
        SettingsInsetRule()
        SwitchRow("notebooks_fast_scroll", lit, "Fast-scroll handle", "Shows while you scroll, from ${FastScroll.MIN_PAGES} pages on. Drag it to go far.", settings.fastScroll, repo::setFastScroll)
        if (settings.fastScroll) {
            SettingsInsetRule()
            SettingsSegmentedRow("Side of the handle", listOf("Left", "Right"), if (settings.fastScrollOnLeft) 0 else 1) { repo.setFastScrollLeft(it == 0) }
        }
    }
}

// ---- Pieces ----

@Composable
private fun Section(title: String, hint: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SettingsSectionLabel(title, hint)
        SettingsGroup(content = content)
    }
}

/** A switch that a search result can point at. */
@Composable
private fun SwitchRow(id: String, lit: String?, title: String, hint: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Box(Modifier.flashScrollTarget(lit == id)) { SettingsSwitchRow(title, hint, checked, onChange, highlighted = lit == id) }
}

@Composable
private fun SettingsNote(text: String) = Text(text, style = aiText(12f, lineHeight = 17f), color = Oi.colors.textMuted)

/** Scrolls this into view when it becomes [active], such as a row that a search result points at. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Modifier.flashScrollTarget(active: Boolean): Modifier {
    val requester = remember { BringIntoViewRequester() }
    LaunchedEffect(active) {
        if (active) requester.bringIntoView()
    }
    return this.bringIntoViewRequester(requester)
}

/**
 * The panel switch (44 × 26; FigCraft "Panels", unlike the tool cards' [OiSwitch]): on = `primary` track with a 20 dp `onPrimary` thumb at the right;
 * off = `field` track with a 1.5 dp `outline` ring and an 18 dp `textMuted` thumb at the left.
 */
@Composable
internal fun PanelSwitch(checked: Boolean, onChange: (Boolean) -> Unit, enabled: Boolean = true) {
    val c = Oi.colors
    val shape = RoundedCornerShape(13.dp)
    Box(
        Modifier
            .size(width = 44.dp, height = 26.dp)
            .graphicsLayer { alpha = if (enabled) 1f else 0.45f }
            .clip(shape)
            .background(if (checked) c.primary else c.field)
            .then(if (checked) Modifier else Modifier.border(1.5.dp, c.outline, shape))
            .clickable(enabled = enabled, role = Role.Switch) { onChange(!checked) },
        contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        if (checked) Box(Modifier.padding(end = 3.dp).size(20.dp).clip(CircleShape).background(c.onPrimary))
        else Box(Modifier.padding(start = 4.dp).size(18.dp).clip(CircleShape).background(c.textMuted))
    }
}

/** A small `field` pill (Reset, Change…, Try again), optionally with the `outline` border. */
@Composable
private fun SmallPill(
    onClick: () -> Unit,
    height: androidx.compose.ui.unit.Dp,
    padding: PaddingValues,
    border: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val shape = RoundedCornerShape(height / 2)
    Row(
        Modifier
            .height(height)
            .clip(shape)
            .background(Oi.colors.field)
            .then(if (border) Modifier.border(1.dp, Oi.colors.outline, shape) else Modifier)
            .clickable(onClick = onClick)
            .padding(padding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        content = content,
    )
}

/** "Two fingers … Undo ▾": what a tap with that many fingers does. */
@Composable
private fun TapActionRow(title: String, current: TapAction, onPick: (TapAction) -> Unit, hint: String? = null) {
    var open by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = aiText(14.5f, FontWeight.Medium), color = Oi.colors.text)
            if (hint != null) Text(hint, style = aiText(12.5f, lineHeight = 17f), color = Oi.colors.textMuted)
        }
        Box {
            SmallPill(onClick = { open = true }, height = 36.dp, padding = PaddingValues(start = 14.dp, end = 12.dp)) {
                Text(current.label, style = OiType.Button.copy(fontSize = 13.5.sp), color = Oi.colors.text)
                SymIcon(Sym.ExpandMore, size = 18.dp, tint = Oi.colors.textMuted)
            }
            OiMenu(expanded = open, onDismiss = { open = false }) {
                OiMenuLabel("$title tap")
                TapAction.entries.forEach { a ->
                    val sym = when (a) {
                        TapAction.UNDO -> Sym.Undo
                        TapAction.REDO -> Sym.Redo
                        TapAction.LAST_TOOL -> Sym.SwapHoriz
                        TapAction.ERASER -> Sym.InkEraser
                        TapAction.NIGHT -> Sym.DarkMode
                        TapAction.BACK -> Sym.ArrowBack
                        TapAction.FORWARD -> Sym.ArrowForward
                        TapAction.NONE -> Sym.Block
                    }
                    OiMenuItem(a.label, sym, onClick = { onPick(a); open = false }, selected = a == current)
                }
            }
        }
    }
}

/** "Top ▾" pill that opens the Toolbar position menu. */
@Composable
private fun PositionPill(current: ToolbarPosition, onPick: (ToolbarPosition) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        SmallPill(onClick = { open = true }, height = 36.dp, padding = PaddingValues(start = 14.dp, end = 12.dp)) {
            Text(current.label, style = OiType.Button.copy(fontSize = 13.5.sp), color = Oi.colors.text)
            SymIcon(Sym.ExpandMore, size = 18.dp, tint = Oi.colors.textMuted)
        }
        OiMenu(expanded = open, onDismiss = { open = false }) {
            OiMenuLabel("Toolbar position")
            ToolbarPosition.entries.forEach { p ->
                val sym = when (p) {
                    ToolbarPosition.TOP -> Sym.ArrowUpward
                    ToolbarPosition.BOTTOM -> Sym.ArrowDownward
                    ToolbarPosition.LEFT -> Sym.ArrowBack
                    ToolbarPosition.RIGHT -> Sym.ArrowForward
                }
                OiMenuItem(p.label, sym, onClick = { onPick(p); open = false }, selected = p == current)
            }
        }
    }
}

private fun notebookToolSym(id: ToolId): String = when (id) {
    ToolId.PEN -> Sym.InkPen
    ToolId.HIGHLIGHTER -> Sym.BorderColor
    ToolId.ERASER -> Sym.InkEraser
    ToolId.LASSO -> Sym.LassoSelect
    ToolId.TAPE -> Sym.VisibilityOff
    ToolId.SHAPE -> Sym.Category
    ToolId.TEXT -> Sym.TextFields
    ToolId.IMAGE -> Sym.AddPhotoAlternate
    ToolId.LASER -> Sym.Flare
    ToolId.STICKY -> Sym.StickyNote2
    ToolId.RULER -> Sym.Straighten
    ToolId.CLIPBOARD -> Sym.ContentPaste
    ToolId.TABLE -> Sym.TableChart
    ToolId.SPACE -> Sym.Expand
    ToolId.ELEMENTS -> Sym.Widgets
}

@Composable
private fun SettingsToolList(settings: AppSettings, repo: SettingsRepository) {
    val c = Oi.colors
    var order by remember(settings.toolOrder) { mutableStateOf(settings.toolOrder) }
    var dragging by remember { mutableStateOf<ToolId?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    val rowPx = with(LocalDensity.current) { 53.dp.toPx() }
    val visibleCount = settings.toolOrder.count { it !in settings.hiddenTools }

    Column {
        order.forEachIndexed { index, tool ->
            key(tool) {
                val isDragged = dragging == tool
                val hidden = tool in settings.hiddenTools
                Column(
                    Modifier
                        .zIndex(if (isDragged) 1f else 0f)
                        .graphicsLayer { translationY = if (isDragged) dragOffset else 0f },
                ) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .then(if (isDragged) Modifier.shadow(10.dp, RoundedCornerShape(12.dp)).background(c.card, RoundedCornerShape(12.dp)) else Modifier)
                            .padding(start = 16.dp, end = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        SymIcon(
                            Sym.DragIndicator,
                            size = 18.dp,
                            tint = c.textMuted,
                            contentDescription = "Drag to reorder ${tool.label}",
                            modifier = Modifier.pointerInput(tool) {
                                detectDragGestures(
                                    onDragStart = { dragging = tool; dragOffset = 0f },
                                    onDrag = { change, amount ->
                                        change.consume()
                                        dragOffset += amount.y
                                        val i = order.indexOf(tool)
                                        if (dragOffset > rowPx / 2 && i < order.lastIndex) {
                                            order = order.toMutableList().apply { add(i + 1, removeAt(i)) }
                                            dragOffset -= rowPx
                                        } else if (dragOffset < -rowPx / 2 && i > 0) {
                                            order = order.toMutableList().apply { add(i - 1, removeAt(i)) }
                                            dragOffset += rowPx
                                        }
                                    },
                                    onDragEnd = { dragging = null; dragOffset = 0f; repo.setToolOrder(order) },
                                    onDragCancel = { dragging = null; dragOffset = 0f; repo.setToolOrder(order) },
                                )
                            },
                        )
                        Box(Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)).background(c.field), contentAlignment = Alignment.Center) {
                            if (tool == ToolId.TAPE) TapeGlyph(if (hidden) c.textMuted else c.text, androidx.compose.ui.graphics.Color(0xFFF2C94C), glyphSize = 18.dp)
                            else SymIcon(notebookToolSym(tool), size = 18.dp, tint = if (hidden) c.textMuted else c.text)
                        }
                        Text(
                            tool.label,
                            style = aiText(14.5f, FontWeight.Medium),
                            color = if (hidden) c.textMuted else c.text,
                            modifier = Modifier.weight(1f),
                        )
                        PanelSwitch(
                            checked = !hidden,
                            onChange = { show -> repo.setToolHidden(tool, hidden = !show) },
                            enabled = hidden || visibleCount > 1,
                        )
                    }
                    if (index < order.lastIndex && !isDragged) {
                        SettingsInsetRule()
                    }
                }
            }
        }
    }
}
