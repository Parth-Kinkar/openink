package io.github.parthkinkar.openink.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.parthkinkar.openink.canvas.MAX_SHAPE_PINS
import io.github.parthkinkar.openink.canvas.ShapeColours
import io.github.parthkinkar.openink.canvas.ShapeLooks
import io.github.parthkinkar.openink.canvas.ShapeMemory
import io.github.parthkinkar.openink.canvas.ShapePages
import io.github.parthkinkar.openink.canvas.togglePin
import io.github.parthkinkar.openink.canvas.EraserMode
import io.github.parthkinkar.openink.canvas.EraserSize
import io.github.parthkinkar.openink.canvas.LineStyle
import io.github.parthkinkar.openink.canvas.FavouritePen
import io.github.parthkinkar.openink.canvas.PenType
import io.github.parthkinkar.openink.canvas.SelectMode
import io.github.parthkinkar.openink.canvas.TextFont
import io.github.parthkinkar.openink.canvas.WidthKind
import io.github.parthkinkar.openink.canvas.WidthPresets
import io.github.parthkinkar.openink.model.ShapeKind
import io.github.parthkinkar.openink.canvas.ShapeOutlines
import io.github.parthkinkar.openink.model.TargetFilter
import io.github.parthkinkar.openink.storage.ClipEntry
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * The 2.0 tool settings cards (design file, page "Editor", frames "Overlay / Card · …"): the
 * shared pieces every card is built from, then the cards of pen, highlighter, eraser, lasso,
 * shapes, text and image. The frame (header, placement beside the ⚙) is [ToolSettingsPopup].
 */

// ---- Shared pieces ------------------------------------------------------------------------------

internal val CardLabelStyle = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
private val CardRowStyle = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.Medium, fontSize = 13.5.sp)
private val CardHintStyle = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.Normal, fontSize = 11.5.sp)
internal val SmallStyle = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.Medium, fontSize = 12.sp)
internal val SmallStrong = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)

@Composable
internal fun CardLabel(text: String, modifier: Modifier = Modifier) {
    Text(text, style = CardLabelStyle, color = Oi.colors.text, modifier = modifier)
}

/** Small grey text at the bottom of a card. */
@Composable
internal fun CardHint(text: String) {
    Text(text, style = CardHintStyle.copy(fontSize = 12.sp), color = Oi.colors.textMuted)
}

@Composable
internal fun CardDivider() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(Oi.colors.outline))
}

/** The value at the end of a label row ("1.35 pt"). */
@Composable
internal fun ValuePill(text: String) {
    Box(
        Modifier.height(26.dp).clip(RoundedCornerShape(13.dp)).background(Oi.colors.field).padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = SmallStrong, color = Oi.colors.text) }
}

@Composable
internal fun LabelValueRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        CardLabel(label, Modifier.weight(1f))
        ValuePill(value)
    }
}

/** A label on the left, a control on the right. */
@Composable
internal fun SettingRow(label: String, strong: Boolean = true, content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = if (strong) CardLabelStyle else CardRowStyle, color = Oi.colors.text, modifier = Modifier.weight(1f))
        content()
    }
}

/**
 * The 2.0 slider: a 4-dp `field` track, the part up to the value in `primary`, a 16-dp thumb.
 * [fraction] is 0–1; [steps] snaps it to that many steps between the ends (0 = smooth).
 */
@Composable
internal fun OiSlider(
    fraction: Float,
    onChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    steps: Int = 0,
    onDone: () -> Unit = {},
    activeColor: Color = Oi.colors.primary,
    /** Drawn on the track, under the knob: gets the track's left end, its width and its middle height. */
    marks: (androidx.compose.ui.graphics.drawscope.DrawScope.(left: Float, width: Float, y: Float) -> Unit)? = null,
) {
    val c = Oi.colors
    val change by rememberUpdatedState(onChange)
    val done by rememberUpdatedState(onDone)
    fun snap(f: Float): Float {
        val v = f.coerceIn(0f, 1f)
        return if (steps > 0) (v * (steps + 1)).roundToInt() / (steps + 1f) else v
    }
    Canvas(
        modifier
            .height(28.dp)
            .pointerInput(steps) {
                detectTapGestures { change(snap((it.x - 8.dp.toPx()) / (size.width - 16.dp.toPx()))); done() }
            }
            .pointerInput(steps) {
                detectDragGestures(onDragEnd = { done() }, onDragCancel = { done() }) { p, _ ->
                    change(snap((p.position.x - 8.dp.toPx()) / (size.width - 16.dp.toPx())))
                }
            },
    ) {
        val r = 8.dp.toPx()
        val y = size.height / 2
        val w = size.width - 2 * r
        val x = r + w * fraction.coerceIn(0f, 1f)
        val h = 4.dp.toPx()
        drawRoundRect(c.field, Offset(0f, y - h / 2), Size(size.width, h), CornerRadius(h / 2))
        drawRoundRect(activeColor, Offset(0f, y - h / 2), Size(x, h), CornerRadius(h / 2))
        marks?.invoke(this, r, w, y)
        drawCircle(c.card, r + 2.dp.toPx(), Offset(x, y))
        drawCircle(activeColor, r, Offset(x, y))
    }
}

/** A round `field` button with a small icon (− and + beside sliders, steppers). */
@Composable
internal fun SmallRoundButton(sym: String, label: String, enabled: Boolean = true, size: Dp = 30.dp, onClick: () -> Unit) {
    Box(
        Modifier.hoverName(label).size(size).clip(CircleShape).background(Oi.colors.field).clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { SymIcon(sym, size = 16.dp, tint = if (enabled) Oi.colors.textMuted else Oi.colors.textFaint, contentDescription = label) }
}

/** − slider +, as under "Thickness". */
@Composable
internal fun StepSlider(
    fraction: Float, onChange: (Float) -> Unit,
    onMinus: () -> Unit, onPlus: () -> Unit,
    minusEnabled: Boolean = true, plusEnabled: Boolean = true, steps: Int = 0,
    minusLabel: String = "Less", plusLabel: String = "More",
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SmallRoundButton(Sym.Remove, minusLabel, minusEnabled, onClick = onMinus)
        OiSlider(fraction, onChange, Modifier.weight(1f), steps)
        SmallRoundButton(Sym.Add, plusLabel, plusEnabled, onClick = onPlus)
    }
}

