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

private val AnglePresets = listOf(0, 15, 30, 45, 60, 90, 120, 135, 150, 180)

/** The ruler's angle, live; tap for preset angles or to type one. */
@Composable
internal fun RulerAngleButton(angle: Float, onAngle: (Float) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    var typing by remember { mutableStateOf(false) }
    Box {
        Text(
            "${normalizeDeg(angle).roundToInt() % 360}°",
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { menu = true }.padding(horizontal = 8.dp, vertical = 8.dp),
        )
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            AnglePresets.forEach { a ->
                DropdownMenuItem(text = { Text("$a°") }, onClick = { onAngle(a.toFloat()); menu = false })
            }
            DropdownMenuItem(text = { Text("Custom…") }, onClick = { menu = false; typing = true })
        }
    }
    if (typing) {
        var text by remember { mutableStateOf(normalizeDeg(angle).roundToInt().toString()) }
        val value = text.replace(',', '.').toFloatOrNull()
        AlertDialog(
            onDismissRequest = { typing = false },
            title = { Text("Ruler angle") },
            text = {
                OutlinedTextField(
                    value = text, onValueChange = { text = it.take(6) },
                    label = { Text("Degrees (0–359)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
            },
            confirmButton = {
                TextButton(enabled = value != null, onClick = { value?.let { onAngle(normalizeDeg(it)) }; typing = false }) { Text("Set") }
            },
            dismissButton = { TextButton(onClick = { typing = false }) { Text("Cancel") } },
        )
    }
}

/** The ruler's settings card: kind, then that kind's options. */
@Composable
internal fun RulerSettingsContent(ruler: RulerState, onRuler: (RulerState) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        RulerKind.entries.forEach { k ->
            KindCard(k, selected = ruler.kind == k, modifier = Modifier.weight(1f)) { onRuler(ruler.copy(kind = k)) }
        }
    }
    Spacer(Modifier.height(12.dp))
    @Composable
    fun units() = OptionRow("Ruler units") {
        TextSegmented(listOf("Metric", "Imperial"), if (ruler.imperial) 1 else 0) { onRuler(ruler.copy(imperial = it == 1)) }
    }
    when (ruler.kind) {
        RulerKind.STRAIGHT -> units()
        RulerKind.PROTRACTOR -> OptionRow("Angles") {
            TextSegmented(listOf("180°", "360°"), if (ruler.fullCircle) 1 else 0) { onRuler(ruler.copy(fullCircle = it == 1)) }
        }
        RulerKind.TRIANGLE -> {
            units()
            OptionRow("Angles") {
                TextSegmented(
                    listOf("60° 30°", "45° 45°", "30° 60°"), TriangleAngles.entries.indexOf(ruler.triangle),
                ) { onRuler(ruler.copy(triangle = TriangleAngles.entries[it])) }
            }
            OptionRow("Fix size") {
                Switch(checked = ruler.fixedSize, onCheckedChange = { onRuler(ruler.copy(fixedSize = it)) })
            }
        }
    }
    Spacer(Modifier.height(4.dp))
    Text(
        if (ruler.resizable) "One finger moves it; two fingers turn and resize it."
        else "One finger moves it; two fingers turn it. Pinch in to put it away.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(6.dp))
}

@Composable
private fun KindCard(kind: RulerKind, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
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
        RulerKindIcon(kind, if (selected) primary else MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.height(6.dp))
        Text(kind.label, style = MaterialTheme.typography.labelLarge, color = if (selected) primary else MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun OptionRow(label: String, content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        content()
    }
}

/** Joined text buttons, one picked. */
@Composable
private fun TextSegmented(labels: List<String>, selected: Int, onPick: (Int) -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    val outline = MaterialTheme.colorScheme.outline
    Row(Modifier.height(40.dp).clip(shape).border(1.dp, outline, shape)) {
        labels.forEachIndexed { i, l ->
            if (i > 0) VerticalDivider(color = outline)
            Box(
                Modifier.fillMaxHeight()
                    .background(if (i == selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                    .clickable { onPick(i) }
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    l, style = MaterialTheme.typography.labelLarge,
                    color = if (i == selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}
