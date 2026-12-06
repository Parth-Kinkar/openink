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
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.Icons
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
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.Opacity
import androidx.compose.material.icons.outlined.RoundedCorner
import androidx.compose.material.icons.outlined.ControlPointDuplicate
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Slider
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import io.github.parthkinkar.openink.canvas.Brushes
import io.github.parthkinkar.openink.canvas.InkSurfaceView
import io.github.parthkinkar.openink.canvas.LineStyle
import kotlinx.coroutines.Dispatchers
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

/** Floating actions for the current selection (FigCraft "Lasso Selection Bar"). */
@Composable
fun SelectionActionBar(
    surface: InkSurfaceView,
    /** Changes with the selection, so the buttons offered match what's selected now. */
    revision: Int,
    colors: List<Color>,
    /** Swatches show night-mode colours; picking one still stores the real colour. */
    night: Boolean,
    onScreenshot: () -> Unit,
    onConvert: () -> Unit,
    onSummarize: () -> Unit,
    /** Set when the selection is one table: switch to the table's own selection. */
    onTable: (() -> Unit)? = null,
) {
    // One slider pill at a time, just above the bar; the selection changes live while sliding and
    // the whole slide is one undo step.
    var slider by remember { mutableStateOf<BarSlider?>(null) }
    var value by remember { mutableFloatStateOf(0f) }
    DisposableEffect(surface) {
        onDispose {
            surface.endRotatePreview(commit = true)
            surface.endImagePreview(commit = true)
        }
    }
    val onlyImages = surface.selectionOnlyImages()
    fun closeSlider() {
        when (slider ?: return) {
            BarSlider.ROTATE -> surface.endRotatePreview(commit = true)
            BarSlider.CORNERS, BarSlider.OPACITY, BarSlider.OUTER, BarSlider.BORDER -> surface.endImagePreview(commit = true)
            BarSlider.THICKNESS -> {}
        }
        slider = null
    }
    fun apply(kind: BarSlider, v: Float) = when (kind) {
        BarSlider.ROTATE -> surface.setRotatePreview(v)
        BarSlider.CORNERS -> surface.previewImages { it.copy(cornerRadius = v / 100f) }
        BarSlider.OPACITY -> surface.previewImages { it.copy(opacity = v / 100f) }
        BarSlider.OUTER -> surface.previewElements { if (it is io.github.parthkinkar.openink.model.TableElement) it.copy(outerBorderWidth = v / 10f) else it }
        BarSlider.BORDER -> surface.previewImages { it.copy(borderWidth = v / 2f) }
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
            BarSlider.CORNERS -> ((image?.cornerRadius ?: 0f) * 100f).also { surface.beginImagePreview() }
            BarSlider.OPACITY -> ((image?.opacity ?: 1f) * 100f).also { surface.beginImagePreview() }
            BarSlider.OUTER -> ((surface.selectionTable()?.second?.outerBorderWidth ?: 1.5f) * 10f).also { surface.beginImagePreview() }
            BarSlider.BORDER -> ((image?.borderWidth ?: 0f) * 2f).coerceIn(kind.range).also { surface.beginImagePreview() }
            BarSlider.THICKNESS -> lastThickness.toFloat()
        }
        slider = kind
    }
    fun label(kind: BarSlider, v: Float) = when (kind) {
        BarSlider.ROTATE -> "${v.roundToInt()}°"
        BarSlider.CORNERS, BarSlider.OPACITY -> "${v.roundToInt()}%"
        BarSlider.OUTER -> "${formatPt(v.roundToInt() / 10f)} pt"
        BarSlider.BORDER -> "${formatPt(v.roundToInt() / 2f)} pt"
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
        ContextBar {
            // Colour
            ColourButton(
                "Colour", colors, current = surface.selectionColor(), shown = { it.shownAt(night) },
                onPick = { it?.let(surface::recolorSelection) },
            ) {
                Box(Modifier.size(22.dp).clip(CircleShape).background(
                    androidx.compose.ui.graphics.Brush.sweepGradient((colors + colors.first()).map { it.shownAt(night) }),
                ))
            }
            // Thickness (pictures alone: their border), as a slider pill. A lone table has its
            // Outer border pill instead (its grid lines are on the table's own bar).
            if (onTable == null) {
                val widthKind = if (onlyImages) BarSlider.BORDER else BarSlider.THICKNESS
                ContextSymButton(Sym.LineWeight, widthKind.title, selected = slider == widthKind) { toggleSlider(widthKind) }
            }

            // Line style (only when pen strokes or shapes are selected)
            val current = surface.selectionLineStyle()
            if (surface.selectionHasPenStrokes()) ContextMenuButton("Line style", "Line style", width = 210.dp, icon = { tint ->
                DashesIcon(tint)
            }) { close ->
                LineStyle.entries.forEach { style ->
                    OiMenuRow(style.label, selected = style == current, onClick = { surface.setSelectionLineStyle(style); close() }) { tint ->
                        LineStyleGlyph(style, tint)
                    }
                }
            }

            // Pictures: rounded corners, opacity, crop (crop: one picture at a time)
            if (surface.selectionHasImages()) {
                ContextSymButton(Sym.RoundedCorner, "Corner radius", selected = slider == BarSlider.CORNERS) { toggleSlider(BarSlider.CORNERS) }
                ContextSymButton(Sym.Opacity, "Opacity", selected = slider == BarSlider.OPACITY) { toggleSlider(BarSlider.OPACITY) }
                if (surface.selectedImage() != null && onlyImages && surface.selectionCount() == 1) {
                    ContextSymButton(Sym.Crop, "Crop") { closeSlider(); surface.beginCrop() }
                }
            }
            if (revision >= 0 && surface.selectionHasHandwriting()) {
                ContextSymButton(Sym.TextFields, "Convert to text") { closeSlider(); onConvert() }
            }
            if (revision >= 0 && (surface.selectionHasHandwriting() || surface.selectedTypedText().isNotEmpty())) {
                ContextSymButton(Sym.AutoAwesome, "Summarize or explain selection") { closeSlider(); onSummarize() }
            }
            // One table: its outer border, and its own selection (rows, columns, cells).
            if (onTable != null) {
                ContextSymButton(Sym.BorderOuter, "Outer border", selected = slider == BarSlider.OUTER) { toggleSlider(BarSlider.OUTER) }
                ContextSymButton(Sym.TableChart, "Select rows, columns and cells") { closeSlider(); onTable() }
            }
            ContextSymButton(Sym.RotateRight, "Rotate", selected = slider == BarSlider.ROTATE) { toggleSlider(BarSlider.ROTATE) }
            ContextSymButton(Sym.ControlPointDuplicate, "Duplicate") { closeSlider(); surface.duplicateSelection() }
            ContextSymButton(Sym.Delete, "Delete selection", danger = true) { surface.deleteSelection() }

            ContextDivider()

            ContextMenuButton("More", "More", width = 200.dp, icon = { tint -> SymIcon(Sym.MoreHoriz, size = 20.dp, tint = tint) }) { close ->
                OiMenuItem("Copy", Sym.ContentCopy, onClick = { surface.copySelection(); close() })
                OiMenuItem("Cut", Sym.ContentCut, onClick = { surface.cutSelection(); close() })
                OiMenuItem("Screenshot", Sym.Screenshot, onClick = { close(); onScreenshot() })
            }
        }
    }
}

