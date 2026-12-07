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
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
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
 * The tool settings card (2.0 design: page "Editor", frames "Overlay / Card · …"), opened with the
 * ⚙ (tune) button at the end of a tool's settings bar, or by the Image and Clipboard tools.
 * [ToolSettingsPopup] is the shared frame (icon badge, title, close button) and places the card
 * right beside the button it was opened from; each tool supplies its own content.
 */

/**
 * A card hanging from its anchor (the button it is declared beside): just below it (above it on
 * a bottom toolbar), its left edge lined up with the button; beside it for a toolbar on the left
 * or right edge, its top level with the button. It moves only as far as needed to stay inside
 * the window. Tapping outside or Back closes it.
 */
@Composable
internal fun ToolSettingsPopup(title: String, sym: String, vertical: Boolean, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val density = LocalDensity.current
    val provider = remember(vertical, density) {
        BesideAnchor(vertical, gap = with(density) { 12.dp.roundToPx() }, margin = with(density) { 12.dp.roundToPx() }, pad = with(density) { CardShadowRoom.roundToPx() })
    }
    val maxHeight = (LocalConfiguration.current.screenHeightDp - 24).dp - CardShadowRoom * 2
    val c = Oi.colors
    val shape = RoundedCornerShape(24.dp)
    Popup(popupPositionProvider = provider, onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
        Column(
            Modifier
                .padding(CardShadowRoom)
                .width(360.dp)
                .heightIn(max = maxHeight)
                .shadow(18.dp, shape, ambientColor = Color.Black, spotColor = Color.Black)
                .clip(shape)
                .background(c.card)
                .border(1.dp, c.outline, shape)
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(Modifier.fillMaxWidth().height(34.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(32.dp).clip(RoundedCornerShape(10.dp)).background(c.primarySoft), contentAlignment = Alignment.Center) {
                    SymIcon(sym, size = 18.dp, tint = c.onPrimarySoft)
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    title,
                    style = TextStyle(fontFamily = InterDisplayFamily, fontWeight = FontWeight.SemiBold, fontSize = 17.sp),
                    color = c.text,
                    modifier = Modifier.weight(1f),
                )
                Box(Modifier.size(34.dp).clip(CircleShape).background(c.field).clickable(onClick = onDismiss), contentAlignment = Alignment.Center) {
                    SymIcon(Sym.Close, size = 18.dp, tint = c.textMuted, contentDescription = "Close")
                }
            }
            content()
        }
    }
}

/** Transparent room around the card, so its shadow isn't cut off at the popup's edge. */
private val CardShadowRoom = 24.dp

/** Places the card (whose popup has [pad] of shadow room on every side) next to the anchor. */
private class BesideAnchor(val vertical: Boolean, val gap: Int, val margin: Int, val pad: Int) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        // The card itself, without the shadow room.
        val w = popupContentSize.width - 2 * pad
        val h = popupContentSize.height - 2 * pad
        fun clampX(x: Int) = x.coerceIn(margin, maxOf(margin, windowSize.width - w - margin))
        fun clampY(y: Int) = y.coerceIn(margin, maxOf(margin, windowSize.height - h - margin))
        val card = if (!vertical) {
            // Below a bar in the top half of the screen, above one in the bottom half.
            val y = if (anchorBounds.center.y < windowSize.height / 2) anchorBounds.bottom + gap else anchorBounds.top - gap - h
            IntOffset(clampX(anchorBounds.left), clampY(y))
        } else {
            val x = if (anchorBounds.center.x < windowSize.width / 2) anchorBounds.right + gap else anchorBounds.left - gap - w
            IntOffset(clampX(x), clampY(anchorBounds.top))
        }
        return IntOffset(card.x - pad, card.y - pad)
    }
}

/** Laser colours: bright, so they glow on white and on dark paper (no black: it's light, not ink). */
internal val LaserColors = listOf(
    Color(0xFFFF1744), // red
    Color(0xFFFF6D00), // orange
    Color(0xFFFFD600), // yellow
    Color(0xFF00E676), // green
    Color(0xFF00E5FF), // cyan
    Color(0xFFD500F9), // purple
    Color(0xFFFFFFFF), // white
)

/** The laser pointer's settings card: preview, mode, size, the mode's own slider, colour. */
@Composable
internal fun LaserSettingsContent(laser: LaserSettings, onLaser: (LaserSettings) -> Unit) {
    var pickingColor by remember { mutableStateOf(false) }
    LaserPreview(laser, Modifier.fillMaxWidth().height(108.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        LaserMode.entries.forEach { m ->
            IconTile(m.label, laser.mode == m, Modifier.weight(1f), onClick = { onLaser(laser.copy(mode = m)) }) { tint ->
                LaserModeIcon(m, if (m == LaserMode.DOT) Color(laser.colorArgb) else tint)
            }
        }
    }
    LabelValueRow("Size", laser.size.toString())
    OiSlider((laser.size - 1) / 4f, { onLaser(laser.copy(size = 1 + (it * 4).roundToInt())) }, Modifier.fillMaxWidth(), steps = 3)
    when (laser.mode) {
        LaserMode.DOT -> {}
        LaserMode.LINE -> {
            val r = LaserSettings.TRAIL_MAX - LaserSettings.TRAIL_MIN
            LabelValueRow("Trail length", seconds(laser.trailSeconds))
            OiSlider((laser.trailSeconds - LaserSettings.TRAIL_MIN) / r, { onLaser(laser.copy(trailSeconds = tenths(LaserSettings.TRAIL_MIN + it * r))) }, Modifier.fillMaxWidth(), steps = 17)
        }
        LaserMode.DELAY -> {
            val r = LaserSettings.DELAY_MAX - LaserSettings.DELAY_MIN
            LabelValueRow("Fade-out delay", seconds(laser.fadeDelaySeconds))
            OiSlider((laser.fadeDelaySeconds - LaserSettings.DELAY_MIN) / r, { onLaser(laser.copy(fadeDelaySeconds = tenths(LaserSettings.DELAY_MIN + it * r))) }, Modifier.fillMaxWidth(), steps = 8)
        }
    }
    CardLabel("Colour")
    val current = Color(laser.colorArgb)
    CardColours(LocalPalettes.current.colors(PaletteId.LASER), current, onPick = { onLaser(laser.copy(colorArgb = it.toArgb())) }, onWheel = { pickingColor = true }, edit = PaletteId.LASER)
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
    val grid = Oi.colors.outline
    val path = remember { AndroidPath() }
    Canvas(
        modifier.clip(RoundedCornerShape(16.dp)).background(Oi.colors.bg).border(1.dp, Oi.colors.outline, RoundedCornerShape(16.dp)),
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
