package io.github.parthkinkar.openink.ui

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.parthkinkar.openink.canvas.InkSurfaceView
import io.github.parthkinkar.openink.model.LayerDefinition
import io.github.parthkinkar.openink.model.LayerPolicy
import io.github.parthkinkar.openink.model.LayerRegistry
import io.github.parthkinkar.openink.model.LayerScope
import io.github.parthkinkar.openink.model.NOTES_LAYER_ID
import io.github.parthkinkar.openink.model.addLayer
import io.github.parthkinkar.openink.model.moveLayer
import io.github.parthkinkar.openink.model.newId
import io.github.parthkinkar.openink.model.renameLayer
import io.github.parthkinkar.openink.model.setLayerLocked
import io.github.parthkinkar.openink.model.setLayerVisible

@Composable
internal fun LayerScopeQa(scope: LayerScope, onScope: (LayerScope) -> Unit) {
    CardLabel("Layer scope (QA)")
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TitleTile("This layer", "The active layer only", scope == LayerScope.THIS_LAYER, Modifier.fillMaxWidth()) {
            onScope(LayerScope.THIS_LAYER)
        }
        TitleTile("All visible layers", "Only visible, unlocked layers", scope == LayerScope.ALL_VISIBLE_LAYERS, Modifier.fillMaxWidth()) {
            onScope(LayerScope.ALL_VISIBLE_LAYERS)
        }
    }
    CardHint("Shared between the eraser and lasso; their type choices still apply.")
}

@Composable
internal fun LayersQaDialog(
    surface: InkSurfaceView,
    policy: LayerPolicy,
    hasSelection: Boolean,
    onMoveSelection: () -> Unit,
    onDismiss: () -> Unit,
) {
    val layers = policy.registry.layers
    val context = LocalContext.current
    var creating by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<String?>(null) }
    fun changed(registry: LayerRegistry?, activeId: String? = surface.activeLayerId) {
        if (registry == null) return
        surface.setLayerState(registry, activeId)
    }
    OiDialog(onDismiss, width = 520.dp, gap = 12.dp) {
        OiDialogTitle("Layers (QA)", "Temporary controls for Part 2 testing")
        DlgText("Active: " + (layers.firstOrNull { it.id == policy.activeLayerId }?.name ?: "None — all layers unavailable"))
        Column(Modifier.fillMaxWidth().heightIn(max = 410.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            layers.forEachIndexed { index, layer ->
                key(layer.id) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OiPill(
                                onClick = { surface.setActiveLayer(layer.id) },
                                modifier = Modifier.weight(1f),
                                enabled = policy.isDestination(layer.id),
                                background = if (layer.id == policy.activeLayerId) Oi.colors.primarySoft else Oi.colors.field,
                            ) {
                                if (layer.id == policy.activeLayerId) SymIcon(Sym.Check, size = 18.dp, tint = Oi.colors.primary)
                                Text(layer.name, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Oi.colors.text)
                            }
                            OiIconButton(
                                if (layer.visible) Sym.Visibility else Sym.VisibilityOff,
                                if (layer.visible) "Hide ${layer.name}" else "Show ${layer.name}",
                                { changed(surface.layerRegistry.setLayerVisible(layer.id, !layer.visible)) },
                            )
                            OiIconButton(
                                if (layer.locked) Sym.Lock else Sym.LockOpen,
                                if (layer.locked) "Unlock ${layer.name}" else "Lock ${layer.name}",
                                { changed(surface.layerRegistry.setLayerLocked(layer.id, !layer.locked)) },
                            )
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                            OiIconButton(Sym.Edit, "Rename ${layer.name}", { renaming = layer.id })
                            OiIconButton(Sym.ArrowUpward, "Move ${layer.name} up", {
                                changed(surface.layerRegistry.moveLayer(layer.id, index - 1))
                            }, enabled = index > 0)
                            OiIconButton(Sym.ArrowDownward, "Move ${layer.name} down", {
                                changed(surface.layerRegistry.moveLayer(layer.id, index + 1))
                            }, enabled = index < layers.lastIndex)
                            OiIconButton(Sym.Delete, "Delete ${layer.name}", { deleting = layer.id },
                                enabled = layer.id != NOTES_LAYER_ID && !layer.locked)
                        }
                        CardDivider()
                    }
                }
            }
        }
        OiButton("+ Add layer", { creating = true }, Modifier.fillMaxWidth(), kind = OiButtonKind.Secondary)
        if (hasSelection && layers.count { it.visible && !it.locked } > 1) {
            OiButton("Move selected to layer", onMoveSelection, Modifier.fillMaxWidth(), kind = OiButtonKind.Secondary)
        }
        OiDialogActions { OiButton("Done", onDismiss) }
    }
    if (creating) NameDialog("Add layer", "Layer ${layers.size}", "Add", onConfirm = { name ->
        val id = newId()
        val trimmed = name.trim().take(128)
        if (trimmed.isNotBlank()) changed(surface.layerRegistry.addLayer(LayerDefinition(id, trimmed)), id)
        creating = false
    }, onDismiss = { creating = false })
    renaming?.let { id ->
        layers.firstOrNull { it.id == id }?.let { layer ->
            NameDialog("Rename layer", layer.name, "Rename", onConfirm = { name ->
                changed(surface.layerRegistry.renameLayer(id, name.take(128)))
                renaming = null
            }, onDismiss = { renaming = null })
        }
    }
    deleting?.let { id ->
        layers.firstOrNull { it.id == id }?.let { layer ->
            DeleteLayerQaDialog(layer, policy, onDelete = { destination ->
                if (surface.deleteLayer(id, destination)) deleting = null
                else Toast.makeText(context, "That layer or destination is no longer editable", Toast.LENGTH_SHORT).show()
            }, onDismiss = { deleting = null })
        }
    }
}

