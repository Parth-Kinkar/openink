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

/** Floating actions for the current selection: colour, width, line style, rotate, delete, more. */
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
    var pickingColor by remember { mutableStateOf(false) }
    // One slider at a time, just above the bar; the selection changes live while sliding and
    // the whole slide is one undo step.
    var slider by remember { mutableStateOf<BarSlider?>(null) }
    var value by remember { mutableFloatStateOf(0f) }
    DisposableEffect(surface) {
        onDispose {
            surface.endRotatePreview(commit = true)
            surface.endImagePreview(commit = true)
        }
    }
    fun closeSlider() {
        when (slider ?: return) {
            BarSlider.ROTATE -> surface.endRotatePreview(commit = true)
            BarSlider.CORNERS, BarSlider.OPACITY, BarSlider.OUTER -> surface.endImagePreview(commit = true)
        }
        slider = null
    }
    fun apply(kind: BarSlider, v: Float) = when (kind) {
        BarSlider.ROTATE -> surface.setRotatePreview(v)
        BarSlider.CORNERS -> surface.previewImages { it.copy(cornerRadius = v / 100f) }
        BarSlider.OPACITY -> surface.previewImages { it.copy(opacity = v / 100f) }
        BarSlider.OUTER -> surface.previewElements { if (it is io.github.parthkinkar.openink.model.TableElement) it.copy(outerBorderWidth = v / 10f) else it }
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
        }
        slider = kind
    }
    Box {
    slider?.let { kind ->
        Popup(popupPositionProvider = AboveAnchor, onDismissRequest = ::closeSlider) {
            Surface(shape = RoundedCornerShape(22.dp), tonalElevation = 3.dp, shadowElevation = 8.dp) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        when (kind) {
                            BarSlider.ROTATE -> "${value.roundToInt()}°"
                            BarSlider.CORNERS -> "Corners ${value.roundToInt()}%"
                            BarSlider.OPACITY -> "Opacity ${value.roundToInt()}%"
                            BarSlider.OUTER -> "Border ${value.roundToInt() / 10f} pt"
                        },
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.width(if (kind == BarSlider.ROTATE) 44.dp else 124.dp),
                    )
                    Slider(
                        value = value,
                        onValueChange = {
                            value = it.roundToInt().toFloat()
                            apply(kind, value)
                        },
                        valueRange = kind.range,
                        modifier = Modifier.width(300.dp),
                    )
                    BarButton(onClick = { value = kind.reset; apply(kind, value) }) {
                        Icon(Icons.Outlined.RestartAlt, contentDescription = "Reset")
                    }
                    BarButton(onClick = ::closeSlider) { Icon(Icons.Outlined.Check, contentDescription = "Done") }
                }
            }
        }
    }
    Surface(shape = RoundedCornerShape(22.dp), tonalElevation = 3.dp, shadowElevation = 8.dp) {
        Row(Modifier.padding(horizontal = 4.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            // Colour
            MenuButton(
                icon = {
                    Box(Modifier.size(22.dp).clip(CircleShape).background(
                        androidx.compose.ui.graphics.Brush.sweepGradient((colors + colors.first()).map { it.shownAt(night) }),
                    ))
                },
                label = "Colour",
            ) { close ->
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    colors.forEach { c ->
                        Box(
                            Modifier.size(32.dp).clip(CircleShape).background(c.shownAt(night))
                                .clickable { surface.recolorSelection(c.toArgb()); close() },
                        )
                    }
                    ColorWheelButton(Color.Unspecified, custom = false, size = 36.dp) { pickingColor = true; close() }
                }
            }
            if (pickingColor) {
                ColorPickerDialog(
                    initial = surface.selectionColor()?.let { Color(it) } ?: colors.first(),
                    onPick = { surface.recolorSelection(it.toArgb()) },
                    onDismiss = { pickingColor = false },
                )
            }

            // Width (for pictures: their border)
            val images = surface.selectionHasImages()
            MenuButton(icon = { Icon(Icons.Outlined.LineWeight, null) }, label = if (surface.selectionOnlyImages()) "Border" else "Thickness") { close ->
                if (images) {
                    DropdownMenuItem(text = { Text("No border") }, onClick = { surface.removeImageBorders(); close() })
                }
                Brushes.selectionWidths.forEachIndexed { i, _ ->
                    DropdownMenuItem(
                        text = {
                            val lineColor = MaterialTheme.colorScheme.onSurface
                            Canvas(Modifier.size(width = 96.dp, height = 20.dp)) {
                                val w = (1.5f + i * 1.6f).dp.toPx()
                                drawLine(lineColor, Offset(w, center.y), Offset(size.width - w, center.y), w, StrokeCap.Round)
                            }
                        },
                        onClick = { surface.setSelectionWidth(i); close() },
                    )
                }
            }

            // Line style (only when pen strokes or shapes are selected)
            val current = surface.selectionLineStyle()
            if (surface.selectionHasPenStrokes()) MenuButton(
                icon = { LineStyleSample(LineStyle.DASHED, MaterialTheme.colorScheme.onSurface, width = 26.dp) },
                label = "Line style",
            ) { close ->
                LineStyle.entries.forEach { style ->
                    DropdownMenuItem(
                        text = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                LineStyleSample(style, MaterialTheme.colorScheme.onSurface, width = 64.dp)
                                Spacer(Modifier.width(12.dp))
                                Text(style.label, color = if (style == current) MaterialTheme.colorScheme.primary else Color.Unspecified)
                            }
                        },
                        onClick = { surface.setSelectionLineStyle(style); close() },
                    )
                }
            }

            // Pictures: rounded corners, opacity, crop (crop: one picture at a time)
            if (images) {
                SliderButton(Icons.Outlined.RoundedCorner, "Corner radius", slider == BarSlider.CORNERS) { toggleSlider(BarSlider.CORNERS) }
                SliderButton(Icons.Outlined.Opacity, "Opacity", slider == BarSlider.OPACITY) { toggleSlider(BarSlider.OPACITY) }
                if (surface.selectedImage() != null && surface.selectionOnlyImages() && surface.selectionCount() == 1) {
                    BarButton(onClick = { closeSlider(); surface.beginCrop() }) { Icon(Icons.Outlined.Crop, contentDescription = "Crop") }
                }
            }
            if (revision >= 0 && surface.selectionHasHandwriting()) {
                BarButton(onClick = { closeSlider(); onConvert() }) { Icon(Icons.Outlined.TextFields, contentDescription = "Convert to text") }
            }
            if (revision >= 0 && (surface.selectionHasHandwriting() || surface.selectedTypedText().isNotEmpty())) {
                BarButton(onClick = { closeSlider(); onSummarize() }) { Icon(Icons.Outlined.AutoAwesome, contentDescription = "Summarize or explain selection") }
            }
            // One table: its outer border, and its own selection (rows, columns, cells).
            if (onTable != null) {
                SliderButton(Icons.Outlined.BorderOuter, "Outer border", slider == BarSlider.OUTER) { toggleSlider(BarSlider.OUTER) }
                BarButton(onClick = { closeSlider(); onTable() }) { Icon(Icons.Outlined.TableChart, contentDescription = "Select rows, columns and cells") }
            }
            SliderButton(Icons.Outlined.RotateRight, "Rotate", slider == BarSlider.ROTATE) { toggleSlider(BarSlider.ROTATE) }
            BarButton(onClick = { closeSlider(); surface.duplicateSelection() }) {
                Icon(Icons.Outlined.ControlPointDuplicate, contentDescription = "Duplicate")
            }
            BarButton(onClick = surface::deleteSelection) { Icon(Icons.Outlined.Delete, contentDescription = "Delete selection") }

            VerticalDivider(Modifier.height(24.dp).padding(horizontal = 2.dp))

            MenuButton(icon = { Icon(Icons.Outlined.MoreHoriz, null) }, label = "More") { close ->
                DropdownMenuItem(
                    text = { Text("Copy") },
                    leadingIcon = { Icon(Icons.Outlined.ContentCopy, null) },
                    onClick = { surface.copySelection(); close() },
                )
                DropdownMenuItem(
                    text = { Text("Cut") },
                    leadingIcon = { Icon(Icons.Outlined.ContentCut, null) },
                    onClick = { surface.cutSelection(); close() },
                )
                DropdownMenuItem(
                    text = { Text("Screenshot") },
                    leadingIcon = { Icon(Icons.Outlined.Screenshot, null) },
                    onClick = { close(); onScreenshot() },
                )
            }
        }
    }
}
}

@Composable
internal fun MenuButton(
    icon: @Composable () -> Unit,
    label: String,
    enabled: Boolean = true,
    menu: @Composable (close: () -> Unit) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        BarButton(onClick = { open = true }, enabled = enabled) {
            // Dim the custom-drawn icons too when the action doesn't apply.
            Box(Modifier.graphicsLayer { alpha = if (enabled) 1f else 0.38f }) { icon() }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Text(label, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            menu { open = false }
        }
    }
}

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

/** The sliders the selection bar can show above itself. */
private enum class BarSlider(val range: ClosedFloatingPointRange<Float>, val reset: Float) {
    ROTATE(0f..360f, 0f),
    CORNERS(0f..100f, 0f),
    OPACITY(10f..100f, 100f),
    /** A table's outer border, in tenths of a point (0–6 pt). */
    OUTER(0f..60f, 15f),
}

@Composable
private fun SliderButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, open: Boolean, onClick: () -> Unit) {
    BarButton(
        onClick = onClick,
        modifier = if (open) Modifier.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f), CircleShape) else Modifier,
    ) { Icon(icon, contentDescription = label, tint = if (open) MaterialTheme.colorScheme.primary else LocalContentColor.current) }
}