/** A tile that is `field` normally and `primarySoft` with a `primary` ring when picked. */
@Composable
internal fun CardTile(
    selected: Boolean, modifier: Modifier = Modifier, height: Dp = 56.dp, radius: Dp = 14.dp, enabled: Boolean = true,
    onClick: () -> Unit, content: @Composable ColumnScope.() -> Unit,
) {
    val c = Oi.colors
    val shape = RoundedCornerShape(radius)
    Column(
        modifier
            .height(height)
            .clip(shape)
            .background(if (selected) c.primarySoft else c.field)
            .then(if (selected) Modifier.border(1.5.dp, c.primary, shape) else Modifier)
            .clickable(enabled = enabled, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        content = content,
    )
}

/** Mode tile: a title and a short line under it ("Partial / Rub out parts"). */
@Composable
internal fun TitleTile(title: String, subtitle: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = Oi.colors
    CardTile(selected, modifier, onClick = onClick) {
        Text(title, style = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.SemiBold, fontSize = 13.sp), color = if (selected) c.onPrimarySoft else c.text)
        Spacer(Modifier.height(2.dp))
        Text(subtitle, style = TextStyle(fontFamily = InterFamily, fontSize = 11.sp), color = if (selected) c.onPrimarySoft else c.textMuted)
    }
}

/** Tile with a drawn icon over a label (shape kinds, eraser sizes, ruler kinds, laser modes). */
@Composable
internal fun IconTile(label: String, selected: Boolean, modifier: Modifier, height: Dp = 54.dp, onClick: () -> Unit, icon: @Composable (Color) -> Unit) {
    val c = Oi.colors
    val tint = if (selected) c.onPrimarySoft else c.textMuted
    CardTile(selected, modifier, height = height, radius = 12.dp, onClick = onClick) {
        Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) { icon(tint) }
        Spacer(Modifier.height(5.dp))
        Text(label, style = if (selected) SmallStrong else SmallStyle, color = if (selected) c.onPrimarySoft else c.textMuted, maxLines = 1)
    }
}

/** Three width presets as tiles ("0.8 pt  1.35 pt  2.2 pt"). */
@Composable
internal fun PresetRow(labels: List<String>, selected: Int, onPick: (Int) -> Unit) {
    val c = Oi.colors
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        labels.forEachIndexed { i, l ->
            val on = i == selected
            val shape = RoundedCornerShape(12.dp)
            Box(
                Modifier.weight(1f).height(32.dp).clip(shape).background(if (on) c.primarySoft else c.field)
                    .then(if (on) Modifier.border(1.dp, c.primary, shape) else Modifier)
                    .clickable { onPick(i) },
                contentAlignment = Alignment.Center,
            ) { Text(l, style = if (on) SmallStrong else SmallStyle, color = if (on) c.onPrimarySoft else c.textMuted) }
        }
    }
}

/** The 2.0 switch: 44 × 26, `primary` with a dark knob when on, `field` with a grey knob when off. */
@Composable
internal fun OiSwitch(on: Boolean, onChange: (Boolean) -> Unit) {
    val c = Oi.colors
    Box(
        Modifier.size(44.dp, 26.dp).clip(RoundedCornerShape(13.dp)).background(if (on) c.primary else c.card)
            .then(if (on) Modifier else Modifier.border(1.dp, c.outline, RoundedCornerShape(13.dp)))
            .clickable { onChange(!on) }.padding(3.dp),
        contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart,
    ) { Box(Modifier.size(20.dp).background(if (on) c.onPrimary else c.textMuted, CircleShape)) }
}

/** A switch with a title and an optional line of explanation. */
@Composable
internal fun SwitchRow(title: String, subtitle: String? = null, strong: Boolean = false, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = if (strong) CardLabelStyle else CardRowStyle, color = Oi.colors.text)
            if (subtitle != null) {
                Spacer(Modifier.height(2.dp))
                Text(subtitle, style = CardHintStyle, color = Oi.colors.textMuted)
            }
        }
        OiSwitch(on, onChange)
    }
}

/** Joined choices in one `field` box, the picked ones `primarySoft` (style, alignment). */
@Composable
internal fun IconSegmented(items: List<Triple<String, String, Boolean>>, onClick: (Int) -> Unit) {
    val c = Oi.colors
    Row(
        Modifier.height(38.dp).clip(RoundedCornerShape(12.dp)).background(c.field).padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        items.forEachIndexed { i, (sym, label, on) ->
            Box(
                Modifier.hoverName(label).width(34.dp).fillMaxHeight().clip(RoundedCornerShape(9.dp)).background(if (on) c.primarySoft else Color.Transparent).clickable { onClick(i) },
                contentAlignment = Alignment.Center,
            ) { SymIcon(sym, size = 18.dp, tint = if (on) c.onPrimarySoft else c.textMuted, contentDescription = label) }
        }
    }
}

/** Joined text choices in one `field` pill, one picked ("Metric | Imperial"). */
@Composable
internal fun TextSegmented(labels: List<String>, selected: Int, onPick: (Int) -> Unit) =
    TextSegmented(labels, selected, 12.dp, 12.5.sp, singleLine = false, onPick = onPick)

@Composable
internal fun TextSegmented(
    labels: List<String>, selected: Int,
    horizontalPadding: Dp, fontSize: TextUnit,
    singleLine: Boolean = false,
    onPick: (Int) -> Unit,
) {
    val c = Oi.colors
    Row(
        Modifier.height(36.dp).clip(RoundedCornerShape(18.dp)).background(c.field).padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        labels.forEachIndexed { i, l ->
            val on = i == selected
            Box(
                Modifier.fillMaxHeight().clip(RoundedCornerShape(15.dp)).background(if (on) c.primarySoft else Color.Transparent)
                    .clickable { onPick(i) }.padding(horizontal = horizontalPadding),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    l,
                    style = if (on) SmallStrong.copy(fontSize = fontSize) else SmallStyle.copy(fontSize = fontSize),
                    color = if (on) c.onPrimarySoft else c.textMuted,
                    maxLines = if (singleLine) 1 else Int.MAX_VALUE,
                    softWrap = !singleLine,
                )
            }
        }
    }
}

/**
 * A row of colour dots spread across the card, then the colour wheel. With [edit], the colours are
 * that palette as the user edited it, and a pencil after the wheel edits it in place.
 */
@Composable
internal fun CardColours(
    colours: List<Color>, current: Color?, night: Boolean = false,
    onPick: (Color) -> Unit, onWheel: () -> Unit,
    leading: (@Composable () -> Unit)? = null,
    edit: PaletteId? = null,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        leading?.invoke()
        if (edit != null) {
            val state = rememberPaletteEdit(edit)
            val list = LocalPalettes.current.colors(edit)
            PaletteItems(state, current, onPick, size = 28.dp, dot = 24.dp, night = night) {
                ColorWheelButton((current ?: Color.Unspecified).inkAt(night), custom = current != null && current !in list, size = 28.dp, ring = 24.dp) { onWheel() }
            }
        } else {
            colours.forEach { c -> ColorDot(c.inkAt(night), selected = c == current, size = 28.dp, dot = 24.dp) { onPick(c) } }
            ColorWheelButton((current ?: Color.Unspecified).inkAt(night), custom = current != null && current !in colours, size = 28.dp, ring = 24.dp) { onWheel() }
        }
    }
}

/**
 * A colour in a card with how opaque it is: the palette's swatches, the full picker behind the wheel,
 * and a bar for the opacity. [none] also offers no colour at all. [onPick] is called while sliding too.
 */
