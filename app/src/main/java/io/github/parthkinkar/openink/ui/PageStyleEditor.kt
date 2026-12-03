package io.github.parthkinkar.openink.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CropLandscape
import androidx.compose.material.icons.outlined.CropPortrait
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.parthkinkar.openink.canvas.PagePainter
import io.github.parthkinkar.openink.model.PageStyle
import io.github.parthkinkar.openink.model.PageTemplate
import io.github.parthkinkar.openink.model.PaperSize
import kotlin.math.roundToInt

/** Paper colours offered in the template editor. */
internal val PaperColors = listOf(
    Color(0xFFFFFFFF) to "White",
    Color(0xFFFFFBF0) to "Ivory",
    Color(0xFFFFF9DB) to "Yellow",
    Color(0xFFEBFBEE) to "Green",
    Color(0xFFE7F5FF) to "Blue",
    Color(0xFFFFF0F6) to "Pink",
    Color(0xFFF1F3F5) to "Grey",
    Color(0xFF2B2D31) to "Charcoal",
    Color(0xFF000000) to "Black",
)

/**
 * Template editor: page size, paper colour, pattern, and the pattern's line density and width.
 * A panel over the editor (like Settings). Nothing changes until an Apply button is pressed.
 *
 * [forCanvas] = editing the infinite canvas: no size, and a single Apply.
 */
@Composable
fun PageStyleEditor(
    initial: PageStyle,
    forCanvas: Boolean,
    onApply: (style: PageStyle, allPages: Boolean) -> Unit,
    /** The page shows an imported PDF page: its size and orientation come from the PDF. */
    pdfPage: Boolean = false,
    /** Replaces the "Page template" / "Canvas template" heading. */
    title: String? = null,
    /** Set = one button with this label instead of the Apply buttons (it calls [onApply] with allPages = true). */
    applyLabel: String? = null,
    onClose: () -> Unit,
) {
    var style by remember { mutableStateOf(initial) }
    BackHandler(onBack = onClose)

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.4f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClose),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            tonalElevation = 2.dp,
            shadowElevation = 12.dp,
            modifier = Modifier
                .widthIn(max = 640.dp)
                .fillMaxWidth(0.92f)
                .fillMaxHeight(0.92f)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
        ) {
            Column {
                Row(Modifier.padding(start = 24.dp, end = 8.dp, top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        title ?: if (forCanvas) "Canvas template" else "Page template",
                        style = MaterialTheme.typography.headlineSmall,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, contentDescription = "Close") }
                }

                Column(
                    Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 24.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (forCanvas || pdfPage) {
                        Preview(style, forCanvas)
                    } else {
                        // Orientation switch beside the example page.
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.weight(1f)) { Preview(style, forCanvas) }
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                OrientationOption("Portrait", Icons.Outlined.CropPortrait, !style.landscape && !style.hasCustomSize) {
                                    style = style.copy(landscape = false, customWidth = 0f, customHeight = 0f)
                                }
                                OrientationOption("Landscape", Icons.Outlined.CropLandscape, style.landscape && !style.hasCustomSize) {
                                    style = style.copy(landscape = true, customWidth = 0f, customHeight = 0f)
                                }
                            }
                        }
                    }

                    if (pdfPage) {
                        Label("Size")
                        Text(
                            "From the PDF: %d × %d mm. PDF pages keep their size; colour and pattern still apply."
                                .format((style.width / 72f * 25.4f).roundToInt(), (style.height / 72f * 25.4f).roundToInt()),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else if (!forCanvas) {
                        Label("Size")
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            PaperSize.entries.forEachIndexed { i, size ->
                                SegmentedButton(
                                    selected = style.size == size && !style.hasCustomSize,
                                    onClick = { style = style.copy(size = size, customWidth = 0f, customHeight = 0f) },
                                    shape = SegmentedButtonDefaults.itemShape(i, PaperSize.entries.size),
                                ) { Text(size.label) }
                            }
                        }
                    }

                    Label("Paper colour")
                    var pickingPaper by remember { mutableStateOf(false) }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        PaperColors.forEach { (color, name) ->
                            val selected = style.paperArgb == color.toArgb()
                            Box(
                                Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(color)
                                    .border(
                                        if (selected) 3.dp else 1.dp,
                                        if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                        CircleShape,
                                    )
                                    .clickable { style = style.copy(paperArgb = color.toArgb()) },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (selected) {
                                    Icon(
                                        Icons.Outlined.Check, contentDescription = name,
                                        tint = if (color.luminanceIsDark()) Color.White else Color.Black,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                        // Any other colour.
                        val paper = Color(style.paperArgb)
                        ColorWheelButton(paper, custom = PaperColors.none { it.first == paper }, size = 40.dp) { pickingPaper = true }
                    }
                    if (pickingPaper) {
                        ColorPickerDialog(
                            initial = Color(style.paperArgb),
                            title = "Paper colour",
                            onPick = { style = style.copy(paperArgb = it.toArgb()) },
                            onDismiss = { pickingPaper = false },
                        )
                    }

                    Label("Pattern")
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        PageTemplate.entries.forEachIndexed { i, t ->
                            SegmentedButton(
                                selected = style.template == t,
                                onClick = { style = style.copy(template = t) },
                                shape = SegmentedButtonDefaults.itemShape(i, PageTemplate.entries.size),
                            ) { Text(t.label) }
                        }
                    }

                    if (style.template != PageTemplate.BLANK) {
                        SliderRow(
                            title = "Line density",
                            hint = "How close together the lines or dots are",
                            low = "Sparse", high = "Dense",
                            value = style.density,
                        ) { style = style.copy(density = it) }
                        SliderRow(
                            title = "Line width",
                            hint = "How bold the lines or dots are",
                            low = "Thin", high = "Bold",
                            value = style.lineWidth,
                        ) { style = style.copy(lineWidth = it) }
                    }
                    Spacer(Modifier.height(4.dp))
                }

                HorizontalDivider()
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                ) {
                    if (forCanvas || applyLabel != null) {
                        Button(onClick = { onApply(style, true); onClose() }) { Text(applyLabel ?: "Apply") }
                    } else {
                        FilledTonalButton(onClick = { onApply(style, false); onClose() }) { Text("Apply to this page") }
                        Button(onClick = { onApply(style, true); onClose() }) { Text("Apply to all pages") }
                    }
                }
            }
        }
    }
}

