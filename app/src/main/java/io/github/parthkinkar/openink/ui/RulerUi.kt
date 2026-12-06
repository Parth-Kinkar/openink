package io.github.parthkinkar.openink.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.width
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.window.Popup
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.sp
import androidx.compose.ui.draw.shadow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.parthkinkar.openink.canvas.RulerKind
import io.github.parthkinkar.openink.canvas.RulerState
import io.github.parthkinkar.openink.canvas.TriangleAngles
import io.github.parthkinkar.openink.canvas.normalizeDeg
import kotlin.math.roundToInt

/** The icon of a ruler kind. */
@Composable
internal fun RulerKindIcon(kind: RulerKind, color: Color) = when (kind) {
    RulerKind.STRAIGHT -> StraightEdgeIcon(color)
    RulerKind.PROTRACTOR -> ProtractorIcon(color)
    RulerKind.TRIANGLE -> TriangleIcon(color)
}

/**
 * The ruler's angle, live; tap it for a slider like the pen's width (0–360°, − and + one degree),
 * next to the bar. The ruler turns while sliding.
 */
@Composable
internal fun RulerAngleButton(angle: Float, vertical: Boolean, onAngle: (Float) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val gapPx = with(LocalDensity.current) { (-4).dp.roundToPx() }
    val deg = normalizeDeg(angle).roundToInt() % 360
    Box {
        BarPill("$deg°", null, "Ruler angle $deg degrees: tap to change", onClick = { open = !open })
        if (open) {
            Popup(
                popupPositionProvider = remember(vertical, gapPx) { BesideBar(vertical, gapPx) },
                onDismissRequest = { open = false },
                properties = PopupProperties(focusable = true),
            ) {
                val c = Oi.colors
                val shape = RoundedCornerShape(22.dp)
                Row(
                    Modifier.padding(16.dp).height(44.dp)
                        .shadow(10.dp, shape, ambientColor = Color.Black, spotColor = Color.Black)
                        .clip(shape).background(c.card).border(1.dp, c.outline, shape)
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SmallRoundButton(Sym.Remove, "One degree less", size = 32.dp) { onAngle(normalizeDeg(deg - 1f)) }
                    OiSlider(deg / 360f, { onAngle(normalizeDeg((it * 360f).roundToInt().toFloat())) }, Modifier.width(220.dp))
                    SmallRoundButton(Sym.Add, "One degree more", size = 32.dp) { onAngle(normalizeDeg(deg + 1f)) }
                    Box(
                        Modifier.height(32.dp).width(56.dp).clip(RoundedCornerShape(16.dp)).background(c.field),
                        contentAlignment = Alignment.Center,
                    ) { Text("$deg°", style = CardLabelStyle.copy(fontSize = 12.5.sp), color = c.text) }
                }
            }
        }
    }
}

/** The ruler's settings card: kind, then that kind's options. */
@Composable
internal fun RulerSettingsContent(ruler: RulerState, onRuler: (RulerState) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        RulerKind.entries.forEach { k ->
            IconTile(k.label, ruler.kind == k, Modifier.weight(1f), height = 58.dp, onClick = { onRuler(ruler.copy(kind = k)) }) { tint -> RulerKindIcon(k, tint) }
        }
    }
    @Composable
    fun units() = SettingRow("Ruler units", strong = false) {
        TextSegmented(listOf("Metric", "Imperial"), if (ruler.imperial) 1 else 0) { onRuler(ruler.copy(imperial = it == 1)) }
    }
    when (ruler.kind) {
        RulerKind.STRAIGHT -> units()
        RulerKind.PROTRACTOR -> SettingRow("Angles", strong = false) {
            TextSegmented(listOf("180°", "360°"), if (ruler.fullCircle) 1 else 0) { onRuler(ruler.copy(fullCircle = it == 1)) }
        }
        RulerKind.TRIANGLE -> {
            units()
            SettingRow("Angles", strong = false) {
                TextSegmented(
                    listOf("60° 30°", "45° 45°", "30° 60°"), TriangleAngles.entries.indexOf(ruler.triangle),
                ) { onRuler(ruler.copy(triangle = TriangleAngles.entries[it])) }
            }
            SwitchRow("Fix size", on = ruler.fixedSize) { onRuler(ruler.copy(fixedSize = it)) }
        }
    }
    CardHint(
        if (ruler.resizable) "One finger moves it; two fingers turn and resize it."
        else "One finger moves it; two fingers turn it. Pinch in to put it away.",
    )
}