@Composable
internal fun CardColourBlock(label: String, current: Color?, palette: PaletteId, night: Boolean = false, none: Boolean = false, onPick: (Color?) -> Unit) {
    var wheel by remember { mutableStateOf(false) }
    CardLabel(label)
    CardColours(
        LocalPalettes.current.colors(palette), current?.copy(alpha = 1f), night,
        onPick = { onPick(Color(ColorValues.fadedLike(it.toArgb(), current?.toArgb()))) }, onWheel = { wheel = true }, edit = palette,
        leading = if (none) { { NoColourDot(selected = current == null, size = 28.dp) { onPick(null) } } } else null,
    )
    if (current != null) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        val percent = ColorValues.percent(current.toArgb())
        Text("Opacity", style = SmallStyle, color = Oi.colors.textMuted)
        OpacityBar(percent, current.inkAt(night), Modifier.weight(1f).height(26.dp)) { onPick(Color(ColorValues.faded(current.toArgb(), it))) }
        ValuePill("$percent%")
    }
    if (wheel) ColorPickerDialog(
        (current ?: LocalPalettes.current.colors(palette).first()).inkAt(night), onPick = { onPick(it.pickedAt(night)) }, onDismiss = { wheel = false },
        title = label, opacity = true,
    )
}

/** The dark rounded box at the top of a card that shows what the tool will make. */
@Composable
internal fun PreviewWell(height: Dp = 108.dp, content: @Composable BoxScope.() -> Unit) {
    val c = Oi.colors
    val shape = RoundedCornerShape(16.dp)
    Box(
        Modifier.fillMaxWidth().height(height).clip(shape).background(c.bg).border(1.dp, c.outline, shape),
        contentAlignment = Alignment.Center,
        content = content,
    )
}

enum class CardButtonKind { Primary, Secondary, Danger, Link }

