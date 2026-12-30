package io.github.parthkinkar.openink.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// 2.0 floating context bars (FigCraft "Toolbox · Viewport & Context Bars"): the lasso selection
// bar, table and cell bars, the text selection bar, their live slider pills and popovers.

private val PillLabel = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.Medium, fontSize = 12.5.sp)
private val ChipText = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.Medium, fontSize = 12.sp)

/** A floating 2.0 surface: `card`, 1-dp `outline` border, [radius] corners, soft shadow. */
@Composable
internal fun FloatingSurface(radius: Dp, modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    val c = Oi.colors
    val shape = RoundedCornerShape(radius)
    Row(
        modifier
            .shadow(10.dp, shape, ambientColor = Color.Black, spotColor = Color.Black)
            .clip(shape)
            .background(c.card)
            .border(1.dp, c.outline, shape),
        verticalAlignment = Alignment.CenterVertically,
    ) { CompositionLocalProvider(LocalContentColor provides c.text) { content() } }
}

/** The 48-dp context bar: 38-dp round buttons 2 dp apart. */
@Composable
internal fun ContextBar(content: @Composable RowScope.() -> Unit) {
    FloatingSurface(24.dp, Modifier.height(48.dp)) {
        Row(
            Modifier.padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            content = content,
        )
    }
}

/** A 38-dp round button; [selected] = `primarySoft` with a `primary` ring (open slider, bold on…). */
@Composable
internal fun ContextButton(
    label: String, selected: Boolean = false, enabled: Boolean = true, onClick: () -> Unit,
    badge: Boolean = false, icon: @Composable (Color) -> Unit,
) {
    val c = Oi.colors
    Box(
        Modifier.hoverName(label).size(38.dp).clip(CircleShape)
            .then(if (selected) Modifier.background(c.primarySoft).border(1.dp, c.primary, CircleShape) else Modifier)
            .clickable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        icon(when { selected -> c.onPrimarySoft; enabled -> c.textMuted; else -> c.textFaint })
        if (badge) Box(Modifier.align(Alignment.TopEnd).offset((-7).dp, 7.dp).size(7.dp).background(c.primary, CircleShape))
    }
}

/** [ContextButton] with a Material Symbol; [danger] tints it red (delete). */
@Composable
internal fun ContextSymButton(sym: String, label: String, selected: Boolean = false, danger: Boolean = false, enabled: Boolean = true, badge: Boolean = false, onClick: () -> Unit) {
    ContextButton(label, selected, enabled, onClick, badge) { tint -> SymIcon(sym, size = 20.dp, tint = if (danger && enabled) Oi.colors.danger else tint) }
}

@Composable
internal fun ContextDivider() {
    Box(Modifier.padding(horizontal = 2.dp).size(width = 1.dp, height = 22.dp).background(Oi.colors.outline))
}

/** A context button that opens a 2.0 menu ([OiMenu]) with an optional caps label. */
@Composable
internal fun ContextMenuButton(
    label: String, menuLabel: String?, width: Dp = 220.dp, enabled: Boolean = true, selected: Boolean = false,
    icon: @Composable (Color) -> Unit,
    menu: @Composable ColumnScope.(close: () -> Unit) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        ContextButton(label, selected = open || selected, enabled = enabled, onClick = { open = true }, icon = icon)
        OiMenu(expanded = open, onDismiss = { open = false }, width = width) {
            if (menuLabel != null) OiMenuLabel(menuLabel)
            menu { open = false }
        }
    }
}

/** One action of a [ContextGroup]; [active] while its slider is open. */
internal class GroupAction(val label: String, val sym: String, val active: Boolean = false, val onClick: () -> Unit)

/** Actions that belong together behind one button. A group of one is that action's own button. */
@Composable
internal fun ContextGroup(label: String, sym: String, actions: List<GroupAction>, width: Dp = 240.dp) {
    val only = actions.singleOrNull()
    when {
        actions.isEmpty() -> {}
        only != null -> ContextSymButton(only.sym, only.label, selected = only.active, onClick = only.onClick)
        else -> ContextMenuButton(label, label, width = width, selected = actions.any { it.active }, icon = { tint -> SymIcon(sym, size = 20.dp, tint = tint) }) { close ->
            actions.forEach { a -> OiMenuItem(a.label, a.sym, onClick = { close(); a.onClick() }) }
        }
    }
}

