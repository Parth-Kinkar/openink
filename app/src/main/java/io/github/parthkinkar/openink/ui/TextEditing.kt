package io.github.parthkinkar.openink.ui

import android.graphics.Typeface
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.FormatAlignLeft
import androidx.compose.material.icons.automirrored.outlined.FormatAlignRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.FormatAlignCenter
import androidx.compose.material.icons.outlined.FormatAlignJustify
import androidx.compose.material.icons.outlined.FormatBold
import androidx.compose.material.icons.outlined.FormatColorFill
import androidx.compose.material.icons.outlined.FormatItalic
import androidx.compose.material.icons.outlined.FormatStrikethrough
import androidx.compose.material.icons.outlined.FormatUnderlined
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.parthkinkar.openink.canvas.InkSurfaceView
import io.github.parthkinkar.openink.canvas.TextFont
import io.github.parthkinkar.openink.canvas.TextMeasure
import io.github.parthkinkar.openink.model.TextElement
import kotlin.math.roundToInt

/** How new text boxes look, and the box being edited (whole-box styling). */
data class TextStyleChoice(
    val font: TextFont = TextFont.SANS,
    val size: Int = DEFAULT_TEXT_SIZE,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strike: Boolean = false,
    /** LEFT, CENTER, RIGHT or JUSTIFY. */
    val align: String = "LEFT",
    val backgroundArgb: Int? = null,
) {
    fun applyTo(e: TextElement) = e.copy(
        font = font.name, fontSize = size.toFloat(), bold = bold, italic = italic, underline = underline,
        strike = strike, align = align, backgroundArgb = backgroundArgb,
    )

    companion object {
        fun of(e: TextElement) = TextStyleChoice(
            TextFont.of(e.font), e.fontSize.roundToInt(), e.bold, e.italic, e.underline, e.strike, e.align, e.backgroundArgb,
        )
    }
}

/** 14 pt: a comfortable body-text size on A4 (between printed 11–12 pt and lined-paper writing). */
const val DEFAULT_TEXT_SIZE = 14
private const val MIN_TEXT_SIZE = 6
private const val MAX_TEXT_SIZE = 96
private val SizePresets = listOf(8, 10, 12, 14, 16, 18, 20, 24, 28, 32, 40, 48, 64, 72)

/** Soft colours behind text (like a highlighter-coloured sticky note), plus white. */
private val TextBackgrounds = listOf(
    Color(0xFFFFF3BF), Color(0xFFD0EBFF), Color(0xFFD3F9D8), Color(0xFFFFDEEB), Color(0xFFE9ECEF), Color(0xFFFFFFFF),
)

fun TextFont.composeFamily(): FontFamily = when (this) {
    TextFont.SANS -> FontFamily.SansSerif
    TextFont.SERIF -> FontFamily.Serif
    TextFont.MONO -> FontFamily.Monospace
    TextFont.SCRIPT -> FontFamily.Cursive
    else -> FontFamily(Typeface.create(family, Typeface.NORMAL))
}

/**
 * A text box being typed into on the page. [element] is in document coordinates (for a new box,
 * not yet on the page). [regionKey] + [original] = an existing box being edited.
 */
data class TextEditing(val element: TextElement, val regionKey: String?, val original: TextElement?)

/**
 * The live text field drawn exactly over the box on the page, at the page's zoom, with the box's
 * font, size, styles, alignment and background. Type with the keyboard or, on Android 14+, write
 * into it with the stylus (Android turns handwriting into text).
 */
@Composable
fun TextEditOverlay(
    surface: InkSurfaceView,
    editing: TextEditing,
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
        color = Color(e.colorArgb).shownAt(night),
        fontSize = with(density) { (e.fontSize * scale).toSp() },
        fontFamily = TextFont.of(e.font).composeFamily(),
        fontWeight = if (e.bold) FontWeight.Bold else FontWeight.Normal,
        fontStyle = if (e.italic) FontStyle.Italic else FontStyle.Normal,
        textDecoration = TextDecoration.combine(listOfNotNull(
            TextDecoration.Underline.takeIf { e.underline }, TextDecoration.LineThrough.takeIf { e.strike },
        )),
        textAlign = when (e.align) {
            "CENTER" -> TextAlign.Center
            "RIGHT" -> TextAlign.Right
            "JUSTIFY" -> TextAlign.Justify
            else -> TextAlign.Left
        },
        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
    )
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        textStyle = style,
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        modifier = Modifier
            .offset { IntOffset(left.roundToInt(), top.roundToInt()) }
            .width(with(density) { (e.width * scale).toDp() })
            .graphicsLayer { rotationZ = e.rotation; transformOrigin = TransformOrigin(0.5f, 0f) }
            .background(e.backgroundArgb?.let { Color(it).shownAt(night) } ?: Color.Transparent)
            .border(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.7f))
            .padding(with(density) { (TextMeasure.PAD * scale).toDp() })
            .focusRequester(focus),
    )
}

