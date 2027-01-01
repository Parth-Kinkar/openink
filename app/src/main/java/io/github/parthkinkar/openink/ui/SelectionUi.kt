package io.github.parthkinkar.openink.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.BorderOuter
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material.icons.outlined.LineWeight
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.RotateRight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.Opacity
import androidx.compose.material.icons.outlined.RoundedCorner
import androidx.compose.material.icons.outlined.ControlPointDuplicate
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import kotlin.math.roundToInt
import androidx.compose.material.icons.outlined.Screenshot
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import io.github.parthkinkar.openink.canvas.Brushes
import io.github.parthkinkar.openink.canvas.InkSurfaceView
import io.github.parthkinkar.openink.canvas.Shot
import io.github.parthkinkar.openink.canvas.ShotMath
import io.github.parthkinkar.openink.model.TapeElement
import io.github.parthkinkar.openink.model.TapeStyle
import io.github.parthkinkar.openink.canvas.FavouritePen
import io.github.parthkinkar.openink.canvas.PenSpec
import io.github.parthkinkar.openink.canvas.PenType
import io.github.parthkinkar.openink.canvas.LineStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Places [content] (the selection's action bar) just above the selection, or below it when there's
 * no room above (the toolbar is up there), always fully on screen.
 */
@Composable
fun SelectionBarPlacement(
    selection: android.graphics.RectF,
    avoid: ChromeDp,
    content: @Composable () -> Unit,
) {
    val statusBarTop = WindowInsets.statusBars.getTop(LocalDensity.current)
    Layout(content = content) { measurables, constraints ->
        val bar = measurables.first().measure(constraints.copy(minWidth = 0, minHeight = 0))
        val gap = 14.dp.roundToPx()
        // Below the floating toolbar (status bar + 8 dp offset + toolbar height + breathing room).
        val topLimit = statusBarTop + avoid.top.roundToPx() + 10.dp.roundToPx()
        val leftLimit = avoid.left.roundToPx()
        val rightLimit = avoid.right.roundToPx()
        val bottomLimit = avoid.bottom.roundToPx()
        val margin = 8.dp.roundToPx()
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        val above = selection.top.toInt() - gap - bar.height
        // The rotate handle sits above the frame; leave it uncovered.
        val aboveWithHandle = above - 40.dp.roundToPx()
        val below = selection.bottom.toInt() + gap + 12.dp.roundToPx()
        val y = when {
            aboveWithHandle >= topLimit -> aboveWithHandle
            below + bar.height <= h - bottomLimit - margin -> below
            else -> h - bottomLimit - bar.height - 48.dp.roundToPx() // huge selection: dock at the bottom
        }
        val x = (selection.centerX().toInt() - bar.width / 2)
            .coerceIn(leftLimit + margin, (w - rightLimit - bar.width - margin).coerceAtLeast(leftLimit + margin))
        layout(w, h) { bar.place(x, y) }
    }
}

/** What can be done with the link the selection already is. */
class SelectedLink(val onOpen: () -> Unit, val onEdit: () -> Unit, val onRemove: () -> Unit)

/** Where the buttons of the lasso's bar are until the user moves them. */
internal val SelectionBarStandard = BarLayout(
    listOf("colour", "thickness", "style", "corners", "opacity", "crop", "writing", "cells", "links", "outer", "table", "shape", "turn", "copy", "duplicate", "delete"),
    listOf("align", "layers", "aspect", "lock", "cut", "keep", "shot", "tolayer"),
)

/** Floating actions for the current selection (FigCraft "Lasso Selection Bar"). */
@Composable
internal fun SelectionActionBar(
    surface: InkSurfaceView,
    /** Changes with the selection, so the buttons offered match what's selected now. */
    revision: Int,
    colors: List<Color>,
    /** The corners keep the selection's proportions (More → Keep aspect ratio). */
    aspect: Boolean, onAspect: (Boolean) -> Unit,
    /** Swatches show night-mode colours; picking one still stores the real colour. */
    night: Boolean,
    onScreenshot: () -> Unit,
    onConvert: () -> Unit,
    onSummarize: () -> Unit,
    /** The nib a selection gets when it's changed to the calligraphy pen. */
    penSpec: (PenType) -> PenSpec = { PenSpec(it) },
    /** Lasso → Make task (null hides the button). */
    onMakeTask: (() -> Unit)? = null,
    /** Lasso → Send to notes: to the notebook beside this one (null hides the button). */
    onSend: (() -> Unit)? = null,
    /** Lasso → Add linked note: a sticky note about what's circled (null hides the button). */
    onLinkedNote: (() -> Unit)? = null,
    /** Set when the selection is one sticky note without a passage: pick the passage it's about. */
    onLinkPassage: (() -> Unit)? = null,
    /** Set when the selection is one linked sticky note. */
    onUnlink: (() -> Unit)? = null,
    /** Lasso → Link: to a page, another notebook or a web address (null hides the button). */
    onLink: (() -> Unit)? = null,
    /** Set when the selection already is a link: its badge, and what to do with it. */
    link: SelectedLink? = null,
    /** More → Add to library (null hides it). */
    onKeep: (() -> Unit)? = null,
    /** Set when the selection is one table: switch to the table's own selection. */
    onTable: (() -> Unit)? = null,
    /** Set when the selection is one shape: switch to changing it by its dots. */
    onShape: (() -> Unit)? = null,
    /** How the user arranged this bar. */
    layout: BarSaved,
    /** Move the selection to another editable layer; null when unavailable. */
    onMoveToLayer: (() -> Unit)? = null,
) {
    // One slider pill at a time, just above the bar; the selection changes live while sliding and
    // the whole slide is one undo step.
    val context = LocalContext.current
    var slider by remember { mutableStateOf<BarSlider?>(null) }
    var value by remember { mutableFloatStateOf(0f) }
    DisposableEffect(surface) {
        onDispose {
            surface.endRotatePreview(commit = true)
            surface.endTidyPreview(commit = true)
            surface.endImagePreview(commit = true)
        }
    }
    fun copy() { surface.copySelection(); Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show() }
    if (revision >= 0 && surface.selectionHeld()) { LockedBar(onUnlock = { surface.lockSelection(false) }, onCopy = ::copy, onScreenshot = onScreenshot); return }
    val onlyImages = surface.selectionOnlyImages()
    fun closeSlider() {
        when (slider ?: return) {
            BarSlider.ROTATE -> surface.endRotatePreview(commit = true)
            BarSlider.TIDY -> surface.endTidyPreview(commit = true)
            BarSlider.CORNERS, BarSlider.OPACITY, BarSlider.OUTER, BarSlider.BORDER, BarSlider.TAPE -> surface.endImagePreview(commit = true)
            BarSlider.THICKNESS -> {}
        }
        slider = null
    }
    fun apply(kind: BarSlider, v: Float) = when (kind) {
        BarSlider.ROTATE -> surface.setRotatePreview(v)
        BarSlider.TIDY -> surface.setTidyPreview(v / 100f)
        BarSlider.CORNERS -> surface.previewImages { it.copy(cornerRadius = v / 100f) }
        BarSlider.OPACITY -> surface.previewImages { it.copy(opacity = v / 100f) }
        BarSlider.OUTER -> surface.previewElements { if (it is io.github.parthkinkar.openink.model.TableElement) it.copy(outerBorderWidth = v / 10f) else it }
        BarSlider.BORDER -> surface.previewImages { it.copy(borderWidth = v / 2f) }
        BarSlider.TAPE -> surface.previewElements { if (it is TapeElement) it.copy(height = v) else it }
        // Strokes can't be previewed live: the width is set when the finger lifts.
        BarSlider.THICKNESS -> {}
    }
    fun toggleSlider(kind: BarSlider) {
        val wasOpen = slider == kind
        closeSlider()
        if (wasOpen) return
        val image = surface.selectedImage()
        value = when (kind) {
            BarSlider.ROTATE -> 0f.also { surface.beginRotatePreview() }
            // Starts fully tidy, so the first tap already shows what it does.
            BarSlider.TIDY -> {
                if (!surface.beginTidyPreview()) {
                    Toast.makeText(context, "No lines of handwriting found here", Toast.LENGTH_SHORT).show()
                    return
                }
                surface.setTidyPreview(1f)
                100f
            }
            BarSlider.CORNERS -> ((image?.cornerRadius ?: 0f) * 100f).also { surface.beginImagePreview() }
            BarSlider.OPACITY -> ((image?.opacity ?: 1f) * 100f).also { surface.beginImagePreview() }
            BarSlider.OUTER -> ((surface.selectionTable()?.second?.outerBorderWidth ?: 1.5f) * 10f).also { surface.beginImagePreview() }
            BarSlider.BORDER -> ((image?.borderWidth ?: 0f) * 2f).coerceIn(kind.range).also { surface.beginImagePreview() }
            BarSlider.TAPE -> (surface.selectedTape()?.height ?: TapeStyle().thickness).coerceIn(kind.range).also { surface.beginImagePreview() }
            BarSlider.THICKNESS -> lastThickness.toFloat()
        }
        slider = kind
    }
    fun label(kind: BarSlider, v: Float) = when (kind) {
        BarSlider.ROTATE -> "${v.roundToInt()}°"
        BarSlider.TIDY, BarSlider.CORNERS, BarSlider.OPACITY -> "${v.roundToInt()}%"
        BarSlider.OUTER -> "${formatPt(v.roundToInt() / 10f)} pt"
        BarSlider.BORDER -> "${formatPt(v.roundToInt() / 2f)} pt"
        BarSlider.TAPE -> "${v.roundToInt()} pt"
        BarSlider.THICKNESS -> "${formatPt(Brushes.selectionWidths[v.roundToInt()].first)} pt"
    }
    Box {
        slider?.let { kind ->
            Popup(popupPositionProvider = AboveAnchor, onDismissRequest = ::closeSlider) {
                val span = kind.range.endInclusive - kind.range.start
                SliderPill(
                    label = kind.title,
                    value = label(kind, value),
                    fraction = (value - kind.range.start) / span,
                    steps = kind.steps,
                    onChange = { f ->
                        value = (kind.range.start + f * span).roundToInt().toFloat()
                        apply(kind, value)
                    },
                    onDone = {
                        if (kind == BarSlider.THICKNESS) {
                            lastThickness = value.roundToInt()
                            surface.setSelectionWidth(lastThickness)
                        }
                    },
                    onReset = if (kind == BarSlider.THICKNESS) null else ({ value = kind.reset; apply(kind, value) }),
                    onClose = ::closeSlider,
                    chip = if (kind == BarSlider.BORDER) ({ PillChip("No border", selected = value == 0f) { value = 0f; apply(kind, 0f) } }) else null,
                )
            }
        }
        val items = buildList {
            add(BarItem("colour", "Colour", popup = { open, close ->
                ColourRowPopover(open, close, colors, current = surface.selectionColor(), night = night) { it?.let(surface::recolorSelection) }
            }) {
                Box(Modifier.size(22.dp).clip(CircleShape).background(
                    androidx.compose.ui.graphics.Brush.sweepGradient((colors + colors.first()).map { it.inkAt(night) }),
                ))
            })
            fun slides(id: String, sym: String, kind: BarSlider) = add(symItem(id, sym, kind.title, selected = slider == kind) { toggleSlider(kind) })
            // Thickness (pictures alone: their border), as a slider pill. A lone table has its
            // Outer border pill instead (its grid lines are on the table's own bar).
            if (onTable == null) slides("thickness", Sym.LineWeight, if (onlyImages) BarSlider.BORDER else if (surface.selectionOnlyTapes()) BarSlider.TAPE else BarSlider.THICKNESS)

            // Style: another pen (selected writing), line style (pen strokes and shapes)
            val pens = revision >= 0 && surface.selectionHasHandwriting()
            val lines = revision >= 0 && surface.selectionHasPenStrokes()
            val styleLabel = if (pens && lines) "Style" else if (pens) "Pen" else "Line style"
            if (pens || lines) add(menuItem("style", styleLabel, null, 230.dp, icon = { tint ->
                if (pens) SymIcon(Sym.InkPen, size = 20.dp, tint = tint) else DashesIcon(tint)
            }) { close ->
                if (pens) {
                    val pen = surface.selectionPen()
                    OiMenuLabel("Pen")
                    PenType.entries.forEach { type ->
                        OiMenuRow(type.label, selected = type == pen, onClick = { surface.setSelectionPen(penSpec(type)); close() }) { tint ->
                            InkSample(FavouritePen(type, 0, type.kind.defaults[1], nibAngle = penSpec(type).nibAngle), tint, Modifier.size(44.dp, 22.dp), maxInk = 7.dp)
                        }
                    }
                }
                if (pens && lines) OiMenuDivider()
                if (lines) {
                    val current = surface.selectionLineStyle()
                    OiMenuLabel("Line style")
                    LineStyle.entries.forEach { style ->
                        OiMenuRow(style.label, selected = style == current, onClick = { surface.setSelectionLineStyle(style); close() }) { tint ->
                            LineStyleGlyph(style, tint)
                        }
                    }
                }
            })

            // Pictures: rounded corners, opacity, crop (crop: one picture at a time)
            if (surface.selectionHasImages()) {
                add(symItem("corners", Sym.RoundedCorner, "Corner radius", selected = slider == BarSlider.CORNERS) { toggleSlider(BarSlider.CORNERS) })
                slides("opacity", Sym.Opacity, BarSlider.OPACITY)
                if (surface.selectedImage() != null && onlyImages && surface.selectionCount() == 1) add(symItem("crop", Sym.Crop, "Crop") { closeSlider(); surface.beginCrop() })
            }
            // What can be done with the words
            val writing = revision >= 0 && surface.selectionHasHandwriting()
            groupItem("writing", "Writing", Sym.TextFields, buildList {
                if (writing) {
                    add(GroupAction("Convert to text", Sym.TextFields) { closeSlider(); onConvert() })
                    add(GroupAction("Tidy up", Sym.AutoFixHigh, active = slider == BarSlider.TIDY) { toggleSlider(BarSlider.TIDY) })
                    if (onMakeTask != null) add(GroupAction("Make task", Sym.AddTask) { closeSlider(); onMakeTask() })
                }
                if (writing || surface.selectedTypedText().isNotEmpty()) {
                    add(GroupAction("Summarize or explain", Sym.AutoAwesome) { closeSlider(); onSummarize() })
                }
            })?.let(::add)
            // Ink in table cells: whether it goes along with the table.
            groupItem("cells", "Table", Sym.TableChart, buildList {
                if (revision >= 0 && surface.selectionOnTable()) add(GroupAction("Attach to cell", Sym.TableChart) { closeSlider(); surface.attachSelectionToCells() })
                if (revision >= 0 && surface.selectionInCells()) add(GroupAction("Detach from table", Sym.LinkOff) { closeSlider(); surface.detachSelectionFromTables() })
            })?.let(::add)
            groupItem("links", "Links", Sym.Link, buildList {
                if (onLinkedNote != null) add(GroupAction("Add linked note", Sym.StickyNote2) { closeSlider(); onLinkedNote() })
                if (onLinkPassage != null) add(GroupAction("Link to a passage", Sym.StickyNote2) { closeSlider(); onLinkPassage() })
                if (onUnlink != null) add(GroupAction("Remove link to passage", Sym.LinkOff) { closeSlider(); onUnlink() })
                if (link != null) {
                    add(GroupAction("Open link", Sym.ArrowForward) { closeSlider(); link.onOpen() })
                    add(GroupAction("Edit link", Sym.AddLink) { closeSlider(); link.onEdit() })
                    add(GroupAction("Remove link", Sym.LinkOff) { closeSlider(); link.onRemove() })
                } else if (onLink != null) add(GroupAction("Link", Sym.AddLink) { closeSlider(); onLink() })
                if (onSend != null) add(GroupAction("Send to notes", Sym.MoveItem) { closeSlider(); onSend() })
            })?.let(::add)
            // One table: its outer border, and its own selection (rows, columns, cells).
            if (onTable != null) {
                slides("outer", Sym.BorderOuter, BarSlider.OUTER)
                add(symItem("table", Sym.TableChart, "Select rows, columns and cells") { closeSlider(); onTable() })
            }
            if (onShape != null) add(symItem("shape", Sym.Category, "Edit shape") { closeSlider(); onShape() })
            groupItem("turn", "Turn", Sym.RotateRight, listOf(
                GroupAction("Rotate", Sym.RotateRight, active = slider == BarSlider.ROTATE) { toggleSlider(BarSlider.ROTATE) },
                GroupAction("Flip horizontally", Sym.SwapHoriz) { closeSlider(); surface.flipSelection(horizontal = true) },
                GroupAction("Flip vertically", Sym.SwapVert) { closeSlider(); surface.flipSelection(horizontal = false) },
            ))?.let(::add)
            add(symItem("copy", Sym.ContentCopy, "Copy") { closeSlider(); copy() })
            add(symItem("duplicate", Sym.ControlPointDuplicate, "Duplicate") { closeSlider(); surface.duplicateSelection() })
            add(symItem("delete", Sym.Delete, "Delete selection", danger = true) { surface.deleteSelection() })
            addAll(moreItems(
                surface, MoreActions(aspect, onAspect, onScreenshot = onScreenshot, onKeep = onKeep, onMoveToLayer = onMoveToLayer),
                aligns = revision >= 0 && surface.selectionAligns(), reorders = revision >= 0 && surface.selectionReorders(),
                locked = revision >= 0 && surface.selectionLocked(), before = ::closeSlider,
            ))
        }
        CustomBar(items, SelectionBarStandard, layout, compactMore = false)
    }
}

/** The last thickness step picked on the selection bar (strokes don't report one back). */
private var lastThickness = 1

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun RotateDialog(onRotate: (Float) -> Unit, onDismiss: () -> Unit) {
    val c = Oi.colors
    var text by remember { mutableStateOf("") }
    val value = text.replace(',', '.').toFloatOrNull()
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    OiDialog(onDismiss = onDismiss, width = 460.dp, gap = 16.dp) {
        DlgTitle("Rotate selection", Sym.RotateRight)
        DlgText("Positive turns clockwise, negative turns anticlockwise.")
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            DlgCaps("Angle in degrees", c.primary)
            val shape = RoundedCornerShape(14.dp)
            Row(
                Modifier.fillMaxWidth().height(46.dp).clip(shape).background(c.field)
                    .border(if (focused) 1.5.dp else 1.dp, if (focused) c.primary else c.outline, shape)
                    .clickable { focus.requestFocus() }.padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val style = aiText(15f, FontWeight.SemiBold)
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (text.isEmpty()) Text("0", style = style, color = c.textFaint)
                    androidx.compose.foundation.text.BasicTextField(
                        value = text,
                        onValueChange = { text = it.filter { ch -> ch.isDigit() || ch in "-.," }.take(7) },
                        singleLine = true,
                        textStyle = style.copy(color = c.text),
                        cursorBrush = androidx.compose.ui.graphics.SolidColor(c.primary),
                        interactionSource = interaction,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    )
                }
                Text("°", style = style, color = c.textMuted)
            }
        }
        androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf(-90, -45, -15, 15, 45, 90, 180).forEach { preset ->
                val on = value == preset.toFloat()
                val chip = RoundedCornerShape(16.dp)
                Box(
                    Modifier.height(32.dp).clip(chip).background(if (on) c.primarySoft else c.field)
                        .then(if (on) Modifier.border(1.dp, c.primary, chip) else Modifier)
                        .clickable { text = preset.toString() }.padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        (if (preset > 0) "+" else "") + "$preset°",
                        style = aiText(12.5f, if (on) FontWeight.SemiBold else FontWeight.Medium),
                        color = if (on) c.onPrimarySoft else c.text,
                    )
                }
            }
        }
        DlgActions {
            DlgButton("Cancel", onDismiss, DlgKind.Secondary)
            DlgButton("Rotate", { value?.let(onRotate); onDismiss() }, DlgKind.Primary, enabled = value != null && value % 360f != 0f)
        }
    }
}

