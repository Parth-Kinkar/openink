package io.github.parthkinkar.openink.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.parthkinkar.openink.canvas.InkSurfaceView
import io.github.parthkinkar.openink.model.LayerDefinition
import io.github.parthkinkar.openink.model.LayerPolicy
import io.github.parthkinkar.openink.model.LayerRegistry
import io.github.parthkinkar.openink.model.LayerScope
import io.github.parthkinkar.openink.model.NOTES_LAYER_ID
import io.github.parthkinkar.openink.model.addLayer
import io.github.parthkinkar.openink.model.newId
import io.github.parthkinkar.openink.model.renameLayer
import io.github.parthkinkar.openink.model.setLayerLocked
import io.github.parthkinkar.openink.model.setLayerVisible

@Composable
internal fun LayerScopeControl(scope: LayerScope, onScope: (LayerScope) -> Unit) {
    CardLabel("Layer scope")
    Column(
        Modifier.selectableGroup(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        LayerChoice("This layer", "The active layer only", scope == LayerScope.THIS_LAYER) {
            onScope(LayerScope.THIS_LAYER)
        }
        LayerChoice("All visible layers", "Only visible, unlocked layers", scope == LayerScope.ALL_VISIBLE_LAYERS) {
            onScope(LayerScope.ALL_VISIBLE_LAYERS)
        }
    }
    CardHint("Shared between the eraser and lasso; their type choices still apply.")
}

/** A text row that grows with font scale, unlike a fixed-height toolbar pill. */
@Composable
private fun LayerChoice(
    title: String,
    subtitle: String? = null,
    selected: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val c = Oi.colors
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(shape)
            .background(if (selected) c.primarySoft else c.field)
            .then(if (selected) Modifier.border(1.dp, c.primary, shape) else Modifier)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selected) SymIcon(Sym.Check, size = 18.dp, tint = c.primary)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                title,
                style = OiType.LabelStrong,
                color = if (enabled) c.text else c.textMuted,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) Text(subtitle, style = OiType.Meta, color = c.textMuted)
        }
    }
}

@Composable
private fun LayerDialog(onDismiss: () -> Unit, width: Dp = 460.dp, content: @Composable ColumnScope.() -> Unit) {
    // The whole dialog scrolls, so no controls are cut off on a compact landscape window
    // or when text size is increased. Dialog chrome still matches the rest of the editor.
    OiDialog(onDismiss, width = width, gap = 0.dp) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content,
        )
    }
}

@Composable
private fun LayerAction(
    label: String,
    onClick: () -> Unit,
    kind: OiButtonKind = OiButtonKind.Secondary,
    enabled: Boolean = true,
) {
    val c = Oi.colors
    val background = if (!enabled) c.field else when (kind) {
        OiButtonKind.Primary -> c.primary
        OiButtonKind.Danger -> c.field
        OiButtonKind.Secondary -> c.field
        OiButtonKind.Text -> c.card
    }
    val foreground = if (!enabled) c.textFaint else when (kind) {
        OiButtonKind.Primary -> c.onPrimary
        OiButtonKind.Danger -> c.danger
        OiButtonKind.Secondary -> c.text
        OiButtonKind.Text -> c.primary
    }
    Text(
        label,
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(background)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(12.dp),
        color = foreground,
        style = OiType.Button,
        textAlign = TextAlign.Center,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LayersDialog(
    surface: InkSurfaceView,
    policy: LayerPolicy,
    hasSelection: Boolean,
    onMoveSelection: () -> Unit,
    onDismiss: () -> Unit,
) {
    val layers = layerPanelOrder(policy.registry)
    val context = LocalContext.current
    var creating by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<String?>(null) }
    fun changed(registry: LayerRegistry?, activeId: String? = surface.activeLayerId) {
        if (registry == null) return
        surface.setLayerState(registry, activeId)
    }
    // Only one dialog occupies the screen at a time; Back from a sub-dialog returns
    // to the panel and never applies the pending change.
    val renameLayer = layers.firstOrNull { it.id == renaming }
    val deleteLayer = layers.firstOrNull { it.id == deleting }
    when {
        creating -> NameDialog("Add layer", "Layer ${layers.size + 1}", "Add", onConfirm = { name ->
            val id = newId()
            val trimmed = name.trim().take(128)
            if (trimmed.isNotBlank()) changed(surface.layerRegistry.addLayer(LayerDefinition(id, trimmed)), id)
            creating = false
        }, onDismiss = { creating = false })
        renameLayer != null -> NameDialog("Rename layer", renameLayer.name, "Rename", onConfirm = { name ->
            changed(surface.layerRegistry.renameLayer(renameLayer.id, name.take(128)))
            renaming = null
        }, onDismiss = { renaming = null })
        deleteLayer != null -> DeleteLayerDialog(deleteLayer, policy, onDelete = { destination ->
            if (surface.deleteLayer(deleteLayer.id, destination)) deleting = null
            else Toast.makeText(context, "Couldn’t delete the layer. Check for locked items and editable destinations.", Toast.LENGTH_SHORT).show()
        }, onDismiss = { deleting = null })
        else -> LayerDialog(onDismiss) {
            OiDialogTitle("Layers")
            val active = layers.firstOrNull { it.id == policy.activeWritable }
            DlgText(if (active == null) "No editable layer. Show and unlock a layer to write." else "Active layer: ${active.name}")
            if (layers.size > 1) DlgText("Top to bottom. Highlighter always stays under handwriting.")
            if (layers.any { !it.visible }) DlgHint(HiddenLayerExportNotice)
            Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                layers.forEachIndexed { index, layer ->
                    key(layer.id) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            val isActive = layer.id == policy.activeWritable
                            val state = when {
                                !layer.visible && layer.locked -> "Hidden · Locked"
                                !layer.visible -> "Hidden"
                                layer.locked -> "Locked"
                                isActive -> "Active"
                                else -> "Visible · Unlocked"
                            }
                            LayerChoice(layer.name, state, selected = isActive, enabled = policy.isDestination(layer.id)) {
                                surface.setActiveLayer(layer.id)
                            }
                            FlowRow(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                OiIconButton(
                                    if (layer.visible) Sym.Visibility else Sym.VisibilityOff,
                                    if (layer.visible) "Hide ${layer.name}" else "Show ${layer.name}",
                                    { changed(surface.layerRegistry.setLayerVisible(layer.id, !layer.visible)) },
                                    size = 48.dp,
                                )
                                OiIconButton(
                                    if (layer.locked) Sym.Lock else Sym.LockOpen,
                                    if (layer.locked) "Unlock ${layer.name}" else "Lock ${layer.name}",
                                    { changed(surface.layerRegistry.setLayerLocked(layer.id, !layer.locked)) },
                                    size = 48.dp,
                                )
                                OiIconButton(Sym.Edit, "Rename ${layer.name}", { renaming = layer.id }, size = 48.dp)
                                OiIconButton(Sym.ArrowUpward, "Move ${layer.name} up", {
                                    changed(layerPanelMove(surface.layerRegistry, layer.id, up = true))
                                }, size = 48.dp, enabled = index > 0)
                                OiIconButton(Sym.ArrowDownward, "Move ${layer.name} down", {
                                    changed(layerPanelMove(surface.layerRegistry, layer.id, up = false))
                                }, size = 48.dp, enabled = index < layers.lastIndex)
                                OiIconButton(Sym.Delete, "Delete ${layer.name}", { deleting = layer.id },
                                    size = 48.dp, enabled = layer.id != NOTES_LAYER_ID && !layer.locked)
                            }
                            CardDivider()
                        }
                    }
                }
            }
            LayerAction("+ Add layer", { creating = true })
            if (hasSelection) LayerAction("Move selected to layer", onMoveSelection)
            LayerAction("Done", onDismiss, kind = OiButtonKind.Primary)
        }
    }
}

