package io.github.parthkinkar.openink.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import io.github.parthkinkar.openink.canvas.WidthKind
import io.github.parthkinkar.openink.canvas.WidthPresets
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * The three width circles of a tool. Tapping one picks it; tapping the picked one again opens a
 * slider with − / + that changes that circle's number.
 */
@Composable
internal fun WidthDots(kind: WidthKind, presets: WidthPresets, vertical: Boolean, onChange: (WidthPresets) -> Unit) {
    var editing by remember { mutableStateOf(false) }
    val gapPx = with(LocalDensity.current) { 12.dp.roundToPx() }
    presets.values.forEachIndexed { i, width ->
        val selected = i == presets.selected
        Box {
            WidthDot(kind, width, selected) {
                if (selected) editing = true else onChange(presets.copy(selected = i))
            }
            if (selected && editing) {
                Popup(
                    popupPositionProvider = remember(vertical, gapPx) { BesideBar(vertical, gapPx) },
                    onDismissRequest = { editing = false },
                    properties = PopupProperties(focusable = true),
                ) {
                    WidthSlider(kind, width) { onChange(presets.withCurrent(it)) }
                }
            }
        }
    }
}

/** A circle whose size follows its width (9 dp = the tool's middle preset). */
@Composable
private fun WidthDot(kind: WidthKind, width: Float, selected: Boolean, onClick: () -> Unit) {
    val dot = (9f * (width / kind.defaults[1]).pow(0.8f)).coerceIn(3f, 20f).dp
    Box(
        Modifier
            .size(26.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .background(if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else Color.Transparent)
            .semantics { contentDescription = "Width ${formatWidth(width)} pt" + if (selected) ": tap to change" else "" },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(dot).background(MaterialTheme.colorScheme.onSurface, CircleShape))
    }
}

@Composable
private fun WidthSlider(kind: WidthKind, width: Float, onWidth: (Float) -> Unit) {
    val range = kind.max - kind.min
    // The slider is quadratic: fine widths, where small differences matter, get most of its length.
    val position = sqrt(((width - kind.min) / range).coerceIn(0f, 1f))
    fun snap(v: Float) = ((v / kind.step).roundToInt() * kind.step).coerceIn(kind.min, kind.max)
    // − and + go to the next step above or below, also from a value between steps (1.35 → 1.3 / 1.4).
    fun down() = ((ceil(width / kind.step - 0.01f) - 1) * kind.step).coerceIn(kind.min, kind.max)
    fun up() = ((floor(width / kind.step + 0.01f) + 1) * kind.step).coerceIn(kind.min, kind.max)

    Surface(shape = RoundedCornerShape(22.dp), tonalElevation = 3.dp, shadowElevation = 8.dp) {
        Row(Modifier.padding(horizontal = 6.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            BarButton(onClick = { onWidth(down()) }, enabled = width > kind.min) {
                Icon(Icons.Outlined.Remove, contentDescription = "Thinner")
            }
            Slider(
                value = position,
                onValueChange = { onWidth(snap(kind.min + range * it * it)) },
                modifier = Modifier.width(240.dp),
            )
            BarButton(onClick = { onWidth(up()) }, enabled = width < kind.max) {
                Icon(Icons.Outlined.Add, contentDescription = "Thicker")
            }
            Text(
                "${formatWidth(width)} pt",
                style = MaterialTheme.typography.labelLarge,
                textAlign = TextAlign.End,
                modifier = Modifier.width(64.dp).padding(end = 8.dp),
            )
        }
    }
}

/** "1.35", "2.4", "11": up to two decimals, without trailing zeros. */
private fun formatWidth(width: Float) = String.format(Locale.US, "%.2f", width).trimEnd('0').trimEnd('.')

/** Next to the tool-settings bar, on whichever side of it has room (it can sit on any screen edge). */
private class BesideBar(private val vertical: Boolean, private val gap: Int) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val maxX = (windowSize.width - popupContentSize.width).coerceAtLeast(0)
        val maxY = (windowSize.height - popupContentSize.height).coerceAtLeast(0)
        return if (vertical) {
            val x = if (anchorBounds.center.x < windowSize.width / 2) anchorBounds.right + gap else anchorBounds.left - gap - popupContentSize.width
            IntOffset(x.coerceIn(0, maxX), (anchorBounds.center.y - popupContentSize.height / 2).coerceIn(0, maxY))
        } else {
            val y = if (anchorBounds.center.y < windowSize.height / 2) anchorBounds.bottom + gap else anchorBounds.top - gap - popupContentSize.height
            IntOffset((anchorBounds.center.x - popupContentSize.width / 2).coerceIn(0, maxX), y.coerceIn(0, maxY))
        }
    }
}