/** The text tool's settings: font, size, bold/italic/underline/strikethrough, alignment, colour, background. */
@Composable
internal fun TextOptions(
    style: TextStyleChoice,
    onStyle: (TextStyleChoice) -> Unit,
    colours: @Composable () -> Unit,
    vertical: Boolean,
) {
    var fontMenu by remember { mutableStateOf(false) }
    var sizeMenu by remember { mutableStateOf(false) }
    var backgroundMenu by remember { mutableStateOf(false) }
    var pickingBackground by remember { mutableStateOf(false) }

    // Font
    Box {
        Row(
            Modifier.clip(RoundedCornerShape(16.dp)).clickable { fontMenu = true }.padding(start = 10.dp, end = 2.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(if (vertical) style.font.label.take(4) else style.font.label, fontFamily = style.font.composeFamily(), style = MaterialTheme.typography.labelLarge)
            Icon(Icons.Outlined.ArrowDropDown, null, modifier = Modifier.size(18.dp))
        }
        DropdownMenu(expanded = fontMenu, onDismissRequest = { fontMenu = false }) {
            TextFont.entries.forEach { f ->
                DropdownMenuItem(
                    text = { Text(f.label, fontFamily = f.composeFamily(), color = if (f == style.font) MaterialTheme.colorScheme.primary else Color.Unspecified) },
                    onClick = { onStyle(style.copy(font = f)); fontMenu = false },
                )
            }
        }
    }

    // Size: − [14 ▾] +
    BarButton(onClick = { onStyle(style.copy(size = (style.size - 1).coerceAtLeast(MIN_TEXT_SIZE))) }) {
        Icon(Icons.Outlined.Remove, contentDescription = "Smaller text")
    }
    Box {
        Text(
            "${style.size}",
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { sizeMenu = true }.padding(horizontal = 6.dp, vertical = 6.dp),
        )
        DropdownMenu(expanded = sizeMenu, onDismissRequest = { sizeMenu = false }) {
            SizePresets.forEach { s ->
                DropdownMenuItem(
                    text = { Text("$s pt", color = if (s == style.size) MaterialTheme.colorScheme.primary else Color.Unspecified) },
                    onClick = { onStyle(style.copy(size = s)); sizeMenu = false },
                )
            }
        }
    }
    BarButton(onClick = { onStyle(style.copy(size = (style.size + 1).coerceAtMost(MAX_TEXT_SIZE))) }) {
        Icon(Icons.Outlined.Add, contentDescription = "Larger text")
    }
    BarDivider(vertical)

    ToggleIcon(Icons.Outlined.FormatBold, "Bold", style.bold) { onStyle(style.copy(bold = !style.bold)) }
    ToggleIcon(Icons.Outlined.FormatItalic, "Italic", style.italic) { onStyle(style.copy(italic = !style.italic)) }
    ToggleIcon(Icons.Outlined.FormatUnderlined, "Underline", style.underline) { onStyle(style.copy(underline = !style.underline)) }
    ToggleIcon(Icons.Outlined.FormatStrikethrough, "Strikethrough", style.strike) { onStyle(style.copy(strike = !style.strike)) }
    BarDivider(vertical)

    ToggleIcon(Icons.AutoMirrored.Outlined.FormatAlignLeft, "Align left", style.align == "LEFT") { onStyle(style.copy(align = "LEFT")) }
    ToggleIcon(Icons.Outlined.FormatAlignCenter, "Centre", style.align == "CENTER") { onStyle(style.copy(align = "CENTER")) }
    ToggleIcon(Icons.AutoMirrored.Outlined.FormatAlignRight, "Align right", style.align == "RIGHT") { onStyle(style.copy(align = "RIGHT")) }
    ToggleIcon(Icons.Outlined.FormatAlignJustify, "Justify", style.align == "JUSTIFY") { onStyle(style.copy(align = "JUSTIFY")) }
    BarDivider(vertical)

    colours()
    BarDivider(vertical)

    // Background
    Box {
        BarButton(onClick = { backgroundMenu = true }) {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.FormatColorFill, contentDescription = "Text background")
                style.backgroundArgb?.let { bg ->
                    Box(Modifier.offset(y = 11.dp).size(width = 18.dp, height = 4.dp).background(Color(bg)).border(0.5.dp, MaterialTheme.colorScheme.outline))
                }
            }
        }
        DropdownMenu(expanded = backgroundMenu, onDismissRequest = { backgroundMenu = false }) {
            DropdownMenuItem(
                text = { Text("No background", color = if (style.backgroundArgb == null) MaterialTheme.colorScheme.primary else Color.Unspecified) },
                onClick = { onStyle(style.copy(backgroundArgb = null)); backgroundMenu = false },
            )
            Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextBackgrounds.forEach { c ->
                    Box(
                        Modifier.padding(end = 8.dp).size(30.dp).clip(CircleShape).background(c)
                            .border(if (style.backgroundArgb == c.toArgbInt()) 3.dp else 1.dp,
                                if (style.backgroundArgb == c.toArgbInt()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape)
                            .clickable { onStyle(style.copy(backgroundArgb = c.toArgbInt())); backgroundMenu = false },
                    )
                }
                ColorWheelButton(Color.Unspecified, custom = false, size = 34.dp) { pickingBackground = true; backgroundMenu = false }
            }
        }
    }
    if (pickingBackground) {
        ColorPickerDialog(
            initial = style.backgroundArgb?.let { Color(it) } ?: Color(0xFFFFF3BF),
            title = "Text background",
            onPick = { onStyle(style.copy(backgroundArgb = it.toArgbInt())) },
            onDismiss = { pickingBackground = false },
        )
    }
}

private fun Color.toArgbInt(): Int = android.graphics.Color.argb((alpha * 255).roundToInt(), (red * 255).roundToInt(), (green * 255).roundToInt(), (blue * 255).roundToInt())

@Composable
internal fun ToggleIcon(icon: ImageVector, label: String, on: Boolean, onClick: () -> Unit) {
    BarButton(
        onClick = onClick,
        modifier = if (on) Modifier.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f), CircleShape) else Modifier,
    ) {
        Icon(icon, contentDescription = label, tint = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
    }
}
