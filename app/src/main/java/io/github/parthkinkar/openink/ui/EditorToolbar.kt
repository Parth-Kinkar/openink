package io.github.parthkinkar.openink.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowRightAlt
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.CropSquare
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.HorizontalRule
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.TableChart
import io.github.parthkinkar.openink.storage.ClipEntry
import io.github.parthkinkar.openink.canvas.LaserMode
import io.github.parthkinkar.openink.canvas.RulerKind
import io.github.parthkinkar.openink.canvas.RulerState
import androidx.compose.foundation.layout.Spacer
import io.github.parthkinkar.openink.canvas.LaserSettings
import androidx.compose.ui.graphics.vector.ImageVector
import io.github.parthkinkar.openink.model.ShapeKind
import androidx.compose.material.icons.automirrored.outlined.LibraryBooks
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.AllInclusive
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DoNotTouch
import androidx.compose.material.icons.outlined.FitScreen
import androidx.compose.material.icons.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.parthkinkar.openink.canvas.EraserMode
import io.github.parthkinkar.openink.canvas.EraserSize
import io.github.parthkinkar.openink.canvas.InfiniteCanvasView
import io.github.parthkinkar.openink.canvas.PagedCanvasView
import io.github.parthkinkar.openink.canvas.NightMode
import io.github.parthkinkar.openink.canvas.SelectMode
import io.github.parthkinkar.openink.canvas.Tool
import io.github.parthkinkar.openink.canvas.WidthKind
import io.github.parthkinkar.openink.canvas.WidthPresets
import io.github.parthkinkar.openink.settings.ToolId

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
    ToolId.IMAGE, ToolId.RULER, ToolId.CLIPBOARD -> null
}

/** A row (horizontal toolbar) or column (toolbar on the left/right edge). */
@Composable
internal fun BarLine(vertical: Boolean, content: @Composable () -> Unit) {
    // Scrolls if there are ever more tools than fit on the screen.
    if (vertical) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 2.dp, vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) { content() }
    } else {
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) { content() }
    }
}

@Composable
internal fun BarDivider(vertical: Boolean) {
    if (vertical) {
        HorizontalDivider(Modifier.width(20.dp).padding(vertical = 3.dp))
    } else {
        VerticalDivider(Modifier.height(20.dp).padding(horizontal = 3.dp).width(1.dp))
    }
}

@Composable
internal fun FloatingBar(content: @Composable () -> Unit) {
    Surface(shape = RoundedCornerShape(24.dp), tonalElevation = 3.dp, shadowElevation = 6.dp, content = content)
}

/**
 * Controls apart from the tools, at the top-left corner: back, touch mode, page manager (page
 * notebooks only), settings and the note picker. In view-only mode only the navigation ones show.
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
) {
    var picking by remember { mutableStateOf(false) }
    FloatingBar {
        BarLine(vertical = false) {
            BarButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back to library")
            }
            BarDivider(vertical = false)
            if (!viewOnly) {
                BarButton(onClick = { onStylusOnly(!stylusOnly) }) {
                    Icon(
                        if (stylusOnly) Icons.Outlined.DoNotTouch else Icons.Outlined.TouchApp,
                        contentDescription = if (stylusOnly) "Stylus only: fingers scroll" else "Fingers draw",
                        tint = if (stylusOnly) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
            if (onPages != null) {
                BarButton(onClick = onPages) {
                    Icon(Icons.Outlined.GridView, contentDescription = "Pages")
                }
            }
            BarButton(onClick = onSearch) {
                Icon(Icons.Outlined.Search, contentDescription = "Search this notebook")
            }
            BarButton(onClick = onSummarize) {
                Icon(Icons.Outlined.AutoAwesome, contentDescription = "Summarize")
            }
            if (!viewOnly) {
                BarButton(onClick = onSettings) {
                    SettingsGearIcon()
                }
            }
            Box {
                BarButton(onClick = { picking = true }) {
                    Icon(Icons.AutoMirrored.Outlined.LibraryBooks, contentDescription = "Switch notebook")
                }
                NotePickerMenu(notebookId, expanded = picking, onDismiss = { picking = false }, onPick = onOpenNotebook)
            }
        }
    }
}

/**
 * The top-right counterpart of [SideCluster]: night mode, view-only and the page/canvas menu. In
 * view-only mode only the moon and the eye show (the menu can change the notebook).
 */