@Composable
private fun OrientationOption(label: String, icon: ImageVector, selected: Boolean, onClick: () -> Unit) {
    val tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        Modifier
            .width(96.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else Color.Transparent)
            .border(1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(28.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = tint)
    }
}

@Composable
private fun Label(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
}

/** A 1–10 slider; only whole steps, so values stay sensible. */
@Composable
private fun SliderRow(title: String, hint: String, low: String, high: String, value: Int, onChange: (Int) -> Unit) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Label(title)
                Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("$value", style = MaterialTheme.typography.titleMedium)
        }
        Slider(
            value = value.toFloat(),
            onValueChange = { onChange(it.roundToInt().coerceIn(1, 10)) },
            valueRange = 1f..10f,
            steps = 8, // 1, 2, … 10
        )
        Row {
            Text(low, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            Text(high, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * Live preview. Pages are drawn at their relative size (A3 big, A7 small) so the size choice is
 * visible; the canvas shows a square patch.
 */
@Composable
private fun Preview(style: PageStyle, forCanvas: Boolean) {
    Box(Modifier.fillMaxWidth().height(300.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val w = if (forCanvas) 400f else style.width
            val h = if (forCanvas) 280f else style.height
            // An A3 sheet's long side fits the preview (either way round); smaller sizes shrink proportionally.
            val scale = minOf(size.height, size.width) / PaperSize.A3.height * if (forCanvas) 1.6f else 1f
            val left = (size.width - w * scale) / 2
            val top = (size.height - h * scale) / 2
            drawIntoCanvas { c ->
                val native = c.nativeCanvas
                native.save()
                native.translate(left, top)
                native.scale(scale, scale)
                native.clipRect(0f, 0f, w, h)
                native.drawColor(style.paperArgb)
                if (forCanvas) {
                    PagePainter.drawPattern(native, style, android.graphics.RectF(0f, 0f, w, h), scale)
                } else {
                    PagePainter.drawPaper(native, style, pxPerPt = scale)
                }
                native.restore()
                // Thin outline so white paper shows on a light panel.
                native.drawRect(left, top, left + w * scale, top + h * scale, android.graphics.Paint().apply {
                    this.style = android.graphics.Paint.Style.STROKE
                    color = 0x40000000
                    strokeWidth = 2f
                })
            }
        }
    }
}

/** A small picture of [style] that fits its box (pages keep their shape; the canvas fills the box). */
@Composable
fun StyleThumbnail(style: PageStyle, forCanvas: Boolean, modifier: Modifier = Modifier) {
    val outline = MaterialTheme.colorScheme.outline.toArgb()
    Canvas(modifier) {
        val w = if (forCanvas) 300f else style.width
        val h = if (forCanvas) 300f * size.height / size.width else style.height
        val scale = minOf(size.width / w, size.height / h)
        val left = (size.width - w * scale) / 2
        val top = (size.height - h * scale) / 2
        drawIntoCanvas { c ->
            val native = c.nativeCanvas
            native.save()
            native.translate(left, top)
            native.scale(scale, scale)
            native.clipRect(0f, 0f, w, h)
            native.drawColor(style.paperArgb)
            if (forCanvas) {
                PagePainter.drawPattern(native, style, android.graphics.RectF(0f, 0f, w, h), scale)
            } else {
                PagePainter.drawPaper(native, style, pxPerPt = scale)
            }
            native.restore()
            native.drawRect(left, top, left + w * scale, top + h * scale, android.graphics.Paint().apply {
                this.style = android.graphics.Paint.Style.STROKE
                color = outline
                strokeWidth = 1.5f
            })
        }
    }
}

/** "White", "Charcoal", … for a preset paper colour, "Custom colour" otherwise. */
fun paperColorName(argb: Int): String = PaperColors.firstOrNull { it.first.toArgb() == argb }?.second ?: "Custom colour"

private fun Color.luminanceIsDark(): Boolean = (0.299f * red + 0.587f * green + 0.114f * blue) < 0.5f