/** A finished picture, what it was made with, and whether what's in it is mostly light. */
private class ShotPicture(val bitmap: Bitmap, val freeform: Boolean, val background: Boolean, val light: Boolean)

/**
 * Picture of a part of the page or of the selection: cut out along its outline or as a rectangle, with
 * the paper or see-through; then Copy (to the system clipboard) or Share (Android share sheet).
 */
@Composable
internal fun ScreenshotDialog(surface: InkSurfaceView, shot: Shot, includeBackground: Boolean, onBackground: (Boolean) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val c = Oi.colors
    var freeform by remember(shot) { mutableStateOf(shot.drawn) }
    // The last picture stays until the next one is ready.
    var picture by remember(shot) { mutableStateOf<ShotPicture?>(null) }
    LaunchedEffect(shot, freeform, includeBackground) {
        val job = surface.shotImage(shot, freeform, includeBackground)
        val (free, background) = freeform to includeBackground
        picture = withContext(Dispatchers.Default) { renderingShot.withLock { job(screenshotRenderer) }.let { ShotPicture(it, free, background, looksLight(it)) } }
    }
    val ready = picture?.takeIf { it.freeform == freeform && it.background == includeBackground }?.bitmap

    OiDialog(onDismiss = onDismiss, width = 480.dp, gap = 16.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            DlgTitle("Screenshot", Sym.Screenshot)
            TextSegmented(listOf("Freeform", "Rectangle"), if (freeform) 0 else 1) { freeform = it == 0 }
        }
        val shape = RoundedCornerShape(16.dp)
        Box(
            Modifier.fillMaxWidth().heightIn(min = 220.dp, max = 400.dp).clip(shape).background(c.desk).border(1.dp, c.outline, shape),
            contentAlignment = Alignment.Center,
        ) {
            val shown = picture
            // Squares only mean something where the picture is see-through; dark ones let light ink be seen.
            if (shown != null && (!shown.background || shown.freeform)) Checkerboard(Modifier.matchParentSize(), dark = shown.light)
            if (shown == null) {
                DlgSpinner(28.dp, 3.dp)
            } else {
                Image(
                    shown.bitmap.asImageBitmap(), contentDescription = "Screenshot preview",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.padding(if (shown.background && !shown.freeform) 0.dp else 12.dp).heightIn(max = 400.dp),
                )
            }
        }
        DlgSwitchRow(
            "Include background",
            if (includeBackground) "Paper and its lines are included." else "Only what's on the page, on a transparent background.",
            includeBackground, onBackground,
        )
        DlgActions(start = { DlgButton("Close", onDismiss, DlgKind.Quiet) }) {
            DlgButton("Copy", { ready?.let { scope.launch { copyImage(context, it) } } }, DlgKind.Secondary, sym = Sym.ContentCopy, enabled = ready != null)
            DlgButton("Share", { ready?.let { scope.launch { shareImage(context, it) } } }, DlgKind.Primary, sym = Sym.Share, enabled = ready != null)
        }
    }
}

