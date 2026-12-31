package io.github.parthkinkar.openink.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextMotion
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.parthkinkar.openink.canvas.InkSurfaceView
import io.github.parthkinkar.openink.canvas.TextFont
import io.github.parthkinkar.openink.canvas.TextMeasure
import io.github.parthkinkar.openink.model.TextElement
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** How new text boxes look, and the box being edited (whole-box styling). */
data class TextStyleChoice(
    /** A TextFont name or one of the user's own fonts. */
    val font: String = TextFont.SANS.name,
    val size: Int = DEFAULT_TEXT_SIZE,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strike: Boolean = false,
    /** LEFT, CENTER, RIGHT or JUSTIFY. */
    val align: String = "LEFT",
    val backgroundArgb: Int? = null,
    val lineSpacing: Float = 1f,
    val wordSpacing: Float = 0f,
    val letterSpacing: Float = 0f,
    /** The text stands on the paper's lines. */
    val snap: Boolean = false,
) {
    fun applyTo(e: TextElement) = e.copy(
        font = font, fontSize = size.toFloat(), bold = bold, italic = italic, underline = underline,
        strike = strike, align = align, backgroundArgb = backgroundArgb,
        lineSpacing = lineSpacing, wordSpacing = wordSpacing, letterSpacing = letterSpacing, snap = snap,
    )

    companion object {
        fun of(e: TextElement) = TextStyleChoice(
            e.font, e.fontSize.roundToInt(), e.bold, e.italic, e.underline, e.strike, e.align, e.backgroundArgb,
            e.lineSpacing, e.wordSpacing, e.letterSpacing, e.snap,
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
    /** A side of the box ([side] -1 left, 1 right) is pulled: it wants to be this many points wide. */
    onWidth: (side: Int, width: Float) -> Unit,
) {
    val e = editing.element
    val density = LocalDensity.current
    val focus = remember { FocusRequester() }
    LaunchedEffect(e.id) { focus.requestFocus() }
    viewportTick.let { } // re-place when the page scrolls or zooms
    val night = surface.showsNight(e.cx, e.cy)
    ownFonts() // drawn again when the box's font arrives
    val shown = surface.pxPerPt
    // Compose puts lines on whole pixels. So that many lines still end up where the page draws them,
    // the text is laid out where a line is a whole number of pixels and then scaled by the small rest.
    val lineHeight = TextMeasure.lineHeight(e)
    val scale = lineHeight?.let { (it * shown).roundToInt().coerceAtLeast(1) / it } ?: shown
    val a = Math.toRadians(e.rotation.toDouble())
    val topX = surface.screenX(e.cx + (e.height / 2 * sin(a)).toFloat())
    val topY = surface.screenY(e.cy - (e.height / 2 * cos(a)).toFloat())
    val style = TextStyle(
        color = Color(e.colorArgb).let { if (e.backgroundArgb == null) it.inkAt(night) else it.onFillAt(night, e.backgroundArgb) },
        fontSize = with(density) { (e.fontSize * scale).toSp() },
        fontFamily = fontFamily(e.font, e.bold, e.italic),
        letterSpacing = if (e.letterSpacing == 0f) TextUnit.Unspecified else e.letterSpacing.em,
        lineHeight = lineHeight?.let { with(density) { (it * scale).toSp() } } ?: TextUnit.Unspecified,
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
        // Letters exactly as wide as on the page (otherwise each is rounded to whole pixels).
        textMotion = if (TextMeasure.plain(e)) null else TextMotion.Animated,
        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Proportional, LineHeightStyle.Trim.None),
    )
    val boxWidth = with(density) { (e.width * scale).toDp() }
    Box(
        Modifier
            .offset { IntOffset((topX - (e.width * scale / 2 + SideHandle.toPx())).roundToInt(), topY.roundToInt()) }
            .width(boxWidth + SideHandle * 2)
            .graphicsLayer {
                rotationZ = e.rotation
                scaleX = shown / scale
                scaleY = shown / scale
                transformOrigin = TransformOrigin(0.5f, 0f)
            },
    ) {
        // Clipped, or Android's handwriting takes the pen up to 40 dp above and below the box too.
        Box(Modifier.padding(horizontal = SideHandle).clipToBounds()) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                textStyle = style,
                visualTransformation = remember(e.wordSpacing, e.letterSpacing) { if (e.wordSpacing == 0f) VisualTransformation.None else WordSpaces((e.letterSpacing + e.wordSpacing).em) },
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier
                    .width(boxWidth)
                    .background(e.backgroundArgb?.let { Color(it).fillAt(night) } ?: Color.Transparent)
                    .border(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.7f))
                    .padding(with(density) { (TextMeasure.PAD * scale).toDp() })
                    .focusRequester(focus),
            )
        }
        if (!e.locked) Box(Modifier.matchParentSize()) {
            SideHandle(-1, e, scale, onWidth, Modifier.align(Alignment.CenterStart))
            SideHandle(1, e, scale, onWidth, Modifier.align(Alignment.CenterEnd))
        }
    }
}