/** Full-width card button: filled `primary`, `field`, red text on `field`, or a text link. */
@Composable
internal fun CardButton(label: String, sym: String?, kind: CardButtonKind, enabled: Boolean = true, onClick: () -> Unit) {
    val c = Oi.colors
    val (bg, fg) = when (kind) {
        CardButtonKind.Primary -> c.primary to c.onPrimary
        CardButtonKind.Secondary -> c.field to c.text
        CardButtonKind.Danger -> c.field to c.danger
        CardButtonKind.Link -> Color.Transparent to c.primary
    }
    val h = if (kind == CardButtonKind.Primary) 44.dp else 40.dp
    Row(
        Modifier.fillMaxWidth().height(h).clip(RoundedCornerShape(if (kind == CardButtonKind.Primary) 22.dp else 14.dp))
            .background(bg).clickable(enabled = enabled, onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val tint = if (enabled) fg else c.textFaint
        if (sym != null) { SymIcon(sym, size = 18.dp, tint = tint); Spacer(Modifier.width(8.dp)) }
        Text(label, style = CardLabelStyle, color = tint)
    }
}

/** Ink too close to the preview's background (black ink in the dark UI) is shown in [fallback]. */
internal fun Color.visibleOn(background: Color, fallback: Color): Color =
    if (kotlin.math.abs(luminance() - background.luminance()) < 0.08f) fallback else this

/** Width as shown: "1.35", "2.4", "11" (up to two decimals, no trailing zeros). */
internal fun formatPt(width: Float) = String.format(Locale.US, "%.2f", width).trimEnd('0').trimEnd('.')

/** The thickness block shared by pen, highlighter and shapes: label + value, − slider +, presets. */
@Composable
internal fun WidthBlock(label: String, kind: WidthKind, presets: WidthPresets, showPresets: Boolean, onChange: (WidthPresets) -> Unit) {
    val width = presets.current
    val range = kind.max - kind.min
    // Quadratic, like the bar's slider: fine widths get most of its length.
    val position = sqrt(((width - kind.min) / range).coerceIn(0f, 1f))
    fun snap(v: Float) = ((v / kind.step).roundToInt() * kind.step).coerceIn(kind.min, kind.max)
    fun down() = ((ceil(width / kind.step - 0.01f) - 1) * kind.step).coerceIn(kind.min, kind.max)
    fun up() = ((floor(width / kind.step + 0.01f) + 1) * kind.step).coerceIn(kind.min, kind.max)
    LabelValueRow(label, "${formatPt(width)} pt")
    StepSlider(
        position, { onChange(presets.withCurrent(snap(kind.min + range * it * it))) },
        onMinus = { onChange(presets.withCurrent(down())) }, onPlus = { onChange(presets.withCurrent(up())) },
        minusEnabled = width > kind.min, plusEnabled = width < kind.max, minusLabel = "Thinner", plusLabel = "Thicker",
    )
    if (showPresets) PresetRow(presets.values.map { "${formatPt(it)} pt" }, presets.shown) { onChange(presets.pick(it)) }
}

// ---- Pen ----------------------------------------------------------------------------------------

@Composable
internal fun PenCardContent(
    pen: FavouritePen, onNibAngle: (Int) -> Unit, onPressure: (Int) -> Unit,
    color: Color, night: Boolean, palette: List<Color>, paletteId: PaletteId, onColor: (Color) -> Unit,
    presets: WidthPresets, onWidths: (WidthPresets) -> Unit,
    lineStyle: LineStyle, onLineStyle: (LineStyle) -> Unit,
    scribble: Boolean, onScribble: (Boolean) -> Unit,
    hold: Boolean, onHold: (Boolean) -> Unit,
    smoothing: Int, onSmoothing: (Int) -> Unit,
) {
    var wheel by remember { mutableStateOf(false) }
    WidthBlock("Thickness", pen.type.kind, presets, showPresets = true, onChange = onWidths)
    CardDivider()
    if (pen.type == PenType.CALLIGRAPHY) {
        NibAngleBlock(pen.nibAngle, onNibAngle)
        CardDivider()
    }
    PressureBlock(pen.type, pen.pressure, onPressure)
    CardDivider()
    if (pen.type == PenType.BALLPOINT) {
        LineStyleTiles("Line style", lineStyle, onLineStyle)
    }
    // Its own value while sliding, so the thumb follows the finger (saving takes a moment).
    var level by remember { mutableStateOf(smoothing) }
    val setLevel = { v: Int -> if (v != level) { level = v; onSmoothing(v) } }
    CardLabel(if (level == 0) "Steady lines · off" else "Steady lines · $level")
    StepSlider(
        level / 10f, { setLevel((it * 10).roundToInt()) }, { setLevel((level - 1).coerceAtLeast(0)) }, { setLevel((level + 1).coerceAtMost(10)) },
        minusEnabled = level > 0, plusEnabled = level < 10, steps = 9, minusLabel = "Less steady", plusLabel = "Steadier",
    )
    CardHint("Evens out small shakes. The ink trails a little behind the pen.")
    SwitchRow("Scribble to erase", "Scratch back and forth over ink to erase", on = scribble, onChange = onScribble)
    SwitchRow("Hold to draw shapes", "Keep the pen still at the end of a line, circle, box, triangle, hexagon or arrow", on = hold, onChange = onHold)
    CardLabel("Colour")
    CardColours(palette, color, night, onPick = onColor, onWheel = { wheel = true }, edit = paletteId)
    if (wheel) ColorPickerDialog(initial = color.inkAt(night), onPick = { onColor(it.pickedAt(night)) }, onDismiss = { wheel = false })
}

// ---- Highlighter --------------------------------------------------------------------------------

@Composable
internal fun HighlighterCardContent(
    color: Color, night: Boolean, palette: List<Color>, paletteId: PaletteId, onColor: (Color) -> Unit,
    presets: WidthPresets, onWidths: (WidthPresets) -> Unit,
    straight: Boolean, onStraight: (Boolean) -> Unit,
    hold: Boolean, onHold: (Boolean) -> Unit,
) {
    var wheel by remember { mutableStateOf(false) }
    WidthBlock("Thickness", WidthKind.HIGHLIGHTER, presets, showPresets = true, onChange = onWidths)
    CardDivider()
    SwitchRow("Straight lines", "Always draw a straight line, level or upright when nearly so", on = straight, onChange = onStraight)
    if (!straight) SwitchRow("Hold to straighten", "Keep the pen still at the end of a line", on = hold, onChange = onHold)
    CardHint("Highlighter always goes under pen ink and printed text.")
    CardLabel("Colour")
    CardColours(palette, color, night, onPick = onColor, onWheel = { wheel = true }, edit = paletteId)
    if (wheel) ColorPickerDialog(initial = color.inkAt(night), onPick = { onColor(it.pickedAt(night)) }, onDismiss = { wheel = false })
}

// ---- Eraser -------------------------------------------------------------------------------------

private fun EraserSize.ringDp() = when (this) {
    EraserSize.SMALL -> 22.dp
    EraserSize.MEDIUM -> 38.dp
    EraserSize.LARGE -> 58.dp
}

@Composable
internal fun EraserCardContent(
    mode: EraserMode, onMode: (EraserMode) -> Unit,
    size: EraserSize, onSize: (EraserSize) -> Unit,
    grows: Boolean, onGrows: (Boolean) -> Unit,
    backToPen: Boolean, onBackToPen: (Boolean) -> Unit,
    filter: TargetFilter, onFilter: (TargetFilter) -> Unit,
    clearLabel: String, onClear: () -> Unit,
    layerScope: io.github.parthkinkar.openink.model.LayerScope? = null,
    onLayerScope: (io.github.parthkinkar.openink.model.LayerScope) -> Unit = {},
) {
    var confirm by remember { mutableStateOf(false) }
    val blue = Color(0xFF3B5BDB)
    PreviewWell {
        Box(Modifier.size(size.ringDp()).background(blue.copy(alpha = 0.19f), CircleShape).border(2.dp, blue, CircleShape))
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        TitleTile("Partial", "Rub out parts", mode == EraserMode.PARTIAL, Modifier.weight(1f)) { onMode(EraserMode.PARTIAL) }
        TitleTile("Whole stroke", "Remove whole line", mode == EraserMode.STROKE, Modifier.weight(1f)) { onMode(EraserMode.STROKE) }
    }
    CardLabel("Size")
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        EraserSize.entries.forEach { s ->
            val label = s.name.lowercase().replaceFirstChar { it.uppercase() }
            IconTile(label, s == size, Modifier.weight(1f), onClick = { onSize(s) }) { tint ->
                val d = when (s) { EraserSize.SMALL -> 9.dp; EraserSize.MEDIUM -> 15.dp; EraserSize.LARGE -> 21.dp }
                Box(Modifier.size(d).border(1.5.dp, tint, CircleShape))
            }
        }
    }
    CardDivider()
    TargetFilterBlock("What it erases", filter, onFilter, TargetFilter.ERASER_START, TargetFilter.ERASER_PRESETS, off = TargetFilter.ERASER_DEFAULT)
    if (layerScope != null) {
        CardDivider()
        LayerScopeControl(layerScope, onLayerScope)
    }
    CardHint(
        when {
            filter.mask and TargetFilter.PROTECTED.mask != 0 -> "Pictures, tables and sticky notes that are switched on go whole as soon as the eraser touches them. You can undo this."
            filter == TargetFilter.INK_ONLY -> "Only pen and highlighter ink goes. Switch Ink only off to erase shapes, typed text, tape and link badges too."
            else -> "Pictures, tables and sticky notes stay unless you switch them on here."
        },
    )
    CardDivider()
    SwitchRow(
        "Grow when moving fast",
        if (mode == EraserMode.PARTIAL) "Rub fast to clear more, slow down for details. May lag on older tablets."
        else "Only works with Partial. Whole stroke keeps the size above.",
        on = grows, onChange = onGrows,
    )
    SwitchRow("Back to pen after erasing", "Switch back when stylus lifts", on = backToPen, onChange = onBackToPen)
    CardDivider()
    CardButton(clearLabel, Sym.Delete, CardButtonKind.Danger) { confirm = true }
    if (confirm) {
        ConfirmDialog(
            title = "$clearLabel?",
            message = if (layerScope != null) "Ink and objects on every visible, unlocked layer will be removed, regardless of eraser scope. Hidden and locked layers are kept. You can undo this."
                else "All ink and objects on it will be removed. You can undo this.",
            confirmLabel = "Clear",
            onConfirm = { onClear(); confirm = false },
            onDismiss = { confirm = false },
        )
    }
}

// ---- Lasso --------------------------------------------------------------------------------------

