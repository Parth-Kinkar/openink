package io.github.parthkinkar.openink.ui

import androidx.compose.foundation.Canvas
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

/** Pen palette for the paper colour under the pen. */
internal fun inkPaletteFor(paperArgb: Int) = if (isDarkPaper(paperArgb)) InkColorsOnDark else InkColors

/**
 * When the palette switches, a preset colour moves to its counterpart (black ↔ white, blue ↔ light
 * blue, …). A colour picked from the wheel is kept as it is.
 */
internal fun Color.inPalette(palette: List<Color>): Color {
    val i = InkColors.indexOf(this).takeIf { it >= 0 } ?: InkColorsOnDark.indexOf(this)
    return if (i >= 0) palette[i] else this
}

private val HueColors = listOf(
    Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red,
)

/**
 * The rainbow button after the preset dots. When the current colour came from the wheel, its
 * centre shows that colour and it gets the selection ring.
 */
@Composable
internal fun ColorWheelButton(current: Color, custom: Boolean, size: Dp = 26.dp, onClick: () -> Unit) {
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .semantics { contentDescription = "Pick any colour" }
            .then(if (custom) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, CircleShape) else Modifier)
            .padding(size / 6.5f)
            .background(Brush.sweepGradient(HueColors), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (custom) {
            Box(Modifier.size(size / 2.9f).background(current, CircleShape).border(1.dp, Color.White, CircleShape))
        }
    }
}

/**
 * Colour picker: hue around the wheel, saturation from the centre (white) to the rim, and a
 * brightness bar below. Shows the old and new colour side by side.
 */
@Composable
internal fun ColorPickerDialog(initial: Color, onPick: (Color) -> Unit, onDismiss: () -> Unit, title: String = "Pick a colour") {
    val start = remember { FloatArray(3).also { android.graphics.Color.colorToHSV(initial.toArgb(), it) } }
    var hue by remember { mutableFloatStateOf(start[0]) }
    var sat by remember { mutableFloatStateOf(start[1]) }
    var value by remember { mutableFloatStateOf(start[2]) }
    var touchedWheel by remember { mutableStateOf(false) }
    val picked = Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, value)))

    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(24.dp), tonalElevation = 3.dp) {
            Column(
                Modifier.padding(24.dp).width(300.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.fillMaxWidth())

                HueSaturationWheel(hue, sat, value, Modifier.size(240.dp)) { h, s ->
                    hue = h
                    sat = s
                    // Picking a hue on a black wheel would do nothing visible: bring the brightness up.
                    if (!touchedWheel && value < 0.35f) value = 1f
                    touchedWheel = true
                }
                BrightnessBar(hue, sat, value, Modifier.fillMaxWidth().height(32.dp)) { value = it }

                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    // Old | new
                    Row(Modifier.clip(RoundedCornerShape(12.dp)).border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))) {
                        Box(Modifier.size(width = 44.dp, height = 36.dp).background(initial))
                        Box(Modifier.size(width = 44.dp, height = 36.dp).background(picked))
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(
                        "#%06X".format(picked.toArgb() and 0xFFFFFF),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                    Button(onClick = { onPick(picked); onDismiss() }) { Text("Use colour") }
                }
            }
        }
    }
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
private fun HueSaturationWheel(hue: Float, sat: Float, value: Float, modifier: Modifier, onChange: (Float, Float) -> Unit) {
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
        drawCircle(Color.Black.copy(alpha = 0.5f), 12.dp.toPx(), thumb, style = Stroke(2.dp.toPx()))
        drawCircle(Color.White, 10.dp.toPx(), thumb, style = Stroke(3.dp.toPx()))
    }
}

@Composable
private fun BrightnessBar(hue: Float, sat: Float, value: Float, modifier: Modifier, onChange: (Float) -> Unit) {
    val latest by rememberUpdatedState(onChange)
    val full = Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, 1f)))
    Canvas(
        modifier
            .semantics { contentDescription = "Brightness" }
            .trackPointer { p, size -> latest((p.x / size.width).coerceIn(0f, 1f)) },
    ) {
        val h = size.height
        val barTop = h * 0.2f
        drawRoundRect(
            Brush.horizontalGradient(listOf(Color.Black, full)),
            topLeft = Offset(0f, barTop),
            size = androidx.compose.ui.geometry.Size(size.width, h - 2 * barTop),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(h / 2),
        )
        val x = (value * size.width).coerceIn(h / 2, size.width - h / 2)
        drawCircle(Color.Black.copy(alpha = 0.5f), h / 2 - 1.dp.toPx(), Offset(x, h / 2), style = Stroke(2.dp.toPx()))
        drawCircle(Color.White, h / 2 - 3.dp.toPx(), Offset(x, h / 2), style = Stroke(3.dp.toPx()))
    }
}