/** Room beside the box being typed in for the handles that change its width. */
private val SideHandle = 24.dp
/** How far a handle reaches into the box: a pen that lands there would otherwise write letters (Android's handwriting). */
private val SideHandleInside = 8.dp

/** The whole side of the box can be pulled; the grip shows its middle. */
@Composable
private fun SideHandle(side: Int, element: TextElement, pxPerPt: Float, onWidth: (Int, Float) -> Unit, modifier: Modifier) {
    val now by rememberUpdatedState(element)
    val change by rememberUpdatedState(onWidth)
    val scale by rememberUpdatedState(pxPerPt)
    Box(
        modifier.width(SideHandle + SideHandleInside).layout { handle, given ->
            // As high as the box, and over its edges if that's too little for a finger.
            val h = maxOf(given.maxHeight, 44.dp.roundToPx())
            val placed = handle.measure(given.copy(minHeight = h, maxHeight = h))
            layout(placed.width, given.maxHeight) { placed.place(0, (given.maxHeight - h) / 2) }
        }.semantics { contentDescription = if (side < 0) "Left side of the text box" else "Right side of the text box" }
            .pointerInput(side) {
                var wanted = 0f
                detectDragGestures(onDragStart = { wanted = now.width }) { e, by ->
                    e.consume()
                    wanted += side * by.x / scale
                    change(side, wanted)
                }
            },
        contentAlignment = if (side < 0) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(
            Modifier.offset(x = (3.5.dp - SideHandleInside) * -side).size(7.dp, 20.dp).background(Color.White, CircleShape)
                .border(1.5.dp, MaterialTheme.colorScheme.primary, CircleShape),
        )
    }
}

/** Shows the spaces between words [spacing] apart. */
private class WordSpaces(private val spacing: TextUnit) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText = TransformedText(
        buildAnnotatedString {
            append(text)
            text.forEachIndexed { i, ch -> if (ch == ' ') addStyle(SpanStyle(letterSpacing = spacing), i, i + 1) }
        },
        OffsetMapping.Identity,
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
    var ownFontsOpen by remember { mutableStateOf(false) }
    val c = Oi.colors
    val own = ownFonts()
    val fontName = fontLabel(style.font, own)

    // Font
    Box {
        BarPill(if (fontName.length > 12 || vertical) fontName.take(if (vertical) 4 else 11).trim() + (if (vertical) "" else "…") else fontName, null, "Font: $fontName", onClick = { fontMenu = true }, trailingSym = Sym.ExpandMore)
        OiMenu(expanded = fontMenu, onDismiss = { fontMenu = false }, width = 220.dp) {
            fontChoices(own).forEach { (key, name) ->
                OiMenuItem(label = name, sym = null, selected = key == style.font, onClick = { onStyle(style.copy(font = key)); fontMenu = false })
            }
            OiMenuDivider()
            OiMenuItem(label = "More fonts…", sym = Sym.Add, onClick = { fontMenu = false; ownFontsOpen = true })
        }
    }
    if (ownFontsOpen) OwnFontsDialog(style.font, onPick = { onStyle(style.copy(font = it)) }, onDismiss = { ownFontsOpen = false })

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
        BarSymChoice(Sym.AddLink, "Link", false) { onLinkToNote() }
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
