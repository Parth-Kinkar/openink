package io.github.parthkinkar.openink.ui

import android.widget.Toast
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Pen colours for light paper. */
internal val InkColors = listOf(
    Color(0xFF1B1B1F), // black
    Color(0xFF3B5BDB), // blue
    Color(0xFFE03131), // red
    Color(0xFF2F9E44), // green
    Color(0xFFF59F00), // amber
    Color(0xFF9C36B5), // purple
)

/** The same six colours, lightened so they read well on charcoal or black paper. */
internal val InkColorsOnDark = listOf(
    Color(0xFFF1F3F5), // white
    Color(0xFF74C0FC), // light blue
    Color(0xFFFF8787), // coral
    Color(0xFF69DB7C), // mint
    Color(0xFFFFD43B), // yellow
    Color(0xFFDA77F2), // lavender
)

internal fun isDarkPaper(argb: Int): Boolean {
    val l = 0.299 * android.graphics.Color.red(argb) + 0.587 * android.graphics.Color.green(argb) + 0.114 * android.graphics.Color.blue(argb)
    return l < 128
}

/** Which ink palette (as the user edited it) goes with the page under the pen ([dark]: dark paper or a dark PDF page). */
internal fun inkPaletteIdFor(dark: Boolean) = if (dark) PaletteId.INK_DARK else PaletteId.INK_LIGHT

/**
 * When the palette switches, a preset colour moves to its counterpart at the same place in the
 * other paper's palette (black ↔ white, blue ↔ light blue, …). A colour picked from the wheel, or
 * one with no counterpart, is kept as it is.
 */
internal fun Color.inPalette(light: List<Color>, dark: List<Color>, palette: List<Color>): Color {
    if (this in palette) return this
    val i = light.indexOf(this).takeIf { it >= 0 } ?: dark.indexOf(this)
    return palette.getOrNull(i) ?: this
}

/**
 * What each of the app's own pen colours for light paper becomes on dark paper, without alpha. Not the
 * user's palettes: after a colour is added or removed, the places in the two no longer belong together.
 */
internal val InksOnDark: Map<Int, Int> = InkColors.zip(InkColorsOnDark) { a, b -> (a.toArgb() and 0xFFFFFF) to (b.toArgb() and 0xFFFFFF) }.toMap()

private val HueColors = listOf(
    Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red,
)

/**
 * The rainbow button after the preset dots. When the current colour came from the wheel, its
 * centre shows that colour and it gets the selection ring.
 */
@Composable
internal fun ColorWheelButton(current: Color, custom: Boolean, size: Dp = 30.dp, ring: Dp? = null, onClick: () -> Unit) {
    val c = Oi.colors
    val r = ring ?: (size * 0.67f)
    Box(
        Modifier
            .hoverName("Pick any colour")
            .size(size)
            .clip(CircleShape)
            .then(if (custom) Modifier.background(c.primarySoft).border(1.5.dp, c.primary, CircleShape) else Modifier)
            .clickable(onClick = onClick)
            .semantics { contentDescription = "Pick any colour" },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(r).background(Brush.sweepGradient(HueColors), CircleShape), contentAlignment = Alignment.Center) {
            if (custom) Box(Modifier.size(r * 0.5f).background(current, CircleShape).border(1.dp, Color.White, CircleShape))
            else Box(Modifier.size(r * 0.4f).background(c.card, CircleShape))
        }
    }
}

/**
 * The colour picker, the same one everywhere: a grid of colours, the wheel or the user's own palettes,
 * a hex or RGB number, the last colours used, and a dropper that picks one off the page. With [opacity]
 * it also sets how see-through the colour is; otherwise the colour given to [onPick] is always solid.
 */
