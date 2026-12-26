package io.github.parthkinkar.openink.ui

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.ai.RecognitionModels
import io.github.parthkinkar.openink.settings.AppSettings
import io.github.parthkinkar.openink.settings.SettingsRepository
import io.github.parthkinkar.openink.settings.TapAction
import io.github.parthkinkar.openink.settings.ToolId
import io.github.parthkinkar.openink.settings.ToolbarPosition

/**
 * Notebook settings, shown as a panel over the open notebook (so it stays open behind it): only
 * what matters while writing. App-wide settings are on the library's full-screen Settings page
 * ([LibrarySettingsScreen]). Every change is saved immediately. 2.0 design: FigCraft page
 * "Panels", frames "Panels · Settings" and "Panels · Settings (Full Scroll & States)".
 */
@Composable
fun SettingsPanel(
    settings: AppSettings,
    repo: SettingsRepository,
    onClose: () -> Unit,
    onOpenAllSettings: () -> Unit = {},
) {
    OverlayPanel("Settings", onClose, maxWidth = 640.dp) {
        Column(
            Modifier
                .verticalScroll(rememberScrollState())
                .padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            PanelSection("Screen")
            PanelCard {
                PanelSwitchRow(
                    "Keep the screen awake",
                    "While a notebook or canvas is open (view-only too), the tablet does not dim or lock by itself. Uses more battery.",
                    settings.keepScreenOn, repo::setKeepScreenOn,
                )
                CardDivider()
                PanelSwitchRow(
                    "Darken pictures in night mode",
                    "Off: inserted pictures keep their real colours. Pictures in imported PDFs are always darkened with the page.",
                    settings.nightInvertPictures, repo::setNightInvertPictures,
                )
                CardDivider()
                PanelSwitchRow(
                    "Black background in night mode",
                    "Pure black pages instead of dark grey.",
                    settings.nightBlackPaper, repo::setNightBlackPaper,
                )
            }

            PanelSection("Toolbar")
            PanelCard {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    RowText("Position", "Where the editor toolbar sits on the screen.", gap = 2)
                    PositionPill(settings.toolbarPosition, repo::setToolbarPosition)
                }
                CardDivider()
                val shown = settings.toolOrder.count { it !in settings.hiddenTools }
                Row(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Tools", style = OiType.Label, color = Oi.colors.text)
                            Box(
                                Modifier.height(22.dp).clip(RoundedCornerShape(11.dp)).background(Oi.colors.primarySoft).padding(horizontal = 8.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("$shown of ${settings.toolOrder.size} shown", style = OiType.Caps.copy(fontSize = 11.5.sp, letterSpacing = 0.sp), color = Oi.colors.onPrimarySoft)
                            }
                        }
                        Text("Drag the handle to reorder. Switch off to hide from the toolbar.", style = OiType.Meta, color = Oi.colors.textMuted)
                    }
                    SmallPill(onClick = repo::resetToolbar, height = 34.dp, padding = PaddingValues(start = 10.dp, end = 12.dp), border = false) {
                        SymIcon(Sym.RestartAlt, size = 17.dp, tint = Oi.colors.textMuted)
                        Text("Reset", style = OiType.Button.copy(fontSize = 13.sp), color = Oi.colors.text)
                    }
                }
                CardDivider()
                ToolList(settings, repo)
            }

            PanelSection("Pen and eraser")
            PanelCard {
                PanelSwitchRow(
                    "Pressure",
                    "The pen draws thicker when you press harder. Off: always the width you picked.",
                    settings.penPressure, repo::setPenPressure,
                )
                CardDivider()
                PanelSwitchRow(
                    "Back to the pen after erasing",
                    "When you lift after using the eraser tool, the pen (or highlighter) is selected again. The pen side button and eraser end never change the tool.",
                    settings.eraserBackToPen, repo::setEraserBackToPen,
                )
                CardDivider()
                PanelSwitchRow(
                    "Scribble to erase",
                    "Scribble back and forth over writing with the pen to erase strokes, typed words and shapes under it.",
                    settings.scribbleToErase, repo::setScribbleToErase,
                )
                CardDivider()
                PanelSwitchRow(
                    "Hold to straighten",
                    "Draw a line and keep the pen still before lifting: it turns straight. Works for the pen and the highlighter.",
                    settings.holdToStraighten, repo::setHoldToStraighten,
                )
                CardDivider()
                PanelSwitchRow(
                    "Open PDF links with the pen",
                    "Tap a web address or a table of contents entry in an imported PDF to open it. Off: only fingers that scroll open links, and the pen in view only.",
                    settings.penOpensLinks, repo::setPenOpensLinks,
                )
            }

            PanelSection("Finger taps")
            PanelCard {
                PanelSwitchRow(
                    "Tap with two or three fingers",
                    "A quick tap on the page, without moving the fingers. Pinching and scrolling work as before.",
                    settings.fingerTaps, repo::setFingerTaps,
                )
                if (settings.fingerTaps) {
                    CardDivider()
                    TapActionRow("Two fingers", settings.twoFingerTap, 16.dp, repo::setTwoFingerTap)
                    CardDivider()
                    TapActionRow("Three fingers", settings.threeFingerTap, 16.dp, repo::setThreeFingerTap, THREE_FINGER_HINT)
                }
            }

            PanelSection("Handwriting")
            HandwritingCard(settings)

            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Oi.colors.field)
                    .clickable(onClick = onOpenAllSettings)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SymIcon(Sym.Settings, size = 18.dp, tint = Oi.colors.textMuted)
                Text(
                    "Theme, Google Drive, AI, Focus and storage are in",
                    style = OiType.Meta,
                    color = Oi.colors.textMuted,
                    modifier = Modifier.weight(1f),
                )
                Text("All settings", style = OiType.Button.copy(fontSize = 13.sp), color = Oi.colors.primary)
                SymIcon(Sym.ChevronRight, size = 16.dp, tint = Oi.colors.primary)
            }
        }
    }
}