@Composable
internal fun LassoCardContent(
    mode: SelectMode, onMode: (SelectMode) -> Unit,
    touch: Boolean, onTouch: (Boolean) -> Unit,
    locked: Boolean, onLocked: (Boolean) -> Unit,
    filter: TargetFilter, onFilter: (TargetFilter) -> Unit,
    canPaste: Boolean, onPaste: () -> Unit,
    onOpenClipboard: () -> Unit,
    layerScope: io.github.parthkinkar.openink.model.LayerScope? = null,
    onLayerScope: (io.github.parthkinkar.openink.model.LayerScope) -> Unit = {},
) {
    val c = Oi.colors
    PreviewWell {
        Canvas(Modifier.fillMaxWidth().fillMaxHeight()) {
            val cx = size.width / 2
            val cy = size.height / 2
            val rw = 80.dp.toPx()
            val rh = 22.dp.toPx()
            val dash = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))
            val stroke = Stroke(1.5.dp.toPx(), pathEffect = dash)
            val blue = Color(0xFF3B5BDB)
            if (mode == SelectMode.FREEHAND) {
                drawOval(blue.copy(alpha = 0.18f), Offset(cx - rw, cy - rh), Size(rw * 2, rh * 2))
                drawOval(blue, Offset(cx - rw, cy - rh), Size(rw * 2, rh * 2), style = stroke)
            } else {
                drawRect(blue.copy(alpha = 0.18f), Offset(cx - rw, cy - rh), Size(rw * 2, rh * 2))
                drawRect(blue, Offset(cx - rw, cy - rh), Size(rw * 2, rh * 2), style = stroke)
            }
            val p = Path()
            for (i in 0..30) {
                val t = i / 30f
                val x = cx - rw * 0.7f + rw * 1.4f * t
                val y = cy + 4.dp.toPx() * sin(t * 2 * Math.PI.toFloat() * 1.3f)
                if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
            }
            drawPath(p, c.text, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round))
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        TitleTile("Freehand", "Draw any loop", mode == SelectMode.FREEHAND, Modifier.weight(1f)) { onMode(SelectMode.FREEHAND) }
        TitleTile("Rectangle", "Drag a box", mode == SelectMode.RECTANGLE, Modifier.weight(1f)) { onMode(SelectMode.RECTANGLE) }
    }
    SwitchRow("Select on touch", "Picks up everything the loop touches, even a little", on = touch, onChange = onTouch)
    SwitchRow("Pick up locked things", if (layerScope == null) "So you can change or unlock them"
        else "Individual objects only; hidden or locked layers stay protected", on = locked, onChange = onLocked)
    TargetFilterBlock("What it picks up", filter, onFilter, TargetFilter.LASSO_DEFAULT, TargetFilter.LASSO_PRESETS)
    if (layerScope != null) {
        CardDivider()
        LayerScopeControl(layerScope, onLayerScope)
    }
    CardButton("Paste at centre", Sym.ContentPaste, CardButtonKind.Secondary, enabled = canPaste, onClick = onPaste)
    CardButton("Open clipboard history", Sym.ContentPaste, CardButtonKind.Link, onClick = onOpenClipboard)
    CardHint("Tip: long-press empty paper to paste at a spot, or long-press a picture or sticky note to select it.")
}

// ---- Shapes -------------------------------------------------------------------------------------

/** Solid, dashed, long dashes or dots, as four tiles with a sample each. */
@Composable
private fun LineStyleTiles(label: String, style: LineStyle, onStyle: (LineStyle) -> Unit) {
    CardLabel(label)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        LineStyle.entries.forEach { s ->
            val on = s == style
            CardTile(on, Modifier.weight(1f).semantics { contentDescription = s.label }, height = 34.dp, radius = 10.dp, onClick = { onStyle(s) }) {
                LineStyleSample(s, if (on) Oi.colors.onPrimarySoft else Oi.colors.textMuted, width = 34.dp)
            }
        }
    }
}

/** The shape kind's icon: drawn like the shape itself (a graph shows its formula), so all have the same weight. */
@Composable
internal fun ShapeKindIcon(kind: ShapeKind, tint: Color, size: Dp = 20.dp) {
    if (kind == ShapeKind.ARROW) { SymIcon(Sym.ArrowRightAlt, size = size, tint = tint); return }
    val formula = when (kind) {
        ShapeKind.SINE -> "sin"
        ShapeKind.COSINE -> "cos"
        ShapeKind.PARABOLA -> "x²"
        ShapeKind.CUBIC -> "x³"
        else -> null
    }
    if (formula != null) {
        // Its size follows the icon's, not the system's letter size: the space is fixed.
        val letters = with(LocalDensity.current) { (size * 0.62f).toSp() }
        Text(formula, style = SmallStrong.copy(fontSize = letters, lineHeight = letters), color = tint, maxLines = 1, softWrap = false)
        return
    }
    Canvas(Modifier.size(size)) {
        val s = this.size.minDimension
        val line = 1.6.dp.toPx()
        when (kind) {
            ShapeKind.LINE -> drawLine(tint, Offset(s * 0.2f, s * 0.25f), Offset(s * 0.8f, s * 0.75f), line, cap = StrokeCap.Round)
            ShapeKind.RECTANGLE -> drawRoundRect(tint, Offset(s * 0.14f, s * 0.2f), Size(s * 0.72f, s * 0.6f), CornerRadius(1.5.dp.toPx()), style = Stroke(line))
            ShapeKind.ELLIPSE -> drawCircle(tint, s * 0.34f, style = Stroke(line))
            // Smaller heads than on the page: those would meet in the middle.
            ShapeKind.DOUBLE_ARROW -> {
                val head = s * 0.17f
                drawLine(tint, Offset(s * 0.12f, s / 2), Offset(s * 0.88f, s / 2), line, cap = StrokeCap.Round)
                for (side in listOf(-head, head)) {
                    drawLine(tint, Offset(s * 0.12f, s / 2), Offset(s * 0.12f + head, s / 2 + side), line, cap = StrokeCap.Round)
                    drawLine(tint, Offset(s * 0.88f, s / 2), Offset(s * 0.88f - head, s / 2 + side), line, cap = StrokeCap.Round)
                }
            }
            // Heads on two ends only: with four this small it looks like "move".
            ShapeKind.AXES_2D -> {
                val x = s * 0.36f
                val y = s * 0.64f
                val head = s * 0.13f
                fun part(x1: Float, y1: Float, x2: Float, y2: Float) = drawLine(tint, Offset(x1, y1), Offset(x2, y2), line, cap = StrokeCap.Round)
                part(x, s * 0.88f, x, s * 0.12f)
                part(s * 0.12f, y, s * 0.88f, y)
                for (side in listOf(-head, head)) {
                    part(x, s * 0.12f, x + side, s * 0.12f + head)
                    part(s * 0.88f, y, s * 0.88f - head, y + side)
                }
            }
            else -> {
                val hh = if (kind in WideIcons) s * 0.26f else s * 0.38f
                drawShapeKind(kind, tint, s * 0.38f, hh, line)
                if (kind in ShapeOutlines.POINT_KINDS) for (o in ShapeOutlines.of(kind, s * 0.38f, hh, line)) for (q in o.parts.map { it.first() } + o.parts.last().last()) {
                    if (kind != ShapeKind.CURVE || q == o.parts.last().last() || q == o.parts.first().first()) drawCircle(tint, line * 1.2f, center + Offset(q.x, q.y))
                }
            }
        }
    }
}

/** Draws a shape kind around the middle, in a space of 2 [hw] × 2 [hh] pixels. */
private fun DrawScope.drawShapeKind(kind: ShapeKind, color: Color, hw: Float, hh: Float, line: Float, style: PathEffect? = null, fill: Color? = null) {
    for (o in ShapeOutlines.of(kind, hw, hh, line)) {
        val path = Path()
        o.parts.flatten().forEachIndexed { i, q ->
            if (i == 0) path.moveTo(center.x + q.x, center.y + q.y) else path.lineTo(center.x + q.x, center.y + q.y)
        }
        if (o.closed) path.close()
        if (o.closed && fill != null) drawPath(path, fill)
        val dashes = if (o.hidden) PathEffect.dashPathEffect(floatArrayOf(line * 0.8f, line * 1.8f)) else style
        drawPath(path, color, style = Stroke(if (o.hidden) line * 0.75f else line, cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = dashes))
    }
}