@Composable
internal fun ColorPickerDialog(
    initial: Color, onPick: (Color) -> Unit, onDismiss: () -> Unit,
    title: String = "Pick a colour", confirm: String = "Use colour", opacity: Boolean = false,
) {
    val context = LocalContext.current
    val palettes = LocalPalettes.current
    var hsv by remember { mutableStateOf(ColorValues.hsv(initial.toArgb())) }
    var percent by remember { mutableIntStateOf(if (opacity) ColorValues.percent(initial.toArgb()) else 100) }
    var tab by rememberSaveable { mutableStateOf(lastPickerTab) }
    var touchedWheel by remember { mutableStateOf(false) }
    // What is being typed in a field; the fields follow the colour otherwise.
    var typed by remember { mutableStateOf<Pair<Int, String>?>(null) }
    var screen by remember { mutableStateOf<ScreenPicture?>(null) }
    val solid = ColorValues.rgb(hsv)
    val picked = Color(ColorValues.faded(solid, percent))
    val c = Oi.colors
    val shape = RoundedCornerShape(24.dp)

    fun take(argb: Int) {
        val new = ColorValues.hsv(argb)
        // Greys have no hue of their own: the wheel stays where it was.
        hsv = if (new.sat == 0f) new.copy(hue = hsv.hue) else new
        // A colour picked while it couldn't be seen at all should show.
        if (percent == 0) percent = 100
        typed = null
    }

    screen?.let { picture ->
        EyedropperOverlay(picture, onPick = { take(it.toArgb()); screen = null }, onCancel = { screen = null })
        return
    }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .width(360.dp)
                .shadow(18.dp, shape, ambientColor = Color.Black, spotColor = Color.Black)
                .clip(shape).background(c.card).border(1.dp, c.outline, shape)
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(Modifier.fillMaxWidth().height(34.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = TextStyle(fontFamily = InterDisplayFamily, fontWeight = FontWeight.SemiBold, fontSize = 17.sp), color = c.text, modifier = Modifier.weight(1f))
                Box(
                    Modifier.hoverName("Pick from the page").size(34.dp).clip(CircleShape).background(c.field).clickable {
                        takeScreenPicture(context) { if (it != null) screen = it else Toast.makeText(context, "The page can't be read right now", Toast.LENGTH_SHORT).show() }
                    }.semantics { contentDescription = "Pick from the page" },
                    contentAlignment = Alignment.Center,
                ) { EyedropperIcon(c.textMuted) }
                Spacer(Modifier.width(8.dp))
                Box(Modifier.size(34.dp).clip(CircleShape).background(c.field).clickable(onClick = onDismiss), contentAlignment = Alignment.Center) {
                    SymIcon(Sym.Close, size = 18.dp, tint = c.textMuted, contentDescription = "Close")
                }
            }

            TextSegmented(PickerTabs, tab) { tab = it; lastPickerTab = it }
            // The same height for all three, so nothing below jumps.
            Box(Modifier.fillMaxWidth().height(232.dp), contentAlignment = Alignment.Center) {
                when (tab) {
                    0 -> ColourGrid(solid, Modifier.fillMaxWidth().height(228.dp)) { take(it) }
                    1 -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        HueSaturationWheel(hsv.hue, hsv.sat, hsv.value, Color(solid), Modifier.size(196.dp)) { h, s ->
                            // Picking a hue on a black wheel would do nothing visible: bring the brightness up.
                            hsv = Hsv(h, s, if (!touchedWheel && hsv.value < 0.35f) 1f else hsv.value)
                            if (percent == 0) percent = 100
                            typed = null
                            touchedWheel = true
                        }
                        BrightnessBar(hsv.hue, hsv.sat, hsv.value, Color(solid), Modifier.fillMaxWidth().height(24.dp)) { hsv = hsv.copy(value = it); typed = null }
                    }
                    else -> PaletteTab(solid) { take(it) }
                }
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                NumberField("HEX", "Hex colour", typed?.takeIf { it.first == HEX_FIELD }?.second ?: ColorValues.hex(solid), Modifier.weight(1.9f), KeyboardType.Ascii) { t ->
                    val now = ColorValues.typedHex(t)
                    ColorValues.fromHex(now)?.let { take(it) }
                    typed = HEX_FIELD to now
                }
                val parts = ColorValues.parts(solid)
                listOf("R" to "Red", "G" to "Green", "B" to "Blue").forEachIndexed { i, (short, name) ->
                    NumberField(short, name, typed?.takeIf { it.first == i }?.second ?: "${parts[i]}", Modifier.weight(1f), KeyboardType.Number) { t ->
                        val now = ColorValues.typedPart(t)
                        val (r, g, b) = parts.toMutableList().also { it[i] = now.toIntOrNull() ?: 0 }
                        take(ColorValues.rgb(r, g, b))
                        typed = i to now
                    }
                }
            }

            if (palettes.recents.isNotEmpty()) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Recents", style = SmallStyle, color = c.textMuted, modifier = Modifier.width(58.dp))
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                    palettes.recents.forEach { r -> ColorDot(Color(r), selected = r == solid, size = 25.dp, dot = 19.dp) { take(r) } }
                }
            }

            if (opacity) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                LabelValueRow("Opacity", "$percent%")
                OpacityBar(percent, Color(solid), Modifier.fillMaxWidth().height(26.dp)) { percent = it }
            }

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // Old | new
                Row(Modifier.clip(RoundedCornerShape(12.dp)).border(1.dp, c.outline, RoundedCornerShape(12.dp))) {
                    for (shown in listOf(if (opacity) initial else initial.copy(alpha = 1f), picked)) Canvas(Modifier.size(width = 42.dp, height = 40.dp)) {
                        if (shown.alpha < 1f) drawCheckers(6.dp.toPx(), dark = false)
                        drawRect(shown)
                    }
                }
                Spacer(Modifier.weight(1f))
                DialogPill("Cancel", c.field, c.text, onDismiss)
                DialogPill(confirm, c.primary, c.onPrimary) { palettes.used(solid); onPick(picked); onDismiss() }
            }
        }
    }
}