/** Settings → Handwriting in the panel: the switch, the language, PDF text and the status line. */
@Composable
private fun HandwritingCard(settings: AppSettings) {
    val app = LocalContext.current.applicationContext as OpeninkApp
    val state by app.ai.state.collectAsState()
    var picking by remember { mutableStateOf(false) }
    PanelCard {
        PanelSwitchRow(
            "Handwriting recognition and search",
            if (settings.handwritingOn) "Find notes by what you wrote and turn writing into text. Read on-device; enabling downloads a ~20 MB Google model and sends ML Kit diagnostics."
            else "Find notes by what you wrote and turn writing into text. Read on-device; enabling downloads a ~20 MB Google model and sends ML Kit diagnostics. Typed text boxes can be searched without it.",
            settings.handwritingOn, app.ai::setHandwriting,
        )
        if (settings.handwritingOn) {
            CardDivider()
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                RowText("Language", RecognitionModels.nameOf(settings.handwritingLanguage), gap = 2)
                SmallPill(onClick = { picking = true }, height = 36.dp, padding = PaddingValues(horizontal = 14.dp)) {
                    Text("Change…", style = OiType.Button.copy(fontSize = 13.5.sp), color = Oi.colors.text)
                }
            }
            CardDivider()
            PanelSwitchRow(
                "Search text in imported PDFs",
                "Reads the printed text on PDF pages (Latin alphabet). Google Play services downloads a second model.",
                settings.pdfTextOn, app.ai::setPdfText,
            )
            CardDivider()
            val status = aiStatus(state, settings)
            if (status.failed) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SymIcon(Sym.Error, size = 18.dp, tint = Oi.colors.danger)
                    Text(status.text, style = OiType.Meta.copy(fontWeight = FontWeight.Medium), color = Oi.colors.danger, modifier = Modifier.weight(1f))
                    SmallPill(onClick = app.ai::retry, height = 30.dp, padding = PaddingValues(horizontal = 12.dp), border = false) {
                        Text("Try again", style = OiType.Meta.copy(fontWeight = FontWeight.SemiBold), color = Oi.colors.primary)
                    }
                }
            } else {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(if (status.ready) OiAccent.SyncGreen else Oi.colors.primary))
                    Text(status.text, style = OiType.Meta.copy(fontWeight = FontWeight.Medium), color = Oi.colors.primary)
                }
            }
        }
    }
    if (picking) LanguageDialog(settings.handwritingLanguage, onDismiss = { picking = false })
}

/** Caps section label in `primary` ("SCREEN"). */
@Composable
private fun PanelSection(title: String) {
    Text(title.uppercase(), style = OiType.Caps, color = Oi.colors.primary)
}

/** A group of rows: `bg` surface, 16 dp corners, `outline` border. */
@Composable
private fun PanelCard(content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape).background(Oi.colors.bg).border(1.dp, Oi.colors.outline, shape),
        content = content,
    )
}

