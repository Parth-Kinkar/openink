package io.github.parthkinkar.openink.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.FormatAlignLeft
import androidx.compose.material.icons.automirrored.outlined.FormatAlignRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AddCircleOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FormatAlignCenter
import androidx.compose.material.icons.outlined.FormatBold
import androidx.compose.material.icons.outlined.FormatItalic
import androidx.compose.material.icons.outlined.FormatStrikethrough
import androidx.compose.material.icons.outlined.FormatUnderlined
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.VerticalAlignBottom
import androidx.compose.material.icons.outlined.VerticalAlignCenter
import androidx.compose.material.icons.outlined.VerticalAlignTop
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.parthkinkar.openink.canvas.ElementPainter
import io.github.parthkinkar.openink.canvas.InkSurfaceView
import io.github.parthkinkar.openink.canvas.StickyMeasure
import io.github.parthkinkar.openink.model.StickyElement
import kotlin.math.roundToInt

/** Soft paper colours for sticky notes. */
internal val StickyFills = listOf(
    Color(0xFFE6E6E6), // grey
    Color(0xFFFFB3A7), // coral
    Color(0xFFFFD3A8), // peach
    Color(0xFFFFE08A), // yellow
    Color(0xFFBDEBB8), // green
    Color(0xFFB5EFE4), // mint
    Color(0xFFADD8FF), // blue
    Color(0xFFD9C8FF), // lavender
    Color(0xFFFFBCDC), // pink
)

private const val MIN_STICKY_FONT = 8
private const val MAX_STICKY_FONT = 72

/**
 * How new sticky notes look (and the note being typed in). [recentFills] are the three fill
 * colours shown in the tool's bar, most recent first.
 */
data class StickyStyle(
    val fontSize: Int = StickyMeasure.DEFAULT_FONT_SIZE,
    val textArgb: Int = 0xFF1B1B1F.toInt(),
    val fillArgb: Int = 0xFFFFE08A.toInt(),
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strike: Boolean = false,
    /** LEFT, CENTER or RIGHT. */
    val align: String = "LEFT",
    /** TOP, CENTER or BOTTOM. */
    val valign: String = "TOP",
    val recentFills: List<Int> = listOf(0xFFFFE08A.toInt(), 0xFFADD8FF.toInt(), 0xFFFFBCDC.toInt()),
) {
    fun applyTo(e: StickyElement) = e.copy(
        fontSize = fontSize.toFloat(), textArgb = textArgb, fillArgb = fillArgb, bold = bold, italic = italic,
        underline = underline, strike = strike, align = align, valign = valign,
    )

    /** A new fill colour, also moved to the front of the bar's three. */
    fun withFill(argb: Int) = copy(fillArgb = argb, recentFills = (listOf(argb) + recentFills.filter { it != argb }).take(3))

    /** The style of an existing note (the bar's recent colours stay). */
    fun from(e: StickyElement) = copy(
        fontSize = e.fontSize.roundToInt(), textArgb = e.textArgb, fillArgb = e.fillArgb, bold = e.bold, italic = e.italic,
        underline = e.underline, strike = e.strike, align = e.align, valign = e.valign,
    )
}

/** A sticky note being typed in, in document coordinates; [regionKey] + [original] = an existing note. */
data class StickyEditing(val element: StickyElement, val regionKey: String?, val original: StickyElement?)