private val PickerTabs = listOf("Grid", "Spectrum", "Palette")
private const val HEX_FIELD = 9

/** The picker opens on the tab it was left on. */
private var lastPickerTab = 0

/** A small named field for a number, in one `field` box. */
@Composable
private fun NumberField(label: String, name: String, value: String, modifier: Modifier, keyboard: KeyboardType, onChange: (String) -> Unit) {
    val c = Oi.colors
    Row(
        modifier.height(40.dp).clip(RoundedCornerShape(12.dp)).background(c.field).padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.Medium, fontSize = 11.5.sp), color = c.textMuted)
        BasicTextField(
            value = value, onValueChange = onChange, singleLine = true,
            textStyle = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp, color = c.text, textAlign = TextAlign.End),
            cursorBrush = SolidColor(c.primary),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false, keyboardType = keyboard),
            modifier = Modifier.weight(1f).semantics { contentDescription = name },
        )
    }
}

/** All colours of [ColorValues.grid] as one block; slide over it to pick. */
@Composable
private fun ColourGrid(picked: Int, modifier: Modifier, onPick: (Int) -> Unit) {
    val rows = ColorValues.grid
    val latest by rememberUpdatedState(onPick)
    val outline = Oi.colors.outline
    val block = RoundedCornerShape(12.dp)
    Canvas(
        modifier.clip(block).border(1.dp, outline, block).semantics { contentDescription = "Colours" }.trackPointer { p, size ->
            val row = (p.y / size.height * rows.size).toInt().coerceIn(rows.indices)
            val col = (p.x / size.width * ColorValues.GRID_COLUMNS).toInt().coerceIn(0, ColorValues.GRID_COLUMNS - 1)
            latest(rows[row][col])
        },
    ) {
        val w = size.width / ColorValues.GRID_COLUMNS
        val h = size.height / rows.size
        var at: Offset? = null
        rows.forEachIndexed { r, row ->
            row.forEachIndexed { i, argb ->
                // A little over the edge, or hairlines show between them.
                drawRect(Color(argb), Offset(i * w, r * h), androidx.compose.ui.geometry.Size(w + 0.6f, h + 0.6f))
                if (argb == picked && at == null) at = Offset(i * w, r * h)
            }
        }
        at?.let {
            val inset = 1.5.dp.toPx()
            val box = androidx.compose.ui.geometry.Size(w - 2 * inset, h - 2 * inset)
            val corner = androidx.compose.ui.geometry.CornerRadius(3.dp.toPx())
            drawRoundRect(Color.Black.copy(alpha = 0.55f), it + Offset(inset, inset), box, corner, style = Stroke(4.dp.toPx()))
            drawRoundRect(Color.White, it + Offset(inset, inset), box, corner, style = Stroke(2.dp.toPx()))
        }
    }
}

