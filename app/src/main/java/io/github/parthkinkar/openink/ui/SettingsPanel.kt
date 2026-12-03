package io.github.parthkinkar.openink.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DragIndicator
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import io.github.parthkinkar.openink.settings.AppSettings
import io.github.parthkinkar.openink.settings.SettingsRepository
import io.github.parthkinkar.openink.settings.ThemeMode
import io.github.parthkinkar.openink.settings.ToolId
import io.github.parthkinkar.openink.settings.ToolbarPosition

/**
 * Settings, shown as a panel over the current screen (so an open notebook stays open behind it).
 * Every change is saved immediately.
 */
@Composable
fun SettingsPanel(settings: AppSettings, repo: SettingsRepository, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.4f))
            // Tapping outside the panel closes it.
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClose),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            tonalElevation = 2.dp,
            shadowElevation = 12.dp,
            modifier = Modifier
                .widthIn(max = 620.dp)
                .fillMaxWidth(0.92f)
                .fillMaxHeight(0.9f)
                // Swallow taps so they don't reach the scrim behind.
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
        ) {
            Column {
                Row(Modifier.padding(start = 24.dp, end = 8.dp, top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Settings", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                    IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, contentDescription = "Close settings") }
                }
                Column(
                    Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 24.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Section("Appearance")
                    Text("Theme", style = MaterialTheme.typography.bodyLarge)
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        ThemeMode.entries.forEachIndexed { i, mode ->
                            SegmentedButton(
                                selected = settings.theme == mode,
                                onClick = { repo.setTheme(mode) },
                                shape = SegmentedButtonDefaults.itemShape(i, ThemeMode.entries.size),
                            ) { Text(mode.label) }
                        }
                    }
                    Hint("System follows your tablet's dark-mode setting. Paper keeps its colour; to read and write on dark paper, use the moon button inside a notebook.")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Darken pictures in night mode", style = MaterialTheme.typography.bodyLarge)
                            Hint("Off: inserted pictures keep their real colours. Pictures that are part of an imported PDF page are always darkened with the page.")
                        }
                        Switch(checked = settings.nightInvertPictures, onCheckedChange = repo::setNightInvertPictures)
                    }

                    Spacer(Modifier.height(12.dp))
                    Section("Screen")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Keep the screen awake", style = MaterialTheme.typography.bodyLarge)
                            Hint("While a notebook or canvas is open (view-only too), the tablet doesn't dim or lock by itself. The library behaves as usual. Uses more battery.")
                        }
                        Switch(checked = settings.keepScreenOn, onCheckedChange = repo::setKeepScreenOn)
                    }

                    Spacer(Modifier.height(12.dp))
                    Section("Toolbar")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Position", style = MaterialTheme.typography.bodyLarge)
                            Hint("Where the editor toolbar sits on the screen.")
                        }
                        PositionDropdown(settings.toolbarPosition, repo::setToolbarPosition)
                    }

                    Spacer(Modifier.height(4.dp))
                    Text("Tools", style = MaterialTheme.typography.bodyLarge)
                    Hint("Drag the handle to reorder. Switch a tool off to hide it from the toolbar.")
                    ToolList(settings, repo)
                    TextButton(onClick = repo::resetToolbar) { Text("Reset toolbar to default") }

                    Spacer(Modifier.height(12.dp))
                    Section("Pen and eraser")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Back to the pen after erasing", style = MaterialTheme.typography.bodyLarge)
                            Hint("When you lift the pen or finger after using the eraser tool, the pen (or the highlighter, if you came from it) is selected again. The pen's eraser end and side button never change the tool.")
                        }
                        Switch(checked = settings.eraserBackToPen, onCheckedChange = repo::setEraserBackToPen)
                    }

                    Spacer(Modifier.height(12.dp))
                    Section("Handwriting")
                    AiSettings(settings)

                    Spacer(Modifier.height(12.dp))
                    Section("Google Drive")
                    DriveSyncSettings()

                    Spacer(Modifier.height(12.dp))
                    Section("About")
                    val context = androidx.compose.ui.platform.LocalContext.current
                    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
                    Hint("Openink $version. Free and open source (GPL-3.0). Your notes are stored on this tablet, and in your Google Drive only if you connect it.")
                    UpdateSettings(settings, repo)
                    Spacer(Modifier.height(16.dp))
                }
            }
        }
    }
}

@Composable
private fun Section(title: String) {
    Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun PositionDropdown(current: ToolbarPosition, onPick: (ToolbarPosition) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }) {
            Text(current.label)
            Spacer(Modifier.width(4.dp))
            Icon(Icons.Outlined.ExpandMore, null)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            ToolbarPosition.entries.forEach { p ->
                DropdownMenuItem(
                    text = { Text(p.label, color = if (p == current) MaterialTheme.colorScheme.primary else Color.Unspecified) },
                    onClick = { onPick(p); open = false },
                )
            }
        }
    }
}

/** Reorderable list of tools: drag a row by its handle; the switch shows or hides the tool. */
@Composable
private fun ToolList(settings: AppSettings, repo: SettingsRepository) {
    var order by remember(settings.toolOrder) { mutableStateOf(settings.toolOrder) }
    var dragging by remember { mutableStateOf<ToolId?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    val rowHeight = 56.dp
    val rowPx = with(LocalDensity.current) { rowHeight.toPx() }
    val visibleCount = settings.toolOrder.count { it !in settings.hiddenTools }

    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column {
            order.forEachIndexed { index, tool ->
                key(tool) {
                    val isDragged = dragging == tool
                    val hidden = tool in settings.hiddenTools
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(rowHeight)
                            .zIndex(if (isDragged) 1f else 0f)
                            .graphicsLayer { translationY = if (isDragged) dragOffset else 0f }
                            .background(if (isDragged) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent, RoundedCornerShape(12.dp))
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Outlined.DragIndicator,
                            contentDescription = "Drag to reorder ${tool.label}",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .size(40.dp)
                                .padding(8.dp)
                                .pointerInput(tool) {
                                    detectDragGestures(
                                        onDragStart = { dragging = tool; dragOffset = 0f },
                                        onDrag = { change, amount ->
                                            change.consume()
                                            dragOffset += amount.y
                                            val i = order.indexOf(tool)
                                            // Swap with the neighbour once dragged past half a row.
                                            if (dragOffset > rowPx / 2 && i < order.lastIndex) {
                                                order = order.toMutableList().apply { add(i + 1, removeAt(i)) }
                                                dragOffset -= rowPx
                                            } else if (dragOffset < -rowPx / 2 && i > 0) {
                                                order = order.toMutableList().apply { add(i - 1, removeAt(i)) }
                                                dragOffset += rowPx
                                            }
                                        },
                                        onDragEnd = { dragging = null; dragOffset = 0f; repo.setToolOrder(order) },
                                        onDragCancel = { dragging = null; dragOffset = 0f; repo.setToolOrder(order) },
                                    )
                                },
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            tool.label,
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (hidden) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                        Switch(
                            checked = !hidden,
                            onCheckedChange = { show -> repo.setToolHidden(tool, hidden = !show) },
                            // At least one tool must stay visible.
                            enabled = hidden || visibleCount > 1,
                        )
                    }
                    if (index < order.lastIndex && !isDragged) {
                        HorizontalDivider(Modifier.padding(start = 56.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    }
                }
            }
        }
    }
}