@Composable
internal fun RightCluster(
    viewOnly: Boolean, onViewOnly: (Boolean) -> Unit,
    night: Boolean, onNight: (Boolean) -> Unit,
    layoutMenu: @Composable () -> Unit,
) {
    FloatingBar {
        BarLine(vertical = false) {
            // Night mode: the document is shown dark. Also there in view-only (reading at night).
            BarButton(
                onClick = { onNight(!night) },
                modifier = if (night) Modifier.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f), CircleShape) else Modifier,
            ) {
                Icon(
                    Icons.Outlined.DarkMode,
                    contentDescription = if (night) "Night mode is on: tap to turn it off" else "Night mode",
                    tint = if (night) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                )
            }
            // View-only: highlighted while on; tapping it again brings the toolbar back.
            BarButton(
                onClick = { onViewOnly(!viewOnly) },
                modifier = if (viewOnly) Modifier.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f), CircleShape) else Modifier,
            ) {
                Icon(
                    Icons.Outlined.Visibility,
                    contentDescription = if (viewOnly) "View only is on: tap to edit" else "View only",
                    tint = if (viewOnly) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                )
            }
            if (!viewOnly) {
                BarDivider(vertical = false)
                layoutMenu()
            }
        }
    }
}

/** State and actions the toolbar needs. Grouped so the call site stays readable. */
internal class ToolbarState(
    val tool: Tool, val onTool: (Tool) -> Unit,
    val color: Color, val onColor: (Color) -> Unit,
    /** Preset pen colours; they follow the paper colour (light inks on dark paper). */
    val palette: List<Color>,
    val widths: Map<WidthKind, WidthPresets>, val onWidths: (WidthKind, WidthPresets) -> Unit,
    /** The page on screen is shown in night mode: colour swatches show what ink will look like. */
    val night: Boolean,
    val eraserMode: EraserMode, val onEraserMode: (EraserMode) -> Unit,
    val eraserSize: EraserSize, val onEraserSize: (EraserSize) -> Unit,
    val selectMode: SelectMode, val onSelectMode: (SelectMode) -> Unit,
    val shapeKind: ShapeKind, val onShapeKind: (ShapeKind) -> Unit,
    val textStyle: TextStyleChoice, val onTextStyle: (TextStyleChoice) -> Unit,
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
    /** The clipboard panel: what was copied in Openink, newest first. */
    val clipEntries: List<ClipEntry>,
    val clipThumb: (ClipEntry) -> java.io.File,
    val onClipPaste: (ClipEntry) -> Unit, val onClipDelete: (ClipEntry) -> Unit, val onClipClear: () -> Unit,
    val optionsOpen: Boolean, val onToggleOptions: () -> Unit,
    val canPaste: Boolean, val onPaste: () -> Unit,
    val canUndo: Boolean, val canRedo: Boolean,
    val onUndo: () -> Unit, val onRedo: () -> Unit,
    val onInsertImage: () -> Unit,
)

