package io.github.parthkinkar.openink.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

private fun ui(size: Float, weight: FontWeight) = TextStyle(fontFamily = InterFamily, fontWeight = weight, fontSize = size.sp)

/**
 * Template editor: page size, paper colour, pattern, and the pattern's line density and width.
 * A panel over the editor (like Settings). Nothing changes until an Apply button is pressed.
 * Landscape: a 640-dp panel the height of the screen (the body scrolls); portrait: the screen
 * width less 35 dp each side, as tall as its content.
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
    val c = Oi.colors

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(c.scrim)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClose),
        contentAlignment = Alignment.Center,
    ) {
        val portrait = maxHeight > maxWidth
        val width = if (portrait) maxWidth - 70.dp else minOf(640.dp, maxWidth - 80.dp)
        val margin = if (portrait) 70.dp else 40.dp
        val shape = RoundedCornerShape(26.dp)
        Surface(
            shape = shape,
            color = c.card,
            contentColor = c.text,
            shadowElevation = 20.dp,
            border = BorderStroke(1.dp, c.outline),
            modifier = Modifier
                .width(width)
                .heightIn(max = maxHeight - margin * 2)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
        ) {
            Column {
                Row(
                    Modifier.fillMaxWidth().padding(start = 24.dp, end = 20.dp, top = 18.dp, bottom = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        title ?: if (forCanvas) "Canvas template" else "Page template",
                        style = OiType.DialogTitle, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    OiIconButton(Sym.Close, "Close", onClose, size = 40.dp, iconSize = 20.dp)
                }
                Divider()

                Column(
                    Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 24.dp, vertical = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    if (forCanvas || pdfPage) {
                        Preview(style, forCanvas, pdfPage)
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Box(Modifier.weight(1f)) { Preview(style, forCanvas, pdfPage) }
                            Column(Modifier.width(110.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                OrientationTile("Portrait", Sym.CropPortrait, !style.landscape && !style.hasCustomSize) {
                                    style = style.copy(landscape = false, customWidth = 0f, customHeight = 0f)
                                }
                                OrientationTile("Landscape", Sym.CropLandscape, style.landscape && !style.hasCustomSize) {
                                    style = style.copy(landscape = true, customWidth = 0f, customHeight = 0f)
                                }
                            }
                        }
                    }

                    if (pdfPage) {
                        PdfSizeCard(style)
                    } else if (!forCanvas) {
                        Section("Size") {
                            SizeSegments(style) { style = style.copy(size = it, customWidth = 0f, customHeight = 0f) }
                        }
                    }

                    var pickingPaper by remember { mutableStateOf(false) }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("PAPER COLOUR", style = OiType.Caps, color = c.primary, modifier = Modifier.weight(1f))
                            Text(paperColorName(style.paperArgb), style = ui(12.5f, FontWeight.Medium), color = c.textMuted)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            PaperColors.forEach { (color, name) ->
                                Swatch(color, name, style.paperArgb == color.toArgb()) { style = style.copy(paperArgb = color.toArgb()) }
                            }
                            val paper = Color(style.paperArgb)
                            ColorWheelButton(paper, custom = PaperColors.none { it.first == paper }, size = 36.dp, ring = 28.dp) { pickingPaper = true }
                        }
                    }
                    if (pickingPaper) {
                        ColorPickerDialog(
                            initial = Color(style.paperArgb),
                            title = "Paper colour",
                            onPick = { style = style.copy(paperArgb = it.toArgb()) },
                            onDismiss = { pickingPaper = false },
                        )
                    }

                    Section("Pattern") {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            PageTemplate.entries.forEach { t ->
                                PatternTile(t, style.template == t, Modifier.weight(1f)) { style = style.copy(template = t) }
                            }
                        }
                    }

                    if (style.template != PageTemplate.BLANK) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(c.bg)
                                .border(1.dp, c.outline, RoundedCornerShape(16.dp)),
                        ) {
                            SliderRow(
                                title = "Line density", hint = "How close together the lines or dots are",
                                low = "Sparse", high = "Dense", value = style.density,
                                padding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 12.dp),
                            ) { style = style.copy(density = it) }
                            Divider()
                            SliderRow(
                                title = "Line width", hint = "How bold the lines or dots are",
                                low = "Thin", high = "Bold", value = style.lineWidth,
                                padding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 14.dp),
                            ) { style = style.copy(lineWidth = it) }
                        }
                    }
                }

                Divider()
                Row(
                    Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 14.dp, bottom = 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (forCanvas || applyLabel != null) {
                        OiButton(applyLabel ?: "Apply", { onApply(style, true); onClose() })
                    } else {
                        OiButton("Apply to this page", { onApply(style, false); onClose() }, kind = OiButtonKind.Secondary)
                        OiButton("Apply to all pages", { onApply(style, true); onClose() })
                    }
                }
            }
        }
    }
}

@Composable
private fun Divider() = Box(Modifier.fillMaxWidth().height(1.dp).background(Oi.colors.outline))

@Composable
private fun Section(label: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label.uppercase(), style = OiType.Caps, color = Oi.colors.primary)
        content()
    }
}

@Composable
private fun OrientationTile(label: String, sym: String, selected: Boolean, onClick: () -> Unit) {
    val c = Oi.colors
    CardTile(selected, Modifier.fillMaxWidth(), height = 106.dp, onClick = onClick) {
        SymIcon(sym, size = 26.dp, tint = if (selected) c.onPrimarySoft else c.textMuted)
        Spacer(Modifier.height(6.dp))
        Text(label, style = ui(13f, if (selected) FontWeight.SemiBold else FontWeight.Medium), color = if (selected) c.onPrimarySoft else c.text)
    }
}

/** A3 … A7 in one `field` pill; the picked size tinted. A custom (imported) size picks none. */
@Composable
private fun SizeSegments(style: PageStyle, onPick: (PaperSize) -> Unit) {
    val c = Oi.colors
    Row(
        Modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(22.dp)).background(c.field).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        PaperSize.entries.forEach { size ->
            val selected = style.size == size && !style.hasCustomSize
            val shape = RoundedCornerShape(18.dp)
            Box(
                Modifier
                    .weight(1f)
                    .height(36.dp)
                    .clip(shape)
                    .then(if (selected) Modifier.background(c.primarySoft).border(1.dp, c.primary, shape) else Modifier)
                    .clickable { onPick(size) },
                contentAlignment = Alignment.Center,
            ) {
                Text(size.label, style = ui(13.5f, if (selected) FontWeight.SemiBold else FontWeight.Medium), color = if (selected) c.onPrimarySoft else c.textMuted)
            }
        }
    }
}