/** The last thickness step picked on the selection bar (strokes don't report one back). */
private var lastThickness = 1

@Composable
fun RotateDialog(onRotate: (Float) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf("") }
    val value = text.replace(',', '.').toFloatOrNull()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rotate selection") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.filter { ch -> ch.isDigit() || ch in "-.," }.take(7) },
                    label = { Text("Angle in degrees") },
                    suffix = { Text("°") },
                    supportingText = { Text("Positive turns clockwise, negative turns anticlockwise.") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(-90, -45, -15, 15, 45, 90, 180).forEach { preset ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable { text = preset.toString() },
                        ) {
                            Text(
                                (if (preset > 0) "+" else "") + "$preset°",
                                style = MaterialTheme.typography.labelLarge,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { value?.let(onRotate); onDismiss() }, enabled = value != null && value % 360f != 0f) {
                Text("Rotate")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * Picture of the selection with a background toggle, plus Copy (image to the system clipboard) and
 * Share (Android share sheet).
 */
@Composable
fun ScreenshotDialog(surface: InkSurfaceView, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var includeBackground by remember { mutableStateOf(true) }
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(includeBackground) {
        bitmap = null
        val job = surface.selectionImageJob(includeBackground) ?: return@LaunchedEffect
        bitmap = withContext(Dispatchers.Default) { job(screenshotRenderer) }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Screenshot of selection") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 160.dp, max = 420.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    // Squares only mean something when the picture is see-through.
                    if (!includeBackground) Checkerboard(Modifier.matchParentSize())
                    val image = bitmap
                    if (image == null) {
                        CircularProgressIndicator()
                    } else {
                        Image(
                            image.asImageBitmap(), contentDescription = "Selection preview",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.padding(8.dp).heightIn(max = 400.dp),
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Include background", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            if (includeBackground) "Paper and its lines are included." else "Only the ink, on a transparent background.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = includeBackground, onCheckedChange = { includeBackground = it })
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    onClick = { bitmap?.let { copyImage(context, it) } },
                    enabled = bitmap != null,
                ) {
                    Icon(Icons.Outlined.ContentCopy, null)
                    Spacer(Modifier.width(6.dp))
                    Text("Copy")
                }
                FilledTonalButton(
                    onClick = { bitmap?.let { shareImage(context, it) } },
                    enabled = bitmap != null,
                ) {
                    Icon(Icons.Outlined.Share, null)
                    Spacer(Modifier.width(6.dp))
                    Text("Share")
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

private val screenshotRenderer by lazy { Brushes.createOffscreenRenderer() }

/** Grey-and-white squares, the usual way to show "this part is transparent". */
@Composable
private fun Checkerboard(modifier: Modifier) {
    Canvas(modifier) {
        val cell = 10.dp.toPx()
        drawRect(Color.White)
        var y = 0f
        var row = 0
        while (y < size.height) {
            var x = if (row % 2 == 0) 0f else cell
            while (x < size.width) {
                drawRect(Color(0xFFE6E8EB), Offset(x, y), Size(cell, cell))
                x += cell * 2
            }
            y += cell
            row++
        }
    }
}

/** Writes [bitmap] to the share folder and returns a content:// link other apps can read. */
private fun exportPng(context: Context, bitmap: Bitmap): Uri {
    val dir = File(context.cacheDir, "shared").apply { mkdirs() }
    // Old exports are only needed while another app reads them; keep the folder small.
    dir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 60 * 60 * 1000 }?.forEach { it.delete() }
    val file = File(dir, "selection-${System.currentTimeMillis()}.png")
    file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    return FileProvider.getUriForFile(context, "${context.packageName}.files", file)
}

private fun copyImage(context: Context, bitmap: Bitmap) {
    val uri = exportPng(context, bitmap)
    val clipboard = context.getSystemService(ClipboardManager::class.java)
    clipboard.setPrimaryClip(ClipData.newUri(context.contentResolver, "Selection", uri))
    Toast.makeText(context, "Image copied", Toast.LENGTH_SHORT).show()
}

private fun shareImage(context: Context, bitmap: Bitmap) {
    val uri = exportPng(context, bitmap)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "image/png"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, "Share selection"))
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
    CORNERS("Corners", 0f..100f, 0f),
    OPACITY("Opacity", 10f..100f, 100f),
    /** A table's outer border, in tenths of a point (0–6 pt). */
    OUTER("Outer border", 0f..60f, 15f),
    /** Pictures' border, in half points (0–10 pt). */
    BORDER("Border", 0f..20f, 4f, steps = 19),
    /** Index into [Brushes.selectionWidths]. */
    THICKNESS("Thickness", 0f..4f, 1f, steps = 3),
}