@Composable
internal fun Toolbar(
    state: ToolbarState,
    tools: List<ToolId>,
    vertical: Boolean,
    /** Arrow icons for the options bar: shown while it's closed / open (they point where it opens). */
    arrowClosed: ImageVector,
    arrowOpen: ImageVector,
) = with(state) {
    FloatingBar {
        BarLine(vertical) {
            BarButton(onClick = onUndo, enabled = canUndo) {
                Icon(Icons.AutoMirrored.Outlined.Undo, contentDescription = "Undo")
            }
            BarButton(onClick = onRedo, enabled = canRedo) {
                Icon(Icons.AutoMirrored.Outlined.Redo, contentDescription = "Redo")
            }
            BarDivider(vertical)

            // Tools in the user's order (Settings → Toolbar), hidden ones left out.
            for (id in tools) {
                val mode = id.canvasTool()
                if (id == ToolId.CLIPBOARD) {
                    var open by remember { mutableStateOf(false) }
                    Box {
                        ToolButton(id.label, selected = open, onClick = { open = !open }) { outline -> ToolGlyph(id, outline) }
                        if (open) {
                            ToolSettingsPopup("Clipboard", vertical, onDismiss = { open = false }) {
                                ClipboardPanelContent(
                                    clipEntries, clipThumb,
                                    onPaste = { open = false; onClipPaste(it) },
                                    onDelete = onClipDelete, onClear = onClipClear,
                                )
                            }
                        }
                    }
                    continue
                }
                if (id == ToolId.RULER) {
                    // An add-on, not a tool: it's shown or put away, whatever the tool.
                    ToolButton(id.label, selected = ruler.on, onClick = {
                        onRuler(ruler.copy(on = !ruler.on))
                        if (!ruler.on) onRulerBar(true)
                    }) { outline -> ToolGlyph(id, outline) }
                    continue
                }
                ToolButton(id.label, selected = mode != null && tool == mode, onClick = { if (mode != null) onTool(mode) else onInsertImage() }) { outline ->
                    ToolGlyph(id, outline)
                }
            }
            BarDivider(vertical)
            // The current tool's settings live in a second bar, opened with this arrow.
            BarButton(
                onClick = onToggleOptions,
                modifier = if (optionsOpen) Modifier.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f), CircleShape) else Modifier,
            ) {
                Icon(
                    if (optionsOpen) arrowOpen else arrowClosed,
                    contentDescription = if (optionsOpen) "Hide tool settings" else "Show tool settings",
                    tint = if (optionsOpen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

/** A tool's toolbar icon; [outline] is its line colour (primary when selected). */
@Composable
private fun ToolbarState.ToolGlyph(id: ToolId, outline: Color) {
    when (id) {
        ToolId.PEN -> PenIcon(outline, color.shownAt(night))
        ToolId.HIGHLIGHTER -> HighlighterIcon(outline, color.shownAt(night))
        ToolId.ERASER -> EraserIcon(outline, accent = Color(0xFFF08CA0))
        ToolId.LASSO -> LassoIcon(outline)
        ToolId.SHAPE -> Icon(Icons.Outlined.Category, null, tint = outline, modifier = Modifier.size(22.dp))
        ToolId.TEXT -> Icon(Icons.Outlined.TextFields, null, tint = outline, modifier = Modifier.size(22.dp))
        ToolId.LASER -> LaserIcon(outline, Color(laser.colorArgb))
        ToolId.STICKY -> StickyIcon(outline, Color(sticky.fillArgb))
        ToolId.RULER -> RulerKindIcon(ruler.kind, outline)
        ToolId.CLIPBOARD -> Icon(Icons.Outlined.ContentPaste, null, tint = outline, modifier = Modifier.size(22.dp))
        ToolId.TABLE -> Icon(Icons.Outlined.TableChart, null, tint = outline, modifier = Modifier.size(22.dp))
        ToolId.IMAGE -> Icon(Icons.Outlined.AddPhotoAlternate, null, tint = outline, modifier = Modifier.size(22.dp))
    }
}

/**
 * The bar under the toolbar. With the ruler out, it shows either the ruler's settings, with a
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
                if (current != null) ToolGlyph(current, MaterialTheme.colorScheme.onSurface)
            }
            if (vertical) Spacer(Modifier.height(6.dp)) else Spacer(Modifier.width(6.dp))
            RulerOptions(state, vertical)
        } else {
            RoundBarButton("Show ruler settings", onClick = { onRulerBar(true) }) {
                RulerKindIcon(ruler.kind, MaterialTheme.colorScheme.onSurface)
            }
            if (vertical) Spacer(Modifier.height(6.dp)) else Spacer(Modifier.width(6.dp))
            CurrentToolOptions(state, vertical)
        }
    }
    if (vertical) Column(horizontalAlignment = Alignment.CenterHorizontally) { content() }
    else Row(verticalAlignment = Alignment.CenterVertically) { content() }
}

@Composable
private fun RoundBarButton(label: String, onClick: () -> Unit, icon: @Composable () -> Unit) {
    Surface(shape = CircleShape, tonalElevation = 3.dp, shadowElevation = 6.dp) {
        BarButton(onClick = onClick, modifier = Modifier.padding(4.dp).semantics { contentDescription = label }) { icon() }
    }
}

/** The ruler's settings bar: kind, live angle (tap for exact angles), ⚙ card. */
@Composable
private fun RulerOptions(state: ToolbarState, vertical: Boolean) = with(state) {
    var card by remember { mutableStateOf(false) }
    FloatingBar {
        BarLine(vertical) {
            RulerKind.entries.forEach { k ->
                ToolButton(k.label, selected = ruler.kind == k, onClick = { onRuler(ruler.copy(kind = k)) }) { outline -> RulerKindIcon(k, outline) }
            }
            RulerAngleButton(rulerAngle) { onRuler(ruler.copy(angle = it)) }
            BarDivider(vertical)
            Box {
                ToolSettingsButton(open = card) { card = !card }
                if (card) {
                    ToolSettingsPopup("Ruler", vertical, onDismiss = { card = false }) { RulerSettingsContent(ruler, onRuler) }
                }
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

    @Composable
    fun colours() {
        palette.forEach { c -> ColorDot(c.shownAt(night), selected = c == current) { pick(c) } }
        ColorWheelButton(current.shownAt(night), custom = current !in palette) { pickingColor = true }
    }

    FloatingBar {
        BarLine(vertical) {
            // Vertical bars use short labels to stay narrow.
            when (tool) {
                Tool.LASSO -> {
                    TextChip(if (vertical) "Free" else "Freehand", selectMode == SelectMode.FREEHAND) { onSelectMode(SelectMode.FREEHAND) }
                    TextChip(if (vertical) "Rect" else "Rectangle", selectMode == SelectMode.RECTANGLE) { onSelectMode(SelectMode.RECTANGLE) }
                    BarDivider(vertical)
                    TextChip("Paste", selected = false, enabled = canPaste, onClick = onPaste)
                }
                Tool.ERASER -> {
                    TextChip(if (vertical) "Part" else "Partial", eraserMode == EraserMode.PARTIAL) { onEraserMode(EraserMode.PARTIAL) }
                    TextChip(if (vertical) "Whole" else "Whole stroke", eraserMode == EraserMode.STROKE) { onEraserMode(EraserMode.STROKE) }
                    BarDivider(vertical)
                    EraserSize.entries.forEach { s -> EraserSizeButton(s, selected = s == eraserSize) { onEraserSize(s) } }
                }
                Tool.SHAPE -> {
                    ShapeKind.entries.forEach { k -> ShapeKindButton(k, selected = k == shapeKind) { onShapeKind(k) } }
                    BarDivider(vertical)
                    colours()
                    BarDivider(vertical)
                    WidthDots(WidthKind.SHAPE, widths.getValue(WidthKind.SHAPE), vertical) { onWidths(WidthKind.SHAPE, it) }
                }
                Tool.TEXT -> TextOptions(textStyle, onTextStyle, colours = { colours() }, vertical = vertical)
                Tool.LASER -> {
                    // Laser colours are bright and never follow night mode: it's light, not ink.
                    ColorDot(Color(laser.colorArgb), selected = false) { card = true }
                    BarDivider(vertical)
                    LaserMode.entries.forEach { m ->
                        ToolButton("Laser: ${m.label}", selected = laser.mode == m, onClick = { onLaser(laser.copy(mode = m)) }) { outline ->
                            LaserModeIcon(m, outline)
                        }
                    }
                    BarDivider(vertical)
                    Box {
                        ToolSettingsButton(open = card) { card = !card }
                        if (card) {
                            ToolSettingsPopup("Laser pointer", vertical, onDismiss = { card = false }) {
                                LaserSettingsContent(laser, onLaser)
                            }
                        }
                    }
                }
                Tool.TABLE -> {
                    TableToolOptions(tableStyle, onTableStyle, vertical, onOpenCard = { card = true }, onInsert = onInsertTable)
                    BarDivider(vertical)
                    Box {
                        ToolSettingsButton(open = card) { card = !card }
                        if (card) {
                            ToolSettingsPopup("Table", vertical, onDismiss = { card = false }) { TableSettingsContent(tableStyle, onTableStyle) }
                        }
                    }
                }
                Tool.STICKY -> {
                    StickyOptions(sticky, onSticky, vertical, onOpenCard = { card = true })
                    BarDivider(vertical)
                    Box {
                        ToolSettingsButton(open = card) { card = !card }
                        if (card) {
                            ToolSettingsPopup("Sticky note", vertical, onDismiss = { card = false }) {
                                StickySettingsContent(sticky, onSticky)
                            }
                        }
                    }
                }
                Tool.PEN, Tool.HIGHLIGHTER -> {
                    colours()
                    BarDivider(vertical)
                    val kind = if (tool == Tool.HIGHLIGHTER) WidthKind.HIGHLIGHTER else WidthKind.PEN
                    // Keyed, so an open width slider can't carry over to the other tool.
                    key(kind) { WidthDots(kind, widths.getValue(kind), vertical) { onWidths(kind, it) } }
                }
            }
        }
    }
    if (pickingColor) {
        ColorPickerDialog(initial = current, onPick = pick, onDismiss = { pickingColor = false })
    }
}

@Composable
private fun ShapeKindButton(kind: ShapeKind, selected: Boolean, onClick: () -> Unit) {
    val (icon, label) = when (kind) {
        ShapeKind.LINE -> Icons.Outlined.HorizontalRule to "Line"
        ShapeKind.ARROW -> Icons.AutoMirrored.Outlined.ArrowRightAlt to "Arrow"
        ShapeKind.RECTANGLE -> Icons.Outlined.CropSquare to "Rectangle"
        ShapeKind.ELLIPSE -> Icons.Outlined.Circle to "Ellipse"
    }
    ToolButton(label, selected = selected, onClick = onClick) { outline ->
        Icon(icon, null, tint = outline, modifier = Modifier.size(22.dp))
    }
}

/** Menu for the infinite canvas: zoom to fit, background, export, clear. */
@Composable
internal fun CanvasMenu(canvas: InfiniteCanvasView, onExport: () -> Unit, onEditTemplate: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    Box {
        BarButton(onClick = { open = true }) {
            Icon(Icons.Outlined.AllInclusive, contentDescription = "Canvas options")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text("Zoom to fit all ink") },
                leadingIcon = { Icon(Icons.Outlined.FitScreen, null) },
                onClick = { canvas.zoomToFit(); open = false },
            )
            DropdownMenuItem(
                text = { Text("Export…") },
                leadingIcon = { Icon(Icons.Outlined.SaveAlt, null) },
                onClick = { open = false; onExport() },
            )
            DropdownMenuItem(
                text = { Text("Canvas template…") },
                leadingIcon = { Icon(Icons.Outlined.Palette, null) },
                onClick = { open = false; onEditTemplate() },
            )
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text("Clear canvas") },
                leadingIcon = { Icon(Icons.Outlined.CleaningServices, null) },
                enabled = !canvas.isEmpty(),
                onClick = { confirmClear = true; open = false },
            )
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
internal fun PageMenu(canvas: PagedCanvasView, viewportTick: Int, onExport: () -> Unit, onEditTemplate: () -> Unit) {
    val pageIndex = viewportTick.let { canvas.currentPageIndex() }
    val pageCount = canvas.pageCount()
    var open by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }

    Box {
        BarButton(onClick = { open = true }) {
            Icon(Icons.Outlined.InsertDriveFile, contentDescription = "Page options")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            MenuLabel("Page ${pageIndex + 1} of $pageCount")
            DropdownMenuItem(
                text = { Text("Export…") },
                leadingIcon = { Icon(Icons.Outlined.SaveAlt, null) },
                onClick = { open = false; onExport() },
            )
            DropdownMenuItem(
                text = { Text("Page template…") },
                leadingIcon = { Icon(Icons.Outlined.Palette, null) },
                onClick = { open = false; onEditTemplate() },
            )
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text("Clear page") },
                leadingIcon = { Icon(Icons.Outlined.CleaningServices, null) },
                onClick = { confirmClear = true; open = false },
            )
            DropdownMenuItem(
                text = { Text("Delete page") },
                leadingIcon = { Icon(Icons.Outlined.Delete, null) },
                enabled = pageCount > 1,
                onClick = { confirmDelete = true; open = false },
            )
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

@Composable
private fun MenuLabel(text: String) {
    Text(text, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
}

/** A tool in the toolbar; [icon] gets the outline colour (primary when selected). */
@Composable
private fun ToolButton(label: String, selected: Boolean, onClick: () -> Unit, icon: @Composable (Color) -> Unit) {
    val bg = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else Color.Transparent
    val outline = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    BarButton(
        onClick = onClick,
        modifier = Modifier.clip(CircleShape).background(bg).semantics { contentDescription = label },
    ) {
        icon(outline)
    }
}

@Composable
private fun EraserSizeButton(size: EraserSize, selected: Boolean, onClick: () -> Unit) {
    val fraction = when (size) {
        EraserSize.SMALL -> 0.3f
        EraserSize.MEDIUM -> 0.55f
        EraserSize.LARGE -> 0.85f
    }
    Box(
        Modifier
            .size(30.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .background(if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else Color.Transparent)
            .semantics { contentDescription = "${size.name.lowercase()} eraser" },
        contentAlignment = Alignment.Center,
    ) {
        EraserSizeIcon(fraction, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun TextChip(label: String, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .background(if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else Color.Transparent)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            color = when {
                selected -> MaterialTheme.colorScheme.primary
                enabled -> MaterialTheme.colorScheme.onSurface
                else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
            },
        )
    }
}

/** Opens the current tool's settings card; highlighted while it's open. */
@Composable
private fun ToolSettingsButton(open: Boolean, onClick: () -> Unit) {
    BarButton(
        onClick = onClick,
        modifier = if (open) Modifier.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f), CircleShape) else Modifier,
    ) {
        Icon(
            Icons.Outlined.Tune,
            contentDescription = "Tool settings",
            tint = if (open) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
internal fun ColorDot(color: Color, selected: Boolean, size: androidx.compose.ui.unit.Dp = 26.dp, onClick: () -> Unit) {
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .then(if (selected) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, CircleShape) else Modifier)
            .padding(4.dp)
            .background(color, CircleShape)
            // Thin ring so black ink stays visible on a dark toolbar.
            .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
    )
}

internal fun Color.shownAt(night: Boolean): Color = if (night) Color(NightMode.color(toArgb())) else this
