package io.github.parthkinkar.openink.ui

import android.graphics.Path as AndroidPath
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import io.github.parthkinkar.openink.canvas.LaserMode
import io.github.parthkinkar.openink.canvas.LaserPainter
import io.github.parthkinkar.openink.canvas.LaserSettings
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/*
 * The tool settings card: opened with the ⚙ (tune) button at the end of a tool's settings bar.
 * [ToolSettingsPopup] is the shared frame (title, close button, placement next to the bar); each
 * tool supplies its own content. The laser pointer is the first tool that has one.
 */

/**
 * A card next to its anchor (the button it is declared beside): below or above a horizontal bar,
 * beside a vertical one, always inside the window. Tapping outside or Back closes it.
 */
@Composable
internal fun ToolSettingsPopup(title: String, vertical: Boolean, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val provider = remember(vertical, density) {
        NextToAnchor(vertical, gap = with(density) { 10.dp.roundToPx() }, margin = with(density) { 12.dp.roundToPx() })
    }
    val maxHeight = (LocalConfiguration.current.screenHeightDp - 24).dp
    Popup(popupPositionProvider = provider, onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            tonalElevation = 3.dp,
            shadowElevation = 8.dp,
            modifier = Modifier.width(360.dp).heightIn(max = maxHeight),
        ) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 14.dp)) {
                Box(Modifier.fillMaxWidth().height(40.dp)) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.align(Alignment.Center),
                    )
                    BarButton(
                        onClick = onDismiss,
                        modifier = Modifier.align(Alignment.CenterEnd)
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape),
                    ) {
                        Icon(Icons.Outlined.Close, contentDescription = "Close")
                    }
                }
                Spacer(Modifier.height(10.dp))
                content()
            }
        }
    }
}

private class NextToAnchor(val vertical: Boolean, val gap: Int, val margin: Int) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val w = popupContentSize.width
        val h = popupContentSize.height
        fun clampX(x: Int) = x.coerceIn(margin, maxOf(margin, windowSize.width - w - margin))
        fun clampY(y: Int) = y.coerceIn(margin, maxOf(margin, windowSize.height - h - margin))
        return if (!vertical) {
            // Below a bar in the top half of the screen, above one in the bottom half.
            val y = if (anchorBounds.center.y < windowSize.height / 2) anchorBounds.bottom + gap else anchorBounds.top - gap - h
            IntOffset(clampX(anchorBounds.center.x - w / 2), clampY(y))
        } else {
            val x = if (anchorBounds.center.x < windowSize.width / 2) anchorBounds.right + gap else anchorBounds.left - gap - w
            IntOffset(clampX(x), clampY(anchorBounds.center.y - h / 2))
        }
    }
}

/** Laser colours: bright, so they glow on white and on dark paper. */
internal val LaserColors = listOf(
    Color(0xFFFF1744), // red
    Color(0xFFFF6D00), // orange
    Color(0xFFFFD600), // yellow
    Color(0xFF00E676), // green
    Color(0xFF00E5FF), // cyan
    Color(0xFFD500F9), // purple
    Color(0xFFFFFFFF), // white
    Color(0xFF000000), // black
)

/** The laser pointer's settings card: preview, mode, size, the mode's own slider, colour. */
@Composable
internal fun LaserSettingsContent(laser: LaserSettings, onLaser: (LaserSettings) -> Unit) {
    var pickingColor by remember { mutableStateOf(false) }
    LaserPreview(laser, Modifier.fillMaxWidth().height(150.dp))
    Spacer(Modifier.height(14.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        LaserMode.entries.forEach { m ->
            ModeCard(m, selected = laser.mode == m, modifier = Modifier.weight(1f)) { onLaser(laser.copy(mode = m)) }
        }
    }
    Spacer(Modifier.height(14.dp))
    SliderRow("Size", laser.size.toString(), laser.size.toFloat(), 1f..5f, steps = 3) {
        onLaser(laser.copy(size = it.roundToInt()))
    }
    when (laser.mode) {
        LaserMode.DOT -> {}
        LaserMode.LINE -> SliderRow(
            "Trail length", seconds(laser.trailSeconds), laser.trailSeconds,
            LaserSettings.TRAIL_MIN..LaserSettings.TRAIL_MAX, steps = 17,
        ) { onLaser(laser.copy(trailSeconds = tenths(it))) }
        LaserMode.DELAY -> SliderRow(
            "Fade-out delay", seconds(laser.fadeDelaySeconds), laser.fadeDelaySeconds,
            LaserSettings.DELAY_MIN..LaserSettings.DELAY_MAX, steps = 8,
        ) { onLaser(laser.copy(fadeDelaySeconds = tenths(it))) }
    }
    Spacer(Modifier.height(8.dp))
    Text("Colour", style = MaterialTheme.typography.titleSmall)
    Spacer(Modifier.height(10.dp))
    val current = Color(laser.colorArgb)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        LaserColors.forEach { c -> ColorDot(c, selected = c == current, size = 30.dp) { onLaser(laser.copy(colorArgb = c.toArgb())) } }
        ColorWheelButton(current, custom = current !in LaserColors, size = 30.dp) { pickingColor = true }
    }
    Spacer(Modifier.height(6.dp))
    if (pickingColor) {
        ColorPickerDialog(
            initial = current,
            onPick = { onLaser(laser.copy(colorArgb = it.toArgb())) },
            onDismiss = { pickingColor = false },
            title = "Laser colour",
        )
    }
}

private fun seconds(s: Float) = "%.1f s".format(s)
private fun tenths(s: Float) = (s * 10).roundToInt() / 10f