/** The live text field over the note on the page, at the page's zoom; the note grows with its text. */
@Composable
fun StickyEditOverlay(
    surface: InkSurfaceView,
    editing: StickyEditing,
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    viewportTick: Int,
) {
    val e = editing.element
    val density = LocalDensity.current
    val focus = remember { FocusRequester() }
    LaunchedEffect(e.id) { focus.requestFocus() }
    viewportTick.let { } // re-place when the page scrolls or zooms
    val night = surface.showsNight(e.cx, e.cy)
    val scale = surface.pxPerPt
    val left = surface.screenX(e.cx - e.width / 2)
    val top = surface.screenY(e.cy - e.height / 2)
    val style = TextStyle(
        color = Color(e.textArgb).shownAt(night),
        fontSize = with(density) { (e.fontSize * scale).toSp() },
        fontWeight = if (e.bold) FontWeight.Bold else FontWeight.Normal,
        fontStyle = if (e.italic) FontStyle.Italic else FontStyle.Normal,
        textDecoration = TextDecoration.combine(listOfNotNull(
            TextDecoration.Underline.takeIf { e.underline }, TextDecoration.LineThrough.takeIf { e.strike },
        )),
        textAlign = when (e.align) {
            "CENTER" -> TextAlign.Center
            "RIGHT" -> TextAlign.Right
            else -> TextAlign.Left
        },
        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
    )
    Box(
        Modifier
            .offset { IntOffset(left.roundToInt(), top.roundToInt()) }
            .width(with(density) { (e.width * scale).toDp() })
            .heightIn(min = with(density) { (e.baseHeight * scale).toDp() })
            .graphicsLayer { rotationZ = e.rotation; transformOrigin = TransformOrigin(0.5f, 0f) }
            .background(Color(e.fillArgb).shownAt(night))
            .border(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.7f))
            .padding(with(density) { (StickyMeasure.pad(e) * scale).toDp() }),
        contentAlignment = when (e.valign) {
            "CENTER" -> Alignment.CenterStart
            "BOTTOM" -> Alignment.BottomStart
            else -> Alignment.TopStart
        },
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            textStyle = style,
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
        )
    }
}

/** The sticky tool's bar: recent fills, more colours, text colour, size, styles, alignment. */
@Composable
internal fun StickyOptions(style: StickyStyle, onStyle: (StickyStyle) -> Unit, vertical: Boolean, onOpenCard: () -> Unit) {
    var textColourMenu by remember { mutableStateOf(false) }
    var pickingText by remember { mutableStateOf(false) }

    style.recentFills.forEach { c -> ColorDot(Color(c), selected = c == style.fillArgb) { onStyle(style.withFill(c)) } }
    BarButton(onClick = onOpenCard) { Icon(Icons.Outlined.AddCircleOutline, contentDescription = "More colours and settings") }
    Box {
        BarButton(onClick = { textColourMenu = true }) {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.Edit, contentDescription = "Text colour")
                Box(Modifier.offset(y = 11.dp).size(width = 18.dp, height = 3.dp).background(Color(style.textArgb)))
            }
        }
        DropdownMenu(expanded = textColourMenu, onDismissRequest = { textColourMenu = false }) {
            Text("Text colour", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                StickyTextColours.forEach { c ->
                    ColorDot(c, selected = c.toArgb() == style.textArgb, size = 30.dp) { onStyle(style.copy(textArgb = c.toArgb())); textColourMenu = false }
                }
                ColorWheelButton(Color(style.textArgb), custom = StickyTextColours.none { it.toArgb() == style.textArgb }, size = 30.dp) {
                    pickingText = true; textColourMenu = false
                }
            }
        }
    }
    BarDivider(vertical)
    Text(
        "${style.fontSize}",
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onOpenCard).padding(horizontal = 8.dp, vertical = 6.dp),
    )
    ToggleIcon(Icons.Outlined.FormatBold, "Bold", style.bold) { onStyle(style.copy(bold = !style.bold)) }
    ToggleIcon(Icons.Outlined.FormatItalic, "Italic", style.italic) { onStyle(style.copy(italic = !style.italic)) }
    ToggleIcon(Icons.Outlined.FormatUnderlined, "Underline", style.underline) { onStyle(style.copy(underline = !style.underline)) }
    ToggleIcon(Icons.Outlined.FormatStrikethrough, "Strikethrough", style.strike) { onStyle(style.copy(strike = !style.strike)) }
    // Alignment buttons show the current choice; a tap moves to the next one.
    BarButton(onClick = { onStyle(style.copy(align = next(Aligns, style.align))) }) {
        Icon(alignIcon(style.align), contentDescription = "Horizontal alignment: ${style.align.lowercase()}")
    }
    BarButton(onClick = { onStyle(style.copy(valign = next(VAligns, style.valign))) }) {
        Icon(valignIcon(style.valign), contentDescription = "Vertical alignment: ${style.valign.lowercase()}")
    }
    if (pickingText) {
        ColorPickerDialog(Color(style.textArgb), onPick = { onStyle(style.copy(textArgb = it.toArgb())) }, onDismiss = { pickingText = false }, title = "Text colour")
    }
}