/** Title (15 Medium) over a hint (12.5, `textMuted`), taking the free width of the row. */
@Composable
private fun RowScope.RowText(title: String, hint: String, gap: Int = 3) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(gap.dp)) {
        Text(title, style = OiType.Label, color = Oi.colors.text)
        Text(hint, style = OiType.Meta.copy(lineHeight = 17.sp), color = Oi.colors.textMuted)
    }
}

@Composable
private fun PanelSwitchRow(title: String, hint: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Switch) { onChange(!checked) }.padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        RowText(title, hint)
        PanelSwitch(checked, onChange)
    }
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

/** Some tablets (Motorola, Xiaomi…) keep three-finger touches for themselves: apps never get them. */
internal const val THREE_FINGER_HINT = "Nothing happens? Turn off the tablet's own three-finger gestures in Android's settings."

/** "Two fingers … Undo ▾": what a tap with that many fingers does (both settings pages). */
@Composable
internal fun TapActionRow(title: String, current: TapAction, side: androidx.compose.ui.unit.Dp, onPick: (TapAction) -> Unit, hint: String? = null) {
    var open by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = side, vertical = 10.dp),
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
        SmallPill(onClick = { open = true }, height = 38.dp, padding = PaddingValues(start = 14.dp, end = 12.dp)) {
            Text(current.label, style = OiType.Button.copy(fontSize = 14.sp), color = Oi.colors.text)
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

private fun ToolId.sym(): String = when (this) {
    ToolId.PEN -> Sym.InkPen
    ToolId.HIGHLIGHTER -> Sym.BorderColor
    ToolId.ERASER -> Sym.InkEraser
    ToolId.LASSO -> Sym.LassoSelect
    ToolId.SHAPE -> Sym.Category
    ToolId.TEXT -> Sym.TextFields
    ToolId.IMAGE -> Sym.AddPhotoAlternate
    ToolId.LASER -> Sym.Flare
    ToolId.STICKY -> Sym.StickyNote2
    ToolId.RULER -> Sym.Straighten
    ToolId.CLIPBOARD -> Sym.ContentPaste
    ToolId.TABLE -> Sym.TableChart
    ToolId.SPACE -> Sym.Expand
}

/** Reorderable list of tools: drag a row by its handle; the switch shows or hides the tool. */
@Composable
private fun ToolList(settings: AppSettings, repo: SettingsRepository) {
    val c = Oi.colors
    var order by remember(settings.toolOrder) { mutableStateOf(settings.toolOrder) }
    var dragging by remember { mutableStateOf<ToolId?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    // 48 dp row + 1 dp divider.
    val rowPx = with(LocalDensity.current) { 49.dp.toPx() }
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
                            .height(48.dp)
                            .then(if (isDragged) Modifier.shadow(10.dp, RoundedCornerShape(12.dp)).background(c.card, RoundedCornerShape(12.dp)) else Modifier)
                            .padding(start = 10.dp, end = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        SymIcon(
                            Sym.DragIndicator,
                            size = 20.dp,
                            tint = c.textFaint,
                            contentDescription = "Drag to reorder ${tool.label}",
                            modifier = Modifier.pointerInput(tool) {
                                detectDragGestures(
                                    onDragStart = { dragging = tool; dragOffset = 0f },
                                    onDrag = { change, amount ->
                                        change.consume()
                                        dragOffset += amount.y
                                        val i = order.indexOf(tool)
                                        // Swap with the neighbour once dragged past half a row.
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
                        Box(Modifier.size(30.dp).clip(RoundedCornerShape(9.dp)).background(c.field), contentAlignment = Alignment.Center) {
                            SymIcon(tool.sym(), size = 18.dp, tint = if (hidden) c.textFaint else c.text)
                        }
                        Text(
                            tool.label,
                            style = OiType.Label.copy(fontSize = 14.5.sp),
                            color = if (hidden) c.textMuted else c.text,
                            modifier = Modifier.weight(1f),
                        )
                        PanelSwitch(
                            checked = !hidden,
                            onChange = { show -> repo.setToolHidden(tool, hidden = !show) },
                            // At least one tool must stay visible.
                            enabled = hidden || visibleCount > 1,
                        )
                    }
                    if (index < order.lastIndex) {
                        Box(Modifier.fillMaxWidth().height(1.dp).background(if (isDragged) c.outline.copy(alpha = 0f) else c.outline))
                    }
                }
            }
        }
    }
}