@Composable
internal fun MoveToLayerDialog(policy: LayerPolicy, destinations: List<String>, onMove: (String) -> Unit, onDismiss: () -> Unit) {
    val targets = layerPanelOrder(policy.registry).filter { it.id in destinations && policy.isDestination(it.id) }
    LayerDialog(onDismiss, width = 430.dp) {
        OiDialogTitle("Move to layer")
        DlgText("Only visible, unlocked layers can receive content.")
        if (targets.isEmpty()) DlgText("No available destination")
        targets.forEach { layer ->
            LayerAction(layer.name, { onMove(layer.id) })
        }
        LayerAction("Cancel", onDismiss, kind = OiButtonKind.Text)
    }
}

@Composable
private fun DeleteLayerDialog(layer: LayerDefinition, policy: LayerPolicy, onDelete: (String?) -> Unit, onDismiss: () -> Unit) {
    val destinations = layerDeleteDestinations(policy, layer.id)
    // If a picked target becomes unavailable while the dialog is open, disable Move:
    // don't silently replace it with a different destination.
    var destination by remember(layer.id) { mutableStateOf(layerDeleteDefault(destinations)) }
    var confirmingDestructive by remember(layer.id) { mutableStateOf(false) }
    val canDelete = policy.canDeleteLayer(layer.id, null)
    if (confirmingDestructive) {
        LayerDialog({ confirmingDestructive = false }, width = 430.dp) {
            OiDialogTitle("Delete everything on this layer?")
            DlgText("All content on ${layer.name}, across the notebook, will be removed. You can undo this.")
            LayerAction("Delete everything on it", { onDelete(null) }, kind = OiButtonKind.Danger, enabled = canDelete)
            LayerAction("Cancel", { confirmingDestructive = false }, kind = OiButtonKind.Text)
        }
    } else LayerDialog(onDismiss, width = 430.dp) {
        OiDialogTitle("Delete layer?")
        DlgText("Move the contents of ${layer.name} to another editable layer, or explicitly delete them. Undo restores the layer and its content.")
        if (canDelete && destinations.none { it.id == NOTES_LAYER_ID }) {
            val notes = policy.registry.layers.first { it.id == NOTES_LAYER_ID }
            DlgText("${notes.name} is hidden or locked. Show and unlock it first to move content there.")
        }
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            destinations.forEach { target ->
                key(target.id) {
                    LayerChoice(target.name, selected = destination == target.id) { destination = target.id }
                }
            }
        }
        if (destinations.isEmpty()) DlgText("No available layer to move to. Unlock and show one first.")
        val target = destinations.firstOrNull { it.id == destination }
        LayerAction(
            if (target == null) "Move to layer" else "Move to ${target.name}",
            { target?.let { onDelete(it.id) } },
            kind = OiButtonKind.Primary,
            enabled = target != null,
        )
        LayerAction("Delete everything on it", { confirmingDestructive = true }, kind = OiButtonKind.Danger, enabled = canDelete)
        LayerAction("Cancel", onDismiss, kind = OiButtonKind.Text)
    }
}
