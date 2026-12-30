package io.github.parthkinkar.openink.ui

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
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
 * Colour picker: hue around the wheel, saturation from the centre (white) to the rim, and a
 * brightness bar below. Shows the old and new colour side by side.
 */
@Composable
internal fun ColorPickerDialog(initial: Color, onPick: (Color) -> Unit, onDismiss: () -> Unit, title: String = "Pick a colour", confirm: String = "Use colour") {
    val start = remember { FloatArray(3).also { android.graphics.Color.colorToHSV(initial.toArgb(), it) } }
    var hue by remember { mutableFloatStateOf(start[0]) }
    var sat by remember { mutableFloatStateOf(start[1]) }
    var value by remember { mutableFloatStateOf(start[2]) }
    var touchedWheel by remember { mutableStateOf(false) }
    val picked = Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, value)))
    val hex = "%06X".format(picked.toArgb() and 0xFFFFFF)
    // What is typed in the HEX field; follows the wheel unless it's being typed in.
    var typed by remember { mutableStateOf<String?>(null) }
    val c = Oi.colors
    val shape = RoundedCornerShape(24.dp)

    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .width(360.dp)
                .shadow(18.dp, shape, ambientColor = Color.Black, spotColor = Color.Black)
                .clip(shape).background(c.card).border(1.dp, c.outline, shape)
                .padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(Modifier.fillMaxWidth().height(34.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(32.dp).clip(RoundedCornerShape(10.dp)).background(c.primarySoft), contentAlignment = Alignment.Center) {
                    SymIcon(Sym.Palette, size = 18.dp, tint = c.onPrimarySoft)
                }
                Spacer(Modifier.width(10.dp))
                Text(title, style = TextStyle(fontFamily = InterDisplayFamily, fontWeight = FontWeight.SemiBold, fontSize = 17.sp), color = c.text, modifier = Modifier.weight(1f))
                Box(Modifier.size(34.dp).clip(CircleShape).background(c.field).clickable(onClick = onDismiss), contentAlignment = Alignment.Center) {
                    SymIcon(Sym.Close, size = 18.dp, tint = c.textMuted, contentDescription = "Close")
                }
            }

            HueSaturationWheel(hue, sat, value, picked, Modifier.size(220.dp)) { h, s ->
                hue = h
                sat = s
                typed = null
                // Picking a hue on a black wheel would do nothing visible: bring the brightness up.
                if (!touchedWheel && value < 0.35f) value = 1f
                touchedWheel = true
            }
            LabelValueRow("Brightness", "${(value * 100).roundToInt()}%")
            BrightnessBar(hue, sat, value, picked, Modifier.fillMaxWidth().height(24.dp)) { value = it; typed = null }

            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                // Old | new
                Row(Modifier.clip(RoundedCornerShape(12.dp)).border(1.dp, c.outline, RoundedCornerShape(12.dp))) {
                    Box(Modifier.size(width = 50.dp, height = 40.dp).background(initial))
                    Box(Modifier.size(width = 50.dp, height = 40.dp).background(picked))
                }
                // HEX: shows the colour; type 6 digits to set it.
                Row(
                    Modifier.weight(1f).height(40.dp).clip(RoundedCornerShape(12.dp)).background(c.field).padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("HEX", style = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.Medium, fontSize = 12.sp), color = c.textMuted)
                    Spacer(Modifier.weight(1f))
                    BasicTextField(
                        value = typed ?: "#$hex",
                        onValueChange = { t ->
                            val digits = t.removePrefix("#").uppercase().filter { it in "0123456789ABCDEF" }.take(6)
                            typed = "#$digits"
                            if (digits.length == 6) {
                                val hsv = FloatArray(3)
                                android.graphics.Color.colorToHSV(digits.toInt(16) or 0xFF000000.toInt(), hsv)
                                hue = hsv[0]; sat = hsv[1]; value = hsv[2]
                            }
                        },
                        singleLine = true,
                        textStyle = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = c.text, textAlign = TextAlign.End),
                        cursorBrush = SolidColor(c.primary),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii),
                        modifier = Modifier.width(110.dp).semantics { contentDescription = "Hex colour" },
                    )
                }
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
                DialogPill("Cancel", c.field, c.text, onDismiss)
                DialogPill(confirm, c.primary, c.onPrimary) { onPick(picked); onDismiss() }
            }
        }
    }
}

@Composable
private fun DialogPill(label: String, background: Color, foreground: Color, onClick: () -> Unit) {
    Box(
        Modifier.height(42.dp).clip(RoundedCornerShape(21.dp)).background(background).clickable(onClick = onClick).padding(horizontal = 20.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, style = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.SemiBold, fontSize = 14.sp), color = foreground) }
}

/** Calls [onPoint] for the first touch and every move until the finger lifts. */
private fun Modifier.trackPointer(onPoint: (Offset, IntSize) -> Unit) = pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown()
        onPoint(down.position, size)
        down.consume()
        while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            if (!change.pressed) break
            onPoint(change.position, size)
            change.consume()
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
    val full = Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, 1f)))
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