/** Kinds that look right wider than high. */
private val WideIcons = setOf(
    ShapeKind.TRIANGLE, ShapeKind.DIAMOND, ShapeKind.PARALLELOGRAM, ShapeKind.TRAPEZOID,
    ShapeKind.BLOCK_ARROW, ShapeKind.CURVE, ShapeKind.POLYLINE, ShapeKind.SEMICIRCLE,
)

/** The shape kinds in the toolbar itself. */
internal val QuickShapes = ShapeLooks.DEFAULT_PINS

/** The toolbar's shapes: the pinned ones in order, then the one picked last that isn't pinned, if any. */
internal fun shapesInBar(recent: ShapeKind?, pins: List<ShapeKind> = QuickShapes): List<ShapeKind> =
    (pins + listOfNotNull(recent?.takeIf { it !in pins })).distinct()

/** The shape that stays in the bar after [picked]: a pinned one doesn't push out the last other one. */
internal fun recentShape(picked: ShapeKind, before: ShapeKind?, pins: List<ShapeKind> = QuickShapes): ShapeKind? =
    if (picked in pins) before else picked

private val ShapeGridTileHeight = 54.dp
private val ShapeGridSpacing = 6.dp
// Keeps the card from jumping when switching between groups with different row counts.
private val ShapeGridHeight = ShapePages.maxOf { (it.second.size + 3) / 4 }.let { rows ->
    ShapeGridTileHeight * rows + ShapeGridSpacing * (rows - 1)
}

private fun shapePageOf(kind: ShapeKind): Int =
    ShapePages.indexOfFirst { kind in it.second }.coerceAtLeast(0)

/** The name of the picked shape and its group's kinds; each tile's pin keeps it on the bar. */
@Composable
private fun ShapeGrid(kind: ShapeKind, onKind: (ShapeKind) -> Unit, pins: List<ShapeKind>, onPins: (List<ShapeKind>) -> Unit) {
    val c = Oi.colors
    val full = pins.size >= MAX_SHAPE_PINS
    var page by remember { mutableIntStateOf(shapePageOf(kind)) }
    LaunchedEffect(kind) { page = shapePageOf(kind) }
    CardLabel(kind.label)
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        TextSegmented(ShapePages.map { it.first }, page, 7.dp, 11.5.sp, singleLine = true) { page = it }
    }
    Column(Modifier.height(ShapeGridHeight), verticalArrangement = Arrangement.spacedBy(ShapeGridSpacing)) {
        ShapePages[page].second.chunked(4).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(ShapeGridSpacing)) {
                row.forEach { k ->
                    val on = k == kind
                    val kept = k in pins
                    val last = kept && pins.size <= 1
                    val canTapPin = (kept && !last) || (!kept && !full)
                    Box(Modifier.weight(1f)) {
                        CardTile(on, Modifier.fillMaxWidth().hoverName(k.label).semantics { contentDescription = k.label }, height = ShapeGridTileHeight, radius = 12.dp, onClick = { onKind(k) }) {
                            ShapeKindIcon(k, if (on) c.onPrimarySoft else c.text, 24.dp)
                        }
                        Box(
                            Modifier
                                .align(Alignment.TopEnd)
                                .size(28.dp)
                                .clip(CircleShape)
                                .clickable(enabled = canTapPin) { onPins(togglePin(pins, k)) }
                                .alpha(if (canTapPin) 1f else 0.35f)
                                .semantics { contentDescription = if (kept) "Take ${k.label} off the bar" else "Keep ${k.label} on the bar" },
                            contentAlignment = Alignment.Center,
                        ) { PinIcon(if (kept) c.primary else c.textFaint, filled = kept, size = 14.dp) }
                    }
                }
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
    CardHint(when {
        full -> "The bar is full ($MAX_SHAPE_PINS shapes). Take one off to add another."
        pins.size == 1 -> "At least one shape stays on the bar. Tap a pin to add another."
        else -> "Tap a pin to keep a shape on the bar or take it off."
    })
}

@Composable
internal fun ShapesCardContent(
    kind: ShapeKind, onKind: (ShapeKind) -> Unit,
    color: Color, night: Boolean, palette: List<Color>, paletteId: PaletteId, onColor: (Color) -> Unit,
    presets: WidthPresets, onWidths: (WidthPresets) -> Unit,
    lineStyle: LineStyle, onLineStyle: (LineStyle) -> Unit,
    fill: Int?, border: Boolean, onColours: (ShapeColours) -> Unit,
    pins: List<ShapeKind>, onPins: (List<ShapeKind>) -> Unit,
    memory: ShapeMemory, onMemory: (ShapeMemory) -> Unit,
) {
    var wheel by remember { mutableStateOf(false) }
    val closed = ShapeOutlines.fillable(kind)
    val noBorder = closed && !border
    val colours = ShapeColours(ShapeOutlines.strokeFor(kind, color.toArgb(), border), fill)
    val shown = if (noBorder) Color.Transparent else color.inkAt(night).visibleOn(Oi.colors.bg, Oi.colors.text)
    val shownFill = ShapeOutlines.fillFor(kind, fill)?.let { Color(it).fillAt(night) }
    PreviewWell {
        Canvas(Modifier.size(104.dp, 64.dp)) {
            val w = (presets.current * 1.4f).coerceIn(1.5f, 10f).dp.toPx()
            val dashes = lineStyle.dashes(w)
            val s = Stroke(w, cap = StrokeCap.Round, pathEffect = dashes)
            when (kind) {
                ShapeKind.LINE -> drawLine(shown, Offset(w, size.height - w), Offset(size.width - w, w), w, cap = StrokeCap.Round, pathEffect = dashes)
                ShapeKind.ARROW, ShapeKind.DOUBLE_ARROW -> {
                    val y = size.height / 2
                    drawLine(shown, Offset(w, y), Offset(size.width - w, y), w, cap = StrokeCap.Round, pathEffect = dashes)
                    drawLine(shown, Offset(size.width - w, y), Offset(size.width - 22.dp.toPx(), y - 14.dp.toPx()), w, cap = StrokeCap.Round)
                    drawLine(shown, Offset(size.width - w, y), Offset(size.width - 22.dp.toPx(), y + 14.dp.toPx()), w, cap = StrokeCap.Round)
                    if (kind == ShapeKind.DOUBLE_ARROW) {
                        drawLine(shown, Offset(w, y), Offset(22.dp.toPx(), y - 14.dp.toPx()), w, cap = StrokeCap.Round)
                        drawLine(shown, Offset(w, y), Offset(22.dp.toPx(), y + 14.dp.toPx()), w, cap = StrokeCap.Round)
                    }
                }
                ShapeKind.RECTANGLE -> {
                    if (shownFill != null) drawRoundRect(shownFill, Offset(w / 2, w / 2), Size(size.width - w, size.height - w), CornerRadius(6.dp.toPx()))
                    drawRoundRect(shown, Offset(w / 2, w / 2), Size(size.width - w, size.height - w), CornerRadius(6.dp.toPx()), style = s)
                }
                ShapeKind.ELLIPSE -> {
                    if (shownFill != null) drawOval(shownFill, Offset(w / 2, w / 2), Size(size.width - w, size.height - w))
                    drawOval(shown, Offset(w / 2, w / 2), Size(size.width - w, size.height - w), style = s)
                }
                else -> drawShapeKind(kind, shown, (size.width - w) / 2 * (if (kind in WideIcons) 1f else 0.7f), (size.height - w) / 2, w, dashes, shownFill)
            }
        }
    }
    ShapeGrid(kind, onKind, pins, onPins)
    if (kind in ShapeOutlines.POINT_KINDS) {
        CardHint("Drag to draw the first line, then tap where each next point goes. Tap the last point again to finish.")
    }
    WidthBlock("Stroke width", WidthKind.SHAPE, presets, showPresets = false, onChange = onWidths)
    LineStyleTiles("Line type", lineStyle, onLineStyle)
    CardLabel("Colour")
    CardColours(
        palette, color.takeIf { !noBorder }, night, onPick = onColor, onWheel = { wheel = true }, edit = paletteId,
        leading = if (closed) { { NoColourDot(selected = noBorder, label = "No border") { onColours(colours.withStroke(null)) } } } else null,
    )
    if (closed) {
        CardColourBlock("Fill", fill?.let { Color(it) }, PaletteId.TABLE_FILL, none = true) { onColours(colours.withFill(it?.toArgb())) }
    }
    CardDivider()
    SettingRow("Remember the look") {
        TextSegmented(ShapeMemory.entries.map { it.label }, memory.ordinal) { onMemory(ShapeMemory.entries[it]) }
    }
    CardHint(when (memory) {
        ShapeMemory.OFF -> "All shapes share the same colour, border, fill, width and line type."
        ShapeMemory.PINNED -> "Each shape on the bar keeps its own look. Other shapes share the usual one."
        ShapeMemory.ALL -> "Every shape keeps its own colour, border, fill, width and line type."
    })
    if (wheel) ColorPickerDialog(initial = color.inkAt(night), onPick = { onColor(it.pickedAt(night)) }, onDismiss = { wheel = false })
}