@Composable
internal fun MoveToLayerQaDialog(policy: LayerPolicy, onMove: (String) -> Unit, onDismiss: () -> Unit) {
    val targets = policy.registry.layers.filter { policy.isDestination(it.id) }
    OiDialog(onDismiss, width = 430.dp, gap = 12.dp) {
        OiDialogTitle("Move to layer", "Only visible, unlocked layers can receive content.")
        Column(Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            targets.forEach { layer ->
                OiPill({ onMove(layer.id) }, Modifier.fillMaxWidth()) {
                    Text(layer.name, color = Oi.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (targets.isEmpty()) DlgText("No available destination")
        }
        OiDialogActions { OiButton("Cancel", onDismiss, kind = OiButtonKind.Secondary) }
    }
}

@Composable
private fun DeleteLayerQaDialog(layer: LayerDefinition, policy: LayerPolicy, onDelete: (String?) -> Unit, onDismiss: () -> Unit) {
    val destinations = policy.registry.layers.filter { policy.canDeleteLayer(layer.id, it.id) }
    // Prefer Notes; if it is unavailable, no automatic unlock or hidden destination.
    var destination by remember(layer.id) { mutableStateOf(destinations.firstOrNull { it.id == NOTES_LAYER_ID }?.id ?: destinations.firstOrNull()?.id) }
    var confirmingDestructive by remember(layer.id) { mutableStateOf(false) }
    if (confirmingDestructive) {
        ConfirmDialog(
            "Delete everything on ${layer.name}?",
            "All content on this layer, across the notebook, will be removed. You can undo this.",
            "Delete everything on it",
            onConfirm = { onDelete(null) },
            onDismiss = { confirmingDestructive = false },
        )
    } else OiDialog(onDismiss, width = 430.dp, gap = 10.dp) {
        OiDialogTitle("Delete layer?")
        DlgText("Move the contents of ${layer.name} to another editable layer, or explicitly delete them. Undo restores the layer and its content.")
        Column(Modifier.fillMaxWidth().heightIn(max = 220.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            destinations.forEach { target ->
                OiPill(
                    { destination = target.id }, Modifier.fillMaxWidth(),
                    background = if (destination == target.id) Oi.colors.primarySoft else Oi.colors.field,
                ) {
                    if (destination == target.id) SymIcon(Sym.Check, size = 18.dp, tint = Oi.colors.primary)
                    Text(target.name, color = Oi.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (destinations.isEmpty()) DlgText("No available layer to move to. Unlock or show one first.")
        }
        val target = destinations.firstOrNull { it.id == destination }
        OiButton(
            if (target == null) "Move to layer" else "Move to ${target.name}",
            { target?.let { onDelete(it.id) } },
            Modifier.fillMaxWidth(),
            enabled = target != null,
        )
        OiButton("Delete everything on it", { confirmingDestructive = true }, Modifier.fillMaxWidth(), kind = OiButtonKind.Danger, enabled = policy.canDeleteLayer(layer.id, null))
        OiDialogActions { OiButton("Cancel", onDismiss, kind = OiButtonKind.Secondary) }
    }
}