/** Dark text by default; a few ink colours. */
private val StickyTextColours = listOf(
    Color(0xFF1B1B1F), Color(0xFF3B5BDB), Color(0xFFE03131), Color(0xFF2F9E44), Color(0xFF9C36B5), Color(0xFFFFFFFF),
)

private val Aligns = listOf("LEFT", "CENTER", "RIGHT")
private val VAligns = listOf("TOP", "CENTER", "BOTTOM")
private fun next(list: List<String>, current: String) = list[(list.indexOf(current) + 1) % list.size]

private fun alignIcon(a: String): ImageVector = when (a) {
    "CENTER" -> Icons.Outlined.FormatAlignCenter
    "RIGHT" -> Icons.AutoMirrored.Outlined.FormatAlignRight
    else -> Icons.AutoMirrored.Outlined.FormatAlignLeft
}

private fun valignIcon(a: String): ImageVector = when (a) {
    "CENTER" -> Icons.Outlined.VerticalAlignCenter
    "BOTTOM" -> Icons.Outlined.VerticalAlignBottom
    else -> Icons.Outlined.VerticalAlignTop
}

/** The sticky note's settings card: preview, font size, style, alignments, fill and text colour. */
@Composable
internal fun StickySettingsContent(style: StickyStyle, onStyle: (StickyStyle) -> Unit) {
    var pickingFill by remember { mutableStateOf(false) }
    var pickingText by remember { mutableStateOf(false) }

    StickyPreview(style)
    Spacer(Modifier.height(14.dp))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("Font size", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        Box(
            Modifier.clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest)
                .padding(horizontal = 14.dp, vertical = 6.dp),
        ) { Text("${style.fontSize}", style = MaterialTheme.typography.labelLarge) }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        BarButton(onClick = { onStyle(style.copy(fontSize = (style.fontSize - 1).coerceAtLeast(MIN_STICKY_FONT))) }) {
            Icon(Icons.Outlined.Remove, contentDescription = "Smaller text")
        }
        Slider(
            value = style.fontSize.toFloat(),
            onValueChange = { onStyle(style.copy(fontSize = it.roundToInt())) },
            valueRange = MIN_STICKY_FONT.toFloat()..MAX_STICKY_FONT.toFloat(),
            modifier = Modifier.weight(1f),
        )
        BarButton(onClick = { onStyle(style.copy(fontSize = (style.fontSize + 1).coerceAtMost(MAX_STICKY_FONT))) }) {
            Icon(Icons.Outlined.Add, contentDescription = "Larger text")
        }
    }
    HorizontalDivider(Modifier.padding(vertical = 10.dp))
    SettingRow("Style") {
        Segmented(
            listOf(
                Triple(Icons.Outlined.FormatBold, "Bold", style.bold),
                Triple(Icons.Outlined.FormatItalic, "Italic", style.italic),
                Triple(Icons.Outlined.FormatUnderlined, "Underline", style.underline),
                Triple(Icons.Outlined.FormatStrikethrough, "Strikethrough", style.strike),
            ),
        ) { i ->
            onStyle(
                when (i) {
                    0 -> style.copy(bold = !style.bold)
                    1 -> style.copy(italic = !style.italic)
                    2 -> style.copy(underline = !style.underline)
                    else -> style.copy(strike = !style.strike)
                },
            )
        }
    }
    SettingRow("Horizontal alignment") {
        Segmented(Aligns.map { Triple(alignIcon(it), "Align ${it.lowercase()}", style.align == it) }) { onStyle(style.copy(align = Aligns[it])) }
    }
    SettingRow("Vertical alignment") {
        Segmented(VAligns.map { Triple(valignIcon(it), "Align ${it.lowercase()}", style.valign == it) }) { onStyle(style.copy(valign = VAligns[it])) }
    }
    Spacer(Modifier.height(6.dp))
    Text("Fill colour", style = MaterialTheme.typography.titleSmall)
    Spacer(Modifier.height(10.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        StickyFills.forEach { c -> ColorDot(c, selected = c.toArgb() == style.fillArgb, size = 30.dp) { onStyle(style.withFill(c.toArgb())) } }
        ColorWheelButton(Color(style.fillArgb), custom = StickyFills.none { it.toArgb() == style.fillArgb }, size = 30.dp) { pickingFill = true }
    }
    Spacer(Modifier.height(14.dp))
    Text("Text colour", style = MaterialTheme.typography.titleSmall)
    Spacer(Modifier.height(10.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        StickyTextColours.forEach { c -> ColorDot(c, selected = c.toArgb() == style.textArgb, size = 30.dp) { onStyle(style.copy(textArgb = c.toArgb())) } }
        ColorWheelButton(Color(style.textArgb), custom = StickyTextColours.none { it.toArgb() == style.textArgb }, size = 30.dp) { pickingText = true }
    }
    Spacer(Modifier.height(6.dp))
    if (pickingFill) {
        ColorPickerDialog(Color(style.fillArgb), onPick = { onStyle(style.withFill(it.toArgb())) }, onDismiss = { pickingFill = false }, title = "Note colour")
    }
    if (pickingText) {
        ColorPickerDialog(Color(style.textArgb), onPick = { onStyle(style.copy(textArgb = it.toArgb())) }, onDismiss = { pickingText = false }, title = "Text colour")
    }
}

/** A note drawn exactly as on the page, with "Note" in the chosen style. */
@Composable
private fun StickyPreview(style: StickyStyle) {
    val grid = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
    Canvas(
        Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLowest),
    ) {
        val step = 28.dp.toPx()
        var y = step / 2
        while (y < size.height) {
            var x = step / 2
            while (x < size.width) { drawCircle(grid, radius = 1.dp.toPx(), center = androidx.compose.ui.geometry.Offset(x, y)); x += step }
            y += step
        }
        val side = 120.dp.toPx()
        // A preview note of the default size; its text scales with it like on the page.
        val note = style.applyTo(
            StickyElement("preview", 0f, 0f, StickyMeasure.DEFAULT_SIZE, StickyMeasure.DEFAULT_SIZE, 0f, "Note", 0f, 0, 0),
        )
        drawIntoCanvas { c ->
            val canvas = c.nativeCanvas
            canvas.save()
            canvas.translate(size.width / 2, size.height / 2)
            val s = side / StickyMeasure.DEFAULT_SIZE
            canvas.scale(s, s)
            ElementPainter.draw(canvas, note, null)
            canvas.restore()
        }
    }
}

@Composable
private fun SettingRow(label: String, content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        content()
    }
}

/** A row of joined icon buttons (selected ones filled), like a segmented button. */
@Composable
private fun Segmented(items: List<Triple<ImageVector, String, Boolean>>, onClick: (Int) -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    val outline = MaterialTheme.colorScheme.outline
    Row(Modifier.height(44.dp).clip(shape).border(1.dp, outline, shape)) {
        items.forEachIndexed { i, (icon, label, on) ->
            if (i > 0) VerticalDivider(color = outline)
            Box(
                Modifier.width(46.dp).fillMaxHeight()
                    .background(if (on) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                    .clickable { onClick(i) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = label, tint = if (on) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}