@Composable
private fun PdfSizeCard(style: PageStyle) {
    val c = Oi.colors
    val shape = RoundedCornerShape(16.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape).background(c.bg).border(1.dp, c.outline, shape).padding(horizontal = 20.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SymIcon(Sym.PictureAsPdf, size = 20.dp, tint = c.primary)
            Text("Size locked to PDF page", style = ui(15f, FontWeight.SemiBold), color = c.text)
        }
        Text(
            "From the PDF: %d × %d mm. PDF pages keep their size; colour and pattern still apply.".format(mm(style.width), mm(style.height)),
            style = ui(13f, FontWeight.Normal), color = c.textMuted,
        )
    }
}

@Composable
private fun Swatch(color: Color, name: String, selected: Boolean, onClick: () -> Unit) {
    val c = Oi.colors
    Box(
        Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(color)
            .border(if (selected) 2.5.dp else 1.dp, if (selected) c.primary else c.outline, CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) SymIcon(Sym.Check, size = 18.dp, tint = if (color.luminanceIsDark()) Color.White else Color(0xFF14151A), contentDescription = name)
    }
}

/** A pattern tile: a tiny page showing the pattern, its name under it. */
@Composable
private fun PatternTile(template: PageTemplate, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = Oi.colors
    CardTile(selected, modifier, height = 74.dp, onClick = onClick) {
        val border = if (selected) c.primary else c.outline
        Canvas(Modifier.size(22.dp, 28.dp)) { drawMiniPage(template, border) }
        Spacer(Modifier.height(6.dp))
        Text(template.label, style = ui(13f, if (selected) FontWeight.SemiBold else FontWeight.Medium), color = if (selected) c.onPrimarySoft else c.text)
    }
}

private fun DrawScope.drawMiniPage(template: PageTemplate, border: Color) {
    val r = CornerRadius(4.dp.toPx())
    drawRoundRect(Color.White, cornerRadius = r)
    val line = Color(0xFF94A3B8)
    val w = size.width
    val h = size.height
    val px = 1.dp.toPx()
    when (template) {
        PageTemplate.BLANK -> Unit
        PageTemplate.RULED -> for (i in 1..3) drawRect(line, Offset(0f, h * i / 4f), Size(w, px))
        PageTemplate.GRID -> {
            for (i in 1..2) drawRect(line, Offset(0f, h * i / 3f), Size(w, px))
            for (i in 1..2) drawRect(line, Offset(w * i / 3f, 0f), Size(px, h))
        }
        PageTemplate.DOTTED -> for (i in 1..3) for (j in 1..3) drawCircle(Color(0xFF64748B), 1.25.dp.toPx(), Offset(w * i / 4f, h * j / 4f))
    }
    drawRoundRect(border, cornerRadius = r, style = Stroke(px))
}