// ---- Text box -----------------------------------------------------------------------------------

/** A spacing from [from] to [to] in steps of [step], [shown] on the right. */
@Composable
private fun SpacingSlider(label: String, value: Float, from: Float, to: Float, step: Float, shown: String, onChange: (Float) -> Unit) {
    // Whole steps, so that 1× and 0% are exactly the font's own spacing.
    fun set(v: Float) = onChange((((v.coerceIn(from, to) / step).roundToInt() * step) * 1000).roundToInt() / 1000f)
    LabelValueRow(label, shown)
    StepSlider(
        ((value - from) / (to - from)).coerceIn(0f, 1f), { set(from + it * (to - from)) },
        onMinus = { set(value - step) }, onPlus = { set(value + step) },
        minusEnabled = value > from + step / 2, plusEnabled = value < to - step / 2,
        minusLabel = "Less ${label.lowercase()}", plusLabel = "More ${label.lowercase()}",
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TextCardContent(
    style: TextStyleChoice, onStyle: (TextStyleChoice) -> Unit,
    color: Color, night: Boolean, palette: List<Color>, paletteId: PaletteId, onColor: (Color) -> Unit,
) {
    val c = Oi.colors
    var wheel by remember { mutableStateOf(false) }
    var bgWheel by remember { mutableStateOf(false) }
    var ownFontsOpen by remember { mutableStateOf(false) }
    PreviewWell {
        val bg = style.backgroundArgb?.let { Color(it) }
        Box(
            Modifier.width(158.dp).height(54.dp).clip(RoundedCornerShape(4.dp))
                .then(if (bg != null) Modifier.background(bg) else Modifier)
                .border(1.5.dp, Color(0xFF3B5BDB), RoundedCornerShape(4.dp)).padding(horizontal = 14.dp),
            contentAlignment = when (style.align) { "CENTER" -> Alignment.Center; "RIGHT" -> Alignment.CenterEnd; else -> Alignment.CenterStart },
        ) {
            Text(
                "Text",
                color = color.inkAt(night).let { if (bg == null && it.luminance() < 0.2f) c.text else it },
                style = TextStyle(
                    fontFamily = fontFamily(style.font, style.bold, style.italic),
                    letterSpacing = style.letterSpacing.em,
                    fontSize = style.size.coerceIn(10, 28).sp,
                    fontWeight = if (style.bold) FontWeight.Bold else FontWeight.Normal,
                    fontStyle = if (style.italic) FontStyle.Italic else FontStyle.Normal,
                    textDecoration = TextDecoration.combine(
                        listOfNotNull(TextDecoration.Underline.takeIf { style.underline }, TextDecoration.LineThrough.takeIf { style.strike }),
                    ),
                    textAlign = TextAlign.Start,
                ),
            )
        }
    }
    LabelValueRow("Font size", "${style.size} pt")
    StepSlider(
        (style.size - MIN_TEXT_SIZE) / (MAX_TEXT_SIZE - MIN_TEXT_SIZE).toFloat(),
        { onStyle(style.copy(size = (MIN_TEXT_SIZE + it * (MAX_TEXT_SIZE - MIN_TEXT_SIZE)).roundToInt())) },
        onMinus = { onStyle(style.copy(size = (style.size - 1).coerceAtLeast(MIN_TEXT_SIZE))) },
        onPlus = { onStyle(style.copy(size = (style.size + 1).coerceAtMost(MAX_TEXT_SIZE))) },
        minusEnabled = style.size > MIN_TEXT_SIZE, plusEnabled = style.size < MAX_TEXT_SIZE,
        minusLabel = "Smaller text", plusLabel = "Larger text",
    )
    CardLabel("Font")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val own = ownFonts()
        val current = if (fontChoices(own).any { it.first == style.font }) style.font else TextFont.SANS.name
        fontChoices(own).forEach { (f, name) ->
            val on = f == current
            val shape = RoundedCornerShape(15.dp)
            Box(
                Modifier.height(30.dp).clip(shape).background(if (on) c.primarySoft else c.field)
                    .then(if (on) Modifier.border(1.dp, c.primary, shape) else Modifier)
                    .clickable { onStyle(style.copy(font = f)) }.padding(horizontal = 13.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(name, fontFamily = fontFamily(f), maxLines = 1, style = if (on) SmallStrong.copy(fontSize = 12.5.sp) else SmallStyle.copy(fontSize = 12.5.sp), color = if (on) c.onPrimarySoft else c.textMuted)
            }
        }
        Row(
            Modifier.height(30.dp).clip(RoundedCornerShape(15.dp)).border(1.dp, c.outline, RoundedCornerShape(15.dp))
                .clickable { ownFontsOpen = true }.padding(start = 9.dp, end = 13.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            SymIcon(Sym.Add, size = 16.dp, tint = c.primary)
            Text("More fonts…", style = SmallStrong.copy(fontSize = 12.5.sp), color = c.primary)
        }
    }
    if (ownFontsOpen) OwnFontsDialog(style.font, onPick = { onStyle(style.copy(font = it)) }, onDismiss = { ownFontsOpen = false })
    SettingRow("Style") {
        IconSegmented(
            listOf(
                Triple(Sym.FormatBold, "Bold", style.bold), Triple(Sym.FormatItalic, "Italic", style.italic),
                Triple(Sym.FormatUnderlined, "Underline", style.underline), Triple(Sym.StrikethroughS, "Strikethrough", style.strike),
            ),
        ) { i ->
            onStyle(when (i) { 0 -> style.copy(bold = !style.bold); 1 -> style.copy(italic = !style.italic); 2 -> style.copy(underline = !style.underline); else -> style.copy(strike = !style.strike) })
        }
    }
    SettingRow("Align") {
        val aligns = listOf("LEFT" to Sym.FormatAlignLeft, "CENTER" to Sym.FormatAlignCenter, "RIGHT" to Sym.FormatAlignRight, "JUSTIFY" to Sym.FormatAlignJustify)
        IconSegmented(aligns.map { (a, s) -> Triple(s, "Align ${a.lowercase()}", style.align == a) }) { onStyle(style.copy(align = aligns[it].first)) }
    }
    SpacingSlider("Line spacing", style.lineSpacing, 0.8f, 3f, 0.05f, "%.2f×".format(style.lineSpacing)) { onStyle(style.copy(lineSpacing = it)) }
    SpacingSlider("Word spacing", style.wordSpacing, 0f, 1f, 0.05f, "${(style.wordSpacing * 100).roundToInt()}%") { onStyle(style.copy(wordSpacing = it)) }
    SpacingSlider("Letter spacing", style.letterSpacing, -0.05f, 0.5f, 0.01f, "${(style.letterSpacing * 100).roundToInt()}%") { onStyle(style.copy(letterSpacing = it)) }
    SwitchRow("Snap to lines", "Text stands on the paper's lines, grid or dots", strong = true, on = style.snap) { onStyle(style.copy(snap = it)) }
    CardLabel("Text colour")
    CardColours(palette, color, night, onPick = onColor, onWheel = { wheel = true }, edit = paletteId)
    CardLabel("Box background")
    val bgCurrent = style.backgroundArgb?.let { Color(it) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        NoColourDot(selected = bgCurrent == null, size = 28.dp) { onStyle(style.copy(backgroundArgb = null)) }
        TextBackgrounds.take(5).forEach { b ->
            ColorDot(b, selected = b == bgCurrent, size = 28.dp, dot = 24.dp) { onStyle(style.copy(backgroundArgb = argbOf(b))) }
        }
        ColorWheelButton(bgCurrent ?: Color.Unspecified, custom = bgCurrent != null && bgCurrent !in TextBackgrounds.take(5), size = 28.dp, ring = 24.dp) { bgWheel = true }
    }
    if (wheel) ColorPickerDialog(initial = color.inkAt(night), onPick = { onColor(it.pickedAt(night)) }, onDismiss = { wheel = false })
    if (bgWheel) {
        ColorPickerDialog(
            initial = bgCurrent ?: Color(0xFFFFF3BF), title = "Text background",
            onPick = { onStyle(style.copy(backgroundArgb = argbOf(it))) }, onDismiss = { bgWheel = false },
        )
    }
}

private fun argbOf(c: Color): Int = android.graphics.Color.argb((c.alpha * 255).roundToInt(), (c.red * 255).roundToInt(), (c.green * 255).roundToInt(), (c.blue * 255).roundToInt())

/** "No colour": an empty ring crossed out (text background, table and shape fill). */
@Composable
internal fun NoColourDot(selected: Boolean, size: Dp = 28.dp, label: String = "No colour", onClick: () -> Unit) {
    val c = Oi.colors
    val shape = CircleShape
    Box(
        Modifier.size(size).clip(shape)
            .then(if (selected) Modifier.background(c.primarySoft).border(1.5.dp, c.primary, shape) else Modifier)
            .clickable(onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { NoColourIcon(c.textMuted, size * 0.78f) }
}

@Composable
internal fun NoColourIcon(tint: Color, size: Dp) {
    Canvas(Modifier.size(size)) {
        val r = this.size.minDimension / 2 - 1.dp.toPx()
        drawCircle(tint, r, style = Stroke(1.5.dp.toPx()))
        drawLine(tint, Offset(center.x - r * 0.7f, center.y + r * 0.7f), Offset(center.x + r * 0.7f, center.y - r * 0.7f), 1.5.dp.toPx())
    }
}

// ---- Insert image -------------------------------------------------------------------------------

@Composable
internal fun ImageCardContent(canPaste: Boolean, onChoose: () -> Unit, onPaste: () -> Unit) {
    PreviewWell(height = 132.dp) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 20.dp)) {
            SymIcon(Sym.AddPhotoAlternate, size = 30.dp, tint = Oi.colors.primary)
            Spacer(Modifier.height(8.dp))
            Text(
                "Insert one or more pictures from your gallery, or one from the clipboard. Long-press any picture to crop, border or adjust opacity.",
                style = CardHintStyle.copy(fontSize = 12.sp), color = Oi.colors.textMuted, textAlign = TextAlign.Center,
            )
        }
    }
    CardButton("Choose from photos", Sym.PhotoLibrary, CardButtonKind.Primary, onClick = onChoose)
    CardButton("Paste image from clipboard", Sym.ContentPaste, CardButtonKind.Secondary, enabled = canPaste, onClick = onPaste)
}

// ---- Clipboard ----------------------------------------------------------------------------------

/** The clipboard card: newest first in two columns; tap to paste, ✕ to remove one, Clear all. */
@Composable
internal fun ClipboardCardContent(
    entries: List<ClipEntry>,
    thumb: (ClipEntry) -> java.io.File,
    onPaste: (ClipEntry) -> Unit,
    onDelete: (ClipEntry) -> Unit,
    onClear: () -> Unit,
) {
    val c = Oi.colors
    if (entries.isEmpty()) {
        CardHint("Nothing copied yet. Select something with the lasso and tap Copy: it shows up here, in every notebook.")
        return
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("Tap to paste at centre", style = CardHintStyle.copy(fontSize = 12.5.sp), color = c.textMuted, modifier = Modifier.weight(1f))
        Text(
            "Clear all", style = SmallStrong.copy(fontSize = 12.5.sp), color = c.danger,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onClear).padding(horizontal = 4.dp, vertical = 4.dp),
        )
    }
    entries.chunked(2).forEach { row ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            row.forEach { e -> ClipTile(e, thumb(e), Modifier.weight(1f), { onPaste(e) }, { onDelete(e) }) }
            if (row.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}