/** A menu row with a drawn leading picture (line styles); `primarySoft` + check when [selected]. */
@Composable
internal fun OiMenuRow(label: String, selected: Boolean, onClick: () -> Unit, enabled: Boolean = true, danger: Boolean = false, leading: @Composable (Color) -> Unit) {
    val c = Oi.colors
    val fg = when { !enabled -> c.textFaint; danger -> c.danger; selected -> c.onPrimarySoft; else -> c.text }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(if (selected) c.primarySoft else Color.Transparent)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        leading(if (danger || selected) fg else c.textMuted)
        Text(label, style = OiType.Label.copy(fontSize = OiType.Button.fontSize), color = fg, modifier = Modifier.weight(1f), maxLines = 1)
        if (selected) SymIcon(Sym.Check, size = 20.dp, tint = fg)
    }
}

/**
 * The live slider pill (44 dp): label, optional [chip] ("No border"), slider, value, reset, done.
 * The change shows while sliding; [onDone] runs when the finger lifts.
 */
@Composable
internal fun SliderPill(
    label: String, value: String, fraction: Float, onChange: (Float) -> Unit,
    onClose: () -> Unit, onReset: (() -> Unit)? = null, steps: Int = 0, onDone: () -> Unit = {},
    chip: (@Composable () -> Unit)? = null,
) {
    val c = Oi.colors
    FloatingSurface(22.dp, Modifier.height(44.dp)) {
        Row(
            Modifier.padding(start = 14.dp, end = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(label, style = PillLabel, color = c.text, maxLines = 1)
            chip?.invoke()
            OiSlider(fraction, onChange, Modifier.width(168.dp), steps, onDone)
            ValuePill(value)
            if (onReset != null) PillRoundButton(Sym.RestartAlt, "Reset", selected = false, onClick = onReset)
            PillRoundButton(Sym.Check, "Done", selected = true, onClick = onClose)
        }
    }
}

/** The 28-dp chip inside a slider pill ("No border"); `primarySoft` while it is the value. */
@Composable
internal fun PillChip(text: String, selected: Boolean, onClick: () -> Unit) {
    val c = Oi.colors
    Box(
        Modifier.height(28.dp).clip(RoundedCornerShape(14.dp)).background(if (selected) c.primarySoft else c.field)
            .clickable(onClick = onClick).padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = ChipText, color = if (selected) c.onPrimarySoft else c.textMuted) }
}