/** "Line density 5", a hint, − slider +, and the two end labels. 1–10 in whole steps. */
@Composable
private fun SliderRow(title: String, hint: String, low: String, high: String, value: Int, padding: PaddingValues, onChange: (Int) -> Unit) {
    val c = Oi.colors
    Column(Modifier.fillMaxWidth().padding(padding), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = ui(14.5f, FontWeight.SemiBold), color = c.text)
                Text(hint, style = ui(12f, FontWeight.Normal), color = c.textMuted)
            }
            Box(
                Modifier.height(26.dp).clip(RoundedCornerShape(13.dp)).background(c.field).padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center,
            ) { Text("$value", style = ui(12.5f, FontWeight.SemiBold), color = c.text) }
        }
        StepSlider(
            fraction = (value - 1) / 9f,
            onChange = { onChange((1 + it * 9).roundToInt().coerceIn(1, 10)) },
            onMinus = { onChange((value - 1).coerceAtLeast(1)) },
            onPlus = { onChange((value + 1).coerceAtMost(10)) },
            minusEnabled = value > 1, plusEnabled = value < 10, steps = 8,
            minusLabel = low, plusLabel = high,
        )
        Row {
            Text(low, style = ui(11.5f, FontWeight.Medium), color = c.textFaint, modifier = Modifier.weight(1f))
            Text(high, style = ui(11.5f, FontWeight.Medium), color = c.textFaint)
        }
    }
}

private fun mm(pt: Float) = (pt / 72f * 25.4f).roundToInt()

/**
 * Live preview on the `desk`. Pages are drawn at their relative size (A3 big, A7 small) so the size
 * choice is visible, with a badge naming the size; the canvas shows a patch of its pattern.
 */
@Composable
private fun Preview(style: PageStyle, forCanvas: Boolean, pdfPage: Boolean) {
    val c = Oi.colors
    val shape = RoundedCornerShape(if (forCanvas) 14.dp else 16.dp)
    val outline = c.outline.toArgb()
    Box(
        Modifier.fillMaxWidth().height(if (forCanvas) 162.dp else 222.dp).clip(shape).background(c.desk).border(1.dp, c.outline, shape),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val w: Float
            val h: Float
            val scale: Float
            if (forCanvas) {
                // A 240 × 132 dp patch showing about 510 × 280 pt of canvas.
                scale = 132.dp.toPx() / 280f
                w = 240.dp.toPx() / scale
                h = 280f
            } else {
                w = style.width
                h = style.height
                // An A3 sheet's long side fits the preview (either way round); smaller sizes shrink proportionally.
                scale = (minOf(size.height, size.width) - 16.dp.toPx()) / PaperSize.A3.height
            }
            val left = (size.width - w * scale) / 2
            val top = (size.height - h * scale) / 2
            val radius = (if (forCanvas) 6.dp else 4.dp).toPx()
            drawIntoCanvas { cv ->
                val native = cv.nativeCanvas
                val rect = android.graphics.RectF(left, top, left + w * scale, top + h * scale)
                if (!forCanvas) {
                    native.drawRoundRect(rect, radius, radius, android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                        color = style.paperArgb
                        setShadowLayer(8.dp.toPx(), 0f, 6.dp.toPx(), 0x40000000)
                    })
                }
                native.save()
                native.clipPath(android.graphics.Path().apply { addRoundRect(rect, radius, radius, android.graphics.Path.Direction.CW) })
                native.translate(left, top)
                native.scale(scale, scale)
                native.drawColor(style.paperArgb)
                if (forCanvas) {
                    PagePainter.drawPattern(native, style, android.graphics.RectF(0f, 0f, w, h), scale)
                } else {
                    PagePainter.drawPaper(native, style, pxPerPt = scale)
                }
                native.restore()
                native.drawRoundRect(rect, radius, radius, android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    this.style = android.graphics.Paint.Style.STROKE
                    color = outline
                    strokeWidth = 1.dp.toPx()
                })
            }
        }
        val badge = Modifier.align(Alignment.BottomStart).padding(10.dp).height(26.dp).clip(RoundedCornerShape(13.dp))
        if (forCanvas) {
            Row(
                badge.background(c.primarySoft).padding(start = 8.dp, end = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                SymIcon(Sym.AllInclusive, size = 14.dp, tint = c.onPrimarySoft)
                Text(
                    "Infinite canvas · ${paperColorName(style.paperArgb).removeSuffix(" colour")} · ${style.template.label}",
                    style = ui(11.5f, FontWeight.SemiBold), color = c.onPrimarySoft, maxLines = 1,
                )
            }
        } else {
            val name = when {
                pdfPage -> "PDF page"
                style.hasCustomSize -> "Custom"
                else -> style.size.label
            }
            Box(
                badge.background(c.card).border(1.dp, c.outline, RoundedCornerShape(13.dp)).padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text("$name · ${mm(style.width)} × ${mm(style.height)} mm", style = ui(11.5f, FontWeight.SemiBold), color = c.textMuted, maxLines = 1)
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