/** The user's palettes, as they edited them. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PaletteTab(picked: Int, onPick: (Int) -> Unit) {
    val palettes = LocalPalettes.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(
            "Ink on light paper" to PaletteId.INK_LIGHT, "Ink on dark paper" to PaletteId.INK_DARK,
            "Table borders" to PaletteId.TABLE_BORDER, "Soft fills" to PaletteId.TABLE_FILL, "Sticky notes" to PaletteId.STICKY,
        ).forEach { (name, id) ->
            Text(name, style = SmallStyle, color = Oi.colors.textMuted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                palettes.colors(id).forEach { col ->
                    val solid = ColorValues.solid(col.toArgb())
                    ColorDot(Color(solid), selected = solid == picked, size = 32.dp, dot = 26.dp) { onPick(solid) }
                }
            }
        }
    }
}

/** Grey squares, the usual way to show "this can be seen through". */
internal fun DrawScope.drawCheckers(cell: Float, dark: Boolean) {
    drawRect(if (dark) Color(0xFF2B2D33) else Color.White)
    val other = if (dark) Color(0xFF3D4048) else Color(0xFFD9DCE3)
    var y = 0f
    var row = 0
    while (y < size.height) {
        var x = if (row % 2 == 0) 0f else cell
        while (x < size.width) {
            drawRect(other, Offset(x, y), androidx.compose.ui.geometry.Size(minOf(cell, size.width - x), minOf(cell, size.height - y)))
            x += cell * 2
        }
        y += cell
        row++
    }
}

/** How opaque [color] is, 0–100 %, over squares that show through it. */
@Composable
internal fun OpacityBar(percent: Int, color: Color, modifier: Modifier, onDone: () -> Unit = {}, onChange: (Int) -> Unit) {
    val latest by rememberUpdatedState(onChange)
    val done by rememberUpdatedState(onDone)
    val outline = Oi.colors.outline
    val card = Oi.colors.card
    Canvas(
        modifier.semantics { contentDescription = "Opacity" }.trackPointer(onUp = { done() }) { p, size ->
            val r = 11.dp.toPx()
            latest(((p.x - r) / (size.width - 2 * r) * 100).roundToInt().coerceIn(0, 100))
        },
    ) {
        val bar = 16.dp.toPx()
        val top = (size.height - bar) / 2
        val solid = color.copy(alpha = 1f)
        val corner = androidx.compose.ui.geometry.CornerRadius(bar / 2)
        val track = androidx.compose.ui.graphics.Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(0f, top, size.width, top + bar, corner)) }
        clipPath(track) {
            inset(0f, top, 0f, size.height - top - bar) { drawCheckers(bar / 2, dark = false) }
            drawRect(Brush.horizontalGradient(listOf(solid.copy(alpha = 0f), solid)), Offset(0f, top), androidx.compose.ui.geometry.Size(size.width, bar))
        }
        drawPath(track, outline, style = Stroke(1.dp.toPx()))
        val r = 11.dp.toPx()
        val at = Offset(r + (size.width - 2 * r) * percent / 100f, size.height / 2)
        drawCircle(card, r, at)
        drawCircle(solid.copy(alpha = percent / 100f), r - 1.dp.toPx(), at)
        drawCircle(Color.Black.copy(alpha = 0.35f), r, at, style = Stroke(1.dp.toPx()))
        drawCircle(Color.White, r - 2.dp.toPx(), at, style = Stroke(3.dp.toPx()))
    }
}