/** One picture at a time: they share the renderer. */
private val renderingShot = Mutex()
private val screenshotRenderer by lazy { Brushes.createOffscreenRenderer() }

/** Looks at some rows of [picture], which is enough to tell. */
private fun looksLight(picture: Bitmap): Boolean {
    val rows = minOf(picture.height, 160)
    val pixels = IntArray(picture.width * rows)
    for (i in 0 until rows) picture.getPixels(pixels, i * picture.width, picture.width, 0, i * picture.height / rows, picture.width, 1)
    return ShotMath.mostlyLight(pixels)
}

/** Grey-and-white squares, the usual way to show "this part is transparent"; [dark] ones for light ink. */
@Composable
private fun Checkerboard(modifier: Modifier, dark: Boolean) {
    Canvas(modifier) {
        val cell = 10.dp.toPx()
        drawRect(if (dark) Color(0xFF2B2D33) else Color.White)
        var y = 0f
        var row = 0
        while (y < size.height) {
            var x = if (row % 2 == 0) 0f else cell
            while (x < size.width) {
                drawRect(if (dark) Color(0xFF3A3D45) else Color(0xFFE5E8F0), Offset(x, y), Size(cell, cell))
                x += cell * 2
            }
            y += cell
            row++
        }
    }
}

/** Writes [bitmap] to the share folder and returns a content:// link other apps can read. */
private suspend fun exportPng(context: Context, bitmap: Bitmap): Uri = withContext(Dispatchers.IO) {
    val dir = File(context.cacheDir, "shared").apply { mkdirs() }
    // Old exports are only needed while another app reads them; keep the folder small.
    dir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 60 * 60 * 1000 }?.forEach { it.delete() }
    val file = File(dir, "screenshot-${System.currentTimeMillis()}.png")
    file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    FileProvider.getUriForFile(context, "${context.packageName}.files", file)
}