@Composable
private fun SliderRow(label: String, value: String, current: Float, range: ClosedFloatingPointRange<Float>, steps: Int, onChange: (Float) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        Box(
            Modifier.clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                .padding(horizontal = 14.dp, vertical = 6.dp),
        ) { Text(value, style = MaterialTheme.typography.labelLarge) }
    }
    Slider(value = current, onValueChange = onChange, valueRange = range, steps = steps)
}

@Composable
private fun ModeCard(mode: LaserMode, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier
            .clip(shape)
            .then(
                if (selected) Modifier.background(primary.copy(alpha = 0.16f)).border(2.dp, primary, shape)
                else Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape),
            )
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        LaserModeIcon(mode, if (selected) primary else MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.height(6.dp))
        Text(mode.label, style = MaterialTheme.typography.labelLarge, color = if (selected) primary else MaterialTheme.colorScheme.onSurface)
    }
}

/** Dot: a dot. Line: a trail thinning to the left. Delay: an even line that fades at its end. */
@Composable
internal fun LaserModeIcon(mode: LaserMode, color: Color, size: Dp = 22.dp) {
    Canvas(Modifier.size(size)) {
        val y = this.size.height / 2
        val w = this.size.width
        val s = 2.dp.toPx()
        when (mode) {
            LaserMode.DOT -> drawCircle(color, radius = s * 1.3f, center = Offset(w / 2, y))
            LaserMode.LINE -> {
                val n = 8
                for (i in 0 until n) {
                    val x0 = w * (0.1f + 0.8f * i / n)
                    val x1 = w * (0.1f + 0.8f * (i + 1) / n)
                    drawLine(color.copy(alpha = 0.3f + 0.7f * (i + 1) / n), Offset(x0, y), Offset(x1, y), strokeWidth = s * (0.4f + 0.8f * (i + 1) / n), cap = StrokeCap.Round)
                }
                drawCircle(color, radius = s * 1.1f, center = Offset(w * 0.9f, y))
            }
            LaserMode.DELAY -> {
                drawLine(color, Offset(w * 0.1f, y), Offset(w * 0.6f, y), strokeWidth = s * 1.3f, cap = StrokeCap.Round)
                drawLine(color.copy(alpha = 0.35f), Offset(w * 0.72f, y), Offset(w * 0.9f, y), strokeWidth = s * 1.3f, cap = StrokeCap.Round)
            }
        }
    }
}

/** Live demo of the laser as set: moves along a figure eight (dot, line) or draws, waits and fades (delay). */
@Composable
private fun LaserPreview(laser: LaserSettings, modifier: Modifier) {
    var now by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        val start = withFrameMillis { it }
        while (true) withFrameMillis { now = it - start }
    }
    val grid = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
    val path = remember { AndroidPath() }
    Canvas(
        modifier.clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainerLowest),
    ) {
        dottedGrid(grid)
        val r = laser.radiusDp * density
        val color = laser.colorArgb
        val w = size.width
        val h = size.height
        drawIntoCanvas { c ->
            val canvas = c.nativeCanvas
            when (laser.mode) {
                LaserMode.DOT, LaserMode.LINE -> {
                    // Figure eight, one loop every 3.2 s.
                    fun x(t: Float) = w / 2 + w * 0.32f * sin(t * 2 * PI.toFloat() / 3.2f)
                    fun y(t: Float) = h / 2 + h * 0.26f * sin(t * 4 * PI.toFloat() / 3.2f)
                    val t = now / 1000f
                    if (laser.mode == LaserMode.LINE) {
                        val n = (laser.trailSeconds * 60).toInt().coerceAtLeast(2)
                        val xs = FloatArray(n); val ys = FloatArray(n); val f = FloatArray(n)
                        for (i in 0 until n) {
                            val age = laser.trailSeconds * (n - 1 - i) / (n - 1)
                            xs[i] = x(t - age); ys[i] = y(t - age); f[i] = 1f - age / laser.trailSeconds
                        }
                        LaserPainter.drawComet(canvas, xs, ys, f, n, r, color)
                    }
                    LaserPainter.drawDot(canvas, x(t), y(t), r, color)
                }
                LaserMode.DELAY -> {
                    // Draw a wave for 1.6 s, wait the delay, fade, pause, repeat.
                    val drawMs = 1600L
                    val cycle = drawMs + (laser.fadeDelaySeconds * 1000).toLong() + LaserPainter.FADE_MS + 500
                    val t = now % cycle
                    val progress = (t.toFloat() / drawMs).coerceAtMost(1f)
                    val n = (progress * 60).toInt() + 1
                    val xs = FloatArray(n); val ys = FloatArray(n)
                    for (i in 0 until n) {
                        val u = progress * i / maxOf(1, n - 1)
                        xs[i] = w * (0.15f + 0.7f * u)
                        ys[i] = h / 2 + h * 0.22f * sin(u * 2 * PI.toFloat())
                    }
                    val fadeStart = drawMs + (laser.fadeDelaySeconds * 1000).toLong()
                    val alpha = if (t < fadeStart) 1f else 1f - (t - fadeStart).toFloat() / LaserPainter.FADE_MS
                    LaserPainter.smoothPath(xs, ys, n, path)
                    LaserPainter.drawLine(canvas, path, r, color, alpha)
                    if (progress < 1f) LaserPainter.drawDot(canvas, xs[n - 1], ys[n - 1], r, color)
                }
            }
        }
    }
}

private fun DrawScope.dottedGrid(color: Color) {
    val step = 28.dp.toPx()
    var y = step / 2
    var row = 0
    while (y < size.height) {
        var x = if (row % 2 == 0) step / 2 else step
        while (x < size.width) {
            drawCircle(color, radius = 1.dp.toPx(), center = Offset(x, y))
            x += step
        }
        y += step
        row++
    }
}
