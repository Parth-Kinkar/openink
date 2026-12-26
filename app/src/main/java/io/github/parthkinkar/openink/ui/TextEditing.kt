package io.github.parthkinkar.openink.ui

import android.graphics.Typeface
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.unit.sp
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
internal const val MIN_TEXT_SIZE = 6
internal const val MAX_TEXT_SIZE = 96
private val SizePresets = listOf(8, 10, 12, 14, 16, 18, 20, 24, 28, 32, 40, 48, 64, 72)

/** Soft colours behind text (like a highlighter-coloured sticky note), plus white. */
internal val TextBackgrounds = listOf(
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
        color = Color(e.colorArgb).let { if (e.backgroundArgb == null) it.inkAt(night) else it.onFillAt(night, e.backgroundArgb) },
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
            .background(e.backgroundArgb?.let { Color(it).fillAt(night) } ?: Color.Transparent)
            .border(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.7f))
            .padding(with(density) { (TextMeasure.PAD * scale).toDp() })
            .focusRequester(focus),
    )
}

/** The text tool's bar: font, size, bold/italic/underline/strikethrough, alignment, colours, background. */
@Composable
internal fun TextOptions(
    style: TextStyleChoice,
    onStyle: (TextStyleChoice) -> Unit,
    colours: @Composable () -> Unit,
    vertical: Boolean,
    /** Checkbox lines in the box being typed in (null: no box open). */
    onChecklist: (() -> Unit)? = null,
    checklist: Boolean = false,
    /** Link the active text box to a note or page (null hides or disables when no box is open). */
    onLinkToNote: (() -> Unit)? = null,
) {
    var fontMenu by remember { mutableStateOf(false) }
    var sizeMenu by remember { mutableStateOf(false) }
    var backgroundMenu by remember { mutableStateOf(false) }
    var pickingBackground by remember { mutableStateOf(false) }
    val c = Oi.colors

    // Font
    Box {
        BarPill(if (vertical) style.font.label.take(4) else style.font.label, null, "Font: ${style.font.label}", onClick = { fontMenu = true }, trailingSym = Sym.ExpandMore)
        OiMenu(expanded = fontMenu, onDismiss = { fontMenu = false }, width = 200.dp) {
            TextFont.entries.forEach { f ->
                OiMenuItem(label = f.label, sym = null, selected = f == style.font, onClick = { onStyle(style.copy(font = f)); fontMenu = false })
            }
        }
    }

    // Size: − 14 + in one pill; tap the number for preset sizes.
    Row(
        Modifier.height(32.dp).clip(RoundedCornerShape(16.dp)).background(c.field).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.hoverName("Smaller text").size(26.dp).clip(CircleShape).clickable { onStyle(style.copy(size = (style.size - 1).coerceAtLeast(MIN_TEXT_SIZE))) }, contentAlignment = Alignment.Center) {
            SymIcon(Sym.Remove, size = 16.dp, tint = c.textMuted, contentDescription = "Smaller text")
        }
        Box {
            Text(
                "${style.size}",
                style = CardLabelStyle.copy(fontSize = 12.5.sp), color = c.text,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { sizeMenu = true }.padding(horizontal = 6.dp, vertical = 4.dp),
            )
            OiMenu(expanded = sizeMenu, onDismiss = { sizeMenu = false }, width = 140.dp) {
                SizePresets.forEach { s ->
                    OiMenuItem(label = "$s pt", sym = null, selected = s == style.size, onClick = { onStyle(style.copy(size = s)); sizeMenu = false })
                }
            }
        }
        Box(Modifier.hoverName("Larger text").size(26.dp).clip(CircleShape).clickable { onStyle(style.copy(size = (style.size + 1).coerceAtMost(MAX_TEXT_SIZE))) }, contentAlignment = Alignment.Center) {
            SymIcon(Sym.Add, size = 16.dp, tint = c.textMuted, contentDescription = "Larger text")
        }
    }
    BarDivider(vertical)

    BarSymChoice(Sym.FormatBold, "Bold", style.bold) { onStyle(style.copy(bold = !style.bold)) }
    BarSymChoice(Sym.FormatItalic, "Italic", style.italic) { onStyle(style.copy(italic = !style.italic)) }
    BarSymChoice(Sym.FormatUnderlined, "Underline", style.underline) { onStyle(style.copy(underline = !style.underline)) }
    BarSymChoice(Sym.StrikethroughS, "Strikethrough", style.strike) { onStyle(style.copy(strike = !style.strike)) }
    // Alignment: shows the current one; a tap moves to the next (all four are on the ⚙ card).
    val aligns = listOf("LEFT", "CENTER", "RIGHT", "JUSTIFY")
    val alignSym = when (style.align) { "CENTER" -> Sym.FormatAlignCenter; "RIGHT" -> Sym.FormatAlignRight; "JUSTIFY" -> Sym.FormatAlignJustify; else -> Sym.FormatAlignLeft }
    BarSymChoice(alignSym, "Alignment: ${style.align.lowercase()}", false) {
        onStyle(style.copy(align = aligns[(aligns.indexOf(style.align) + 1) % aligns.size]))
    }
    BarSymChoice(Sym.CheckBox, if (onChecklist == null) "Checklist: tap into a text box first" else "Checklist", checklist) { onChecklist?.invoke() }
    if (onLinkToNote != null) {
        BarSymChoice(Sym.AddLink, "Link to note", false) { onLinkToNote() }
    }
    BarDivider(vertical)

    colours()
    BarDivider(vertical)

    // Background
    Box {
        BarChoice("Text background", selected = false, onClick = { backgroundMenu = true }) { tint ->
            Box(contentAlignment = Alignment.Center) {
                SymIcon(Sym.FormatColorFill, size = 18.dp, tint = tint)
                Box(
                    Modifier.offset(y = 10.dp).size(width = 16.dp, height = 3.dp)
                        .background(style.backgroundArgb?.let { Color(it) } ?: Color.Transparent)
                        .border(0.5.dp, c.textFaint),
                )
            }
        }
        OiMenu(expanded = backgroundMenu, onDismiss = { backgroundMenu = false }, width = 300.dp) {
            OiMenuItem(label = "No background", sym = null, selected = style.backgroundArgb == null, onClick = { onStyle(style.copy(backgroundArgb = null)); backgroundMenu = false })
            Row(Modifier.padding(horizontal = 6.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                TextBackgrounds.forEach { b ->
                    ColorDot(b, selected = style.backgroundArgb == b.toArgbInt(), size = 34.dp, dot = 26.dp) { onStyle(style.copy(backgroundArgb = b.toArgbInt())); backgroundMenu = false }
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
    BarChoice(label, on, onClick) { tint -> Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp)) }
}
