package io.github.parthkinkar.openink.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.parthkinkar.openink.canvas.AlignTo
import io.github.parthkinkar.openink.canvas.InkSurfaceView

/** What More does outside the canvas, and whether resizing keeps the proportions. The same for the lasso and for a shape being changed. */
internal class MoreActions(
    val aspect: Boolean, val onAspect: (Boolean) -> Unit,
    /** Null hides it. */
    val onLink: (() -> Unit)? = null, val linked: Boolean = false,
    val onScreenshot: (() -> Unit)? = null,
    /** Add to library. */
    val onKeep: (() -> Unit)? = null,
    /** Null when the bar itself has copy, duplicate, delete, flip and the link: More then leaves them out. */
    val onCopy: (() -> Unit)? = null,
    /** Move the selection to another editable layer; null when unavailable. */
    val onMoveToLayer: (() -> Unit)? = null,
)

private enum class MoreRow { ALIGN, ORDER, FLIP }

/**
 * More: lining up, order, flipping, duplicating and deleting as rows of icons, the rest below. What
 * it does is done to the selection; [act] makes that whatever this bar belongs to.
 */
@Composable
internal fun MoreButton(surface: InkSurfaceView, actions: MoreActions, aligns: Boolean, reorders: Boolean, locked: Boolean, before: () -> Unit = {}, act: (() -> Unit) -> Unit = { it() }) {
    ContextMenuButton("More", null, width = 236.dp, icon = { tint -> SymIcon(Sym.MoreHoriz, size = 20.dp, tint = tint) }) { close ->
        var row by remember { mutableStateOf<MoreRow?>(null) }
        fun toggle(which: MoreRow) { row = if (row == which) null else which }
        fun run(action: () -> Unit) { close(); before(); act(action) }
        @Composable fun alignIcons() = MoreIcons { AlignTo.entries.forEach { to -> MoreIcon(to.label, size = 36, onClick = { run { surface.alignSelection(to) } }) { AlignIcon(to, it) } } }
        @Composable fun orderIcons() = MoreIcons {
            MoreIcon("Bring to front", onClick = { run { surface.reorderSelection(front = true) } }) { OrderIcon(true, it) }
            MoreIcon("Send to back", onClick = { run { surface.reorderSelection(front = false) } }) { OrderIcon(false, it) }
        }
        if (actions.onCopy == null) {
            if (aligns) { OiMenuLabel("Align"); alignIcons() }
            if (reorders) { OiMenuLabel("Order"); orderIcons() }
        } else {
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                MoreIcon("Align", row == MoreRow.ALIGN, aligns, { toggle(MoreRow.ALIGN) }) { AlignIcon(AlignTo.LEFT, it) }
                MoreIcon("Order", row == MoreRow.ORDER, reorders, { toggle(MoreRow.ORDER) }) { OrderIcon(true, it) }
                MoreIcon("Flip", row == MoreRow.FLIP, true, { toggle(MoreRow.FLIP) }) { FlipIcon(true, it) }
                MoreIcon("Duplicate", onClick = { run { surface.duplicateSelection() } }) { SymIcon(Sym.ControlPointDuplicate, size = 20.dp, tint = it) }
                MoreIcon("Delete", onClick = { run { surface.deleteSelection() } }) { SymIcon(Sym.Delete, size = 20.dp, tint = Oi.colors.danger) }
            }
            when (row) {
                MoreRow.ALIGN -> alignIcons()
                MoreRow.ORDER -> orderIcons()
                MoreRow.FLIP -> MoreIcons {
                    MoreIcon("Flip horizontally", onClick = { run { surface.flipSelection(horizontal = true) } }) { FlipIcon(true, it) }
                    MoreIcon("Flip vertically", onClick = { run { surface.flipSelection(horizontal = false) } }) { FlipIcon(false, it) }
                }
                null -> {}
            }
        }
        if (actions.onCopy != null || aligns || reorders) OiMenuDivider()
        OiMenuRow("Keep aspect ratio", selected = actions.aspect, onClick = { actions.onAspect(!actions.aspect) }) { AspectIcon(it) }
        OiMenuDivider()
        actions.onCopy?.let { copy -> OiMenuItem("Copy", Sym.ContentCopy, onClick = { run(copy) }) }
        OiMenuItem(if (locked) "Unlock" else "Lock", if (locked) Sym.LockOpen else Sym.Lock, onClick = { run { surface.lockSelection(!locked) } })
        OiMenuItem("Cut", Sym.ContentCut, onClick = { run { surface.cutSelection() } })
        actions.onLink?.let { link -> OiMenuItem(if (actions.linked) "Edit link" else "Create a link", Sym.AddLink, onClick = { run(link) }) }
        actions.onKeep?.let { keep -> OiMenuItem("Add to library", Sym.Widgets, onClick = { run(keep) }) }
        actions.onScreenshot?.let { shot -> OiMenuItem("Screenshot", Sym.Screenshot, onClick = { run(shot) }) }
        actions.onMoveToLayer?.let { move -> OiMenuItem("Move to layer", Sym.Layers, onClick = { close(); before(); move() }, minHeight = 48.dp) }
    }
}

@Composable
private fun MoreIcons(icons: @Composable RowScope.() -> Unit) = Row(
    Modifier.fillMaxWidth().padding(vertical = 2.dp).clip(RoundedCornerShape(12.dp)).background(Oi.colors.field),
    horizontalArrangement = Arrangement.SpaceEvenly, content = icons,
)

@Composable
private fun MoreIcon(label: String, selected: Boolean = false, enabled: Boolean = true, onClick: () -> Unit, size: Int = 42, icon: @Composable (Color) -> Unit) {
    val c = Oi.colors
    Box(
        Modifier.hoverName(label).size(size.dp).clip(RoundedCornerShape(12.dp)).background(if (selected) c.primarySoft else Color.Transparent)
            .clickable(enabled = enabled, onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { icon(if (!enabled) c.textFaint else if (selected) c.onPrimarySoft else c.textMuted) }
}