@Composable
private fun DialogPill(label: String, background: Color, foreground: Color, onClick: () -> Unit) {
    Box(
        Modifier.height(42.dp).clip(RoundedCornerShape(21.dp)).background(background).clickable(onClick = onClick).padding(horizontal = 20.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, style = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.SemiBold, fontSize = 14.sp), color = foreground) }
}

/** Calls [onPoint] for the first touch and every move, and [onUp] with the last place when the finger lifts (not when the touch is taken away). */
internal fun Modifier.trackPointer(onUp: (Offset) -> Unit = {}, onPoint: PointerInputScope.(Offset, IntSize) -> Unit) = composed {
    val up by rememberUpdatedState(onUp)
    val point by rememberUpdatedState(onPoint)
    pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown()
            var last = down.position
            this@pointerInput.point(last, size)
            down.consume()
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) { if (!change.isConsumed) up(last); break }
                last = change.position
                this@pointerInput.point(last, size)
                change.consume()
            }
        }
    }
}

@Composable
private fun HueSaturationWheel(hue: Float, sat: Float, value: Float, picked: Color, modifier: Modifier, onChange: (Float, Float) -> Unit) {
    val latest by rememberUpdatedState(onChange)
    Canvas(
        modifier.trackPointer { p, size ->
            val cx = size.width / 2f
            val cy = size.height / 2f
            val r = minOf(cx, cy)
            // Screen y points down, so atan2 runs clockwise, the same way as the sweep gradient.
            var angle = Math.toDegrees(atan2((p.y - cy).toDouble(), (p.x - cx).toDouble())).toFloat()
            if (angle < 0) angle += 360f
            latest(angle, (hypot(p.x - cx, p.y - cy) / r).coerceIn(0f, 1f))
        },
    ) {
        val r = size.minDimension / 2
        drawCircle(Brush.sweepGradient(HueColors, center), r)
        drawCircle(Brush.radialGradient(listOf(Color.White, Color.White.copy(alpha = 0f)), center, r), r)
        if (value < 1f) drawCircle(Color.Black.copy(alpha = 1f - value), r)

        val a = Math.toRadians(hue.toDouble())
        val thumb = Offset(center.x + (cos(a) * sat * r).toFloat(), center.y + (sin(a) * sat * r).toFloat())
        drawCircle(Color.Black.copy(alpha = 0.35f), 12.5.dp.toPx(), thumb, style = Stroke(1.dp.toPx()))
        drawCircle(picked, 11.dp.toPx(), thumb)
        drawCircle(Color.White, 9.5.dp.toPx(), thumb, style = Stroke(3.dp.toPx()))
    }
}

@Composable
private fun BrightnessBar(hue: Float, sat: Float, value: Float, picked: Color, modifier: Modifier, onChange: (Float) -> Unit) {
    val latest by rememberUpdatedState(onChange)
    val full = Color(ColorValues.rgb(Hsv(hue, sat, 1f)))
    val outline = Oi.colors.outline
    Canvas(
        modifier
            .semantics { contentDescription = "Brightness" }
            .trackPointer { p, size -> latest((p.x / size.width).coerceIn(0f, 1f)) },
    ) {
        val h = size.height
        val bar = 16.dp.toPx()
        val top = (h - bar) / 2
        val corner = androidx.compose.ui.geometry.CornerRadius(bar / 2)
        drawRoundRect(Brush.horizontalGradient(listOf(Color.Black, full)), Offset(0f, top), androidx.compose.ui.geometry.Size(size.width, bar), corner)
        drawRoundRect(outline, Offset(0f, top), androidx.compose.ui.geometry.Size(size.width, bar), corner, style = Stroke(1.dp.toPx()))
        val r = 11.dp.toPx()
        val x = (value * size.width).coerceIn(r, size.width - r)
        drawCircle(picked, r, Offset(x, h / 2))
        drawCircle(Color.White, r - 1.5.dp.toPx(), Offset(x, h / 2), style = Stroke(3.dp.toPx()))
    }
}