private suspend fun copyImage(context: Context, bitmap: Bitmap) {
    val uri = exportPng(context, bitmap)
    val clipboard = context.getSystemService(ClipboardManager::class.java)
    clipboard.setPrimaryClip(ClipData.newUri(context.contentResolver, "Screenshot", uri))
    Toast.makeText(context, "Copied to clipboard.", Toast.LENGTH_SHORT).show()
}

private suspend fun shareImage(context: Context, bitmap: Bitmap) {
    val uri = exportPng(context, bitmap)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "image/png"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, "Share screenshot"))
}

/** Places a popup centred just above its anchor (the selection bar), kept on screen. */
private object AboveAnchor : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val x = (anchorBounds.left + (anchorBounds.width - popupContentSize.width) / 2).coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0))
        val y = (anchorBounds.top - popupContentSize.height - 8).coerceAtLeast(0)
        return IntOffset(x, y)
    }
}

/** The slider pills the selection bar can show above itself. */
private enum class BarSlider(val title: String, val range: ClosedFloatingPointRange<Float>, val reset: Float, val steps: Int = 0) {
    ROTATE("Rotate", 0f..360f, 0f),
    /** Percent; Reset shows the writing as it was. */
    TIDY("Tidy up", 0f..100f, 0f),
    CORNERS("Corners", 0f..100f, 0f),
    OPACITY("Opacity", 10f..100f, 100f),
    /** A table's outer border, in tenths of a point (0–6 pt). */
    OUTER("Outer border", 0f..60f, 15f),
    /** Pictures' border, in half points (0–10 pt). */
    BORDER("Border", 0f..20f, 4f, steps = 19),
    /** How wide the strips of tape are, in points (the same range as the tape tool's). */
    TAPE("Thickness", 4f..72f, 18f),
    /** Index into [Brushes.selectionWidths]. */
    THICKNESS("Thickness", 0f..4f, 1f, steps = 3),
}