@Composable
private fun PillRoundButton(sym: String, label: String, selected: Boolean, onClick: () -> Unit) {
    val c = Oi.colors
    Box(
        Modifier.hoverName(label).size(30.dp).clip(CircleShape)
            .background(if (selected) c.primarySoft else c.field)
            .then(if (selected) Modifier.border(1.dp, c.primary, CircleShape) else Modifier)
            .clickable(onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { SymIcon(sym, size = 18.dp, tint = if (selected) c.onPrimarySoft else c.textMuted) }
}

/**
 * The colour row popover (292 dp): optional "no colour", the swatches, the wheel. [current] is
 * the picked ARGB (null = none). The wheel opens the colour picker. With [edit], the swatches are
 * that palette as the user edited it, and a pencil at the end edits it in place.
 */
@Composable
internal fun ColourRowPopover(
    expanded: Boolean, onDismiss: () -> Unit, colors: List<Color>, current: Int?, none: Boolean = false,
    night: Boolean = false, edit: PaletteId? = null,
    /** Shows a slider for how opaque the colour is: called while sliding and, with true, at the end. The popover then stays open for it. */
    onOpacity: ((Int, Boolean) -> Unit)? = null,
    onPick: (Int?) -> Unit,
) {
    var wheel by remember { mutableStateOf(false) }
    val c = Oi.colors
    val state = edit?.let { rememberPaletteEdit(it) }
    val list = edit?.let { LocalPalettes.current.colors(it) } ?: colors
    // Closing the popover ends edit mode.
    val close = { state?.editing = false; onDismiss() }
    // A new colour is as see-through as the one before.
    val alpha = if (onOpacity == null) 255 else current?.ushr(24) ?: 255
    fun faded(argb: Int) = if (onOpacity == null) argb else (argb and 0xFFFFFF) or (alpha shl 24)
    val solid = if (onOpacity == null) current else current?.let { it or 0xFF000000.toInt() }
    val picked = { argb: Int -> onPick(faded(argb)); if (onOpacity == null) close() }
    DropdownMenu(
        expanded = expanded, onDismissRequest = close, offset = DpOffset(0.dp, 6.dp),
        shape = RoundedCornerShape(20.dp), containerColor = c.card, tonalElevation = 0.dp, shadowElevation = 16.dp,
        border = androidx.compose.foundation.BorderStroke(1.dp, c.outline),
    ) {
        Row(Modifier.padding(horizontal = 13.dp, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (none) NoColourDot(selected = current == null && state?.editing != true, size = 28.dp) { if (state?.editing != true) { onPick(null); close() } }
            val wheelButton = @Composable {
                ColorWheelButton(solid?.let { Color(it).inkAt(night) } ?: Color.Unspecified, custom = solid != null && list.none { it.toArgb() == solid }, size = 28.dp) {
                    wheel = true; close()
                }
            }
            if (state != null) {
                PaletteItems(
                    state, solid?.let { Color(it) }, onPick = { col -> picked(col.toArgb()) },
                    size = 28.dp, dot = 18.dp, night = night, dialog = false,
                    swatch = { col, on, click -> ColorDot(col.inkAt(night), selected = on, size = 28.dp, onClick = click) },
                    wheel = wheelButton,
                )
            } else {
                list.forEach { col -> ColorDot(col.inkAt(night), selected = col.toArgb() == solid, size = 28.dp) { picked(col.toArgb()) } }
                wheelButton()
            }
        }
        if (onOpacity != null && current != null && state?.editing != true) Row(
            Modifier.padding(start = 16.dp, end = 13.dp, top = 6.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            var at by remember(current) { mutableStateOf(alpha) }
            Text("Opacity", style = PillLabel, color = c.text, maxLines = 1)
            OiSlider(
                (at / 255f - LEAST_OPACITY) / (1f - LEAST_OPACITY),
                { at = kotlin.math.round((LEAST_OPACITY + it * (1f - LEAST_OPACITY)) * 255).toInt(); onOpacity((current and 0xFFFFFF) or (at shl 24), false) },
                Modifier.width(150.dp), onDone = { onOpacity((current and 0xFFFFFF) or (at shl 24), true) },
            )
            ValuePill("${kotlin.math.round(at / 2.55f).toInt()}%")
        }
    }
    if (state != null) PaletteEditDialog(state, solid?.let { Color(it) }, night) { onPick(faded(it.toArgb())) }
    if (wheel) ColorPickerDialog((solid?.let { Color(it) } ?: list.first()).inkAt(night), onPick = { onPick(faded(it.pickedAt(night).toArgb())) }, onDismiss = { wheel = false })
}

/** Less than this and a colour can't be told from none. */
private const val LEAST_OPACITY = 0.05f

/** A context button that opens [ColourRowPopover]. */
@Composable
internal fun ColourButton(
    label: String, colors: List<Color>, current: Int?, none: Boolean = false, night: Boolean = false,
    edit: PaletteId? = null, onOpacity: ((Int, Boolean) -> Unit)? = null, onPick: (Int?) -> Unit, icon: @Composable (Color) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        ContextButton(label, selected = open, onClick = { open = true }, icon = icon)
        ColourRowPopover(open, { open = false }, colors, current, none, night, edit, onOpacity, onPick)
    }
}

/** A small line-style picture for menus and the bar button, dashes sized like the design's. */
@Composable
internal fun LineStyleGlyph(style: io.github.parthkinkar.openink.canvas.LineStyle, color: Color, width: Dp = 28.dp) {
    androidx.compose.foundation.Canvas(Modifier.size(width = width, height = 12.dp)) {
        val w = 2.5.dp.toPx()
        val y = size.height / 2
        val on = when (style) {
            io.github.parthkinkar.openink.canvas.LineStyle.SOLID -> 0f
            io.github.parthkinkar.openink.canvas.LineStyle.DASHED -> 6.dp.toPx()
            io.github.parthkinkar.openink.canvas.LineStyle.LONG_DASH -> 11.dp.toPx()
            io.github.parthkinkar.openink.canvas.LineStyle.DOTTED -> 0.01f
        }
        val off = when (style) {
            io.github.parthkinkar.openink.canvas.LineStyle.DOTTED -> 5.dp.toPx()
            io.github.parthkinkar.openink.canvas.LineStyle.LONG_DASH -> 6.dp.toPx()
            else -> 5.dp.toPx()
        }
        val effect = if (on == 0f) null else androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(on, off))
        drawLine(color, androidx.compose.ui.geometry.Offset(w / 2, y), androidx.compose.ui.geometry.Offset(size.width - w / 2, y), w, androidx.compose.ui.graphics.StrokeCap.Round, effect)
    }
}

/** The bar button's picture: three short dashes. */
@Composable
internal fun DashesIcon(color: Color) {
    androidx.compose.foundation.Canvas(Modifier.size(width = 20.dp, height = 4.dp)) {
        val d = 5.dp.toPx(); val g = 2.5.dp.toPx(); val h = 2.5.dp.toPx()
        val start = (size.width - (3 * d + 2 * g)) / 2
        repeat(3) { i ->
            drawRoundRect(color, androidx.compose.ui.geometry.Offset(start + i * (d + g), (size.height - h) / 2), androidx.compose.ui.geometry.Size(d, h), androidx.compose.ui.geometry.CornerRadius(h / 2))
        }
    }
}
