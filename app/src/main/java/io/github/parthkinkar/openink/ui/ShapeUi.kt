package io.github.parthkinkar.openink.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import io.github.parthkinkar.openink.canvas.ShapeColours
import io.github.parthkinkar.openink.canvas.InkSurfaceView
import io.github.parthkinkar.openink.canvas.LineStyle
import io.github.parthkinkar.openink.canvas.ShapeOutlines
import io.github.parthkinkar.openink.model.ShapeElement
import kotlin.math.roundToInt

/** Dashes of a line [width] thick, like the page draws them. */
internal fun LineStyle.dashes(width: Float): PathEffect? = when (this) {
    LineStyle.SOLID -> null
    LineStyle.DASHED -> PathEffect.dashPathEffect(floatArrayOf(width * 3, width * 2.5f))
    LineStyle.LONG_DASH -> PathEffect.dashPathEffect(floatArrayOf(width * 7, width * 3.5f))
    LineStyle.DOTTED -> PathEffect.dashPathEffect(floatArrayOf(0.01f, width * 2.4f))
}

/** Where the buttons of a shape's bar are until the user moves them. */
internal val ShapeBarStandard = BarLayout(
    listOf("lasso", "colour", "fill", "type", "width", "frame", "delete"),
    listOf("align", "layers", "flip", "duplicate", "aspect", "copy", "lock", "cut", "link", "keep", "shot", "tolayer"),
)

/** Bar of the shape being changed: lasso it, colours, line type, thickness, own dots or frame, delete, more. */
@Composable
internal fun ShapeBar(
    surface: InkSurfaceView, shape: ShapeElement, colors: List<Color>, night: Boolean, more: MoreActions,
    layout: BarSaved, onLasso: () -> Unit,
) {
    val style = LineStyle.entries.firstOrNull { it.name == shape.lineStyle } ?: LineStyle.SOLID
    if (surface.isHeld(shape)) {
        LockedBar(onUnlock = { surface.lockEditedShape(false) }, onLasso = onLasso, onCopy = more.onCopy?.let { copy -> { surface.withShapeSelected(copy) } })
        return
    }
    val closed = ShapeOutlines.fillable(shape.shape)
    val noBorder = ShapeOutlines.borderless(shape)
    fun ShapeElement.with(change: ShapeColours.() -> ShapeColours) = ShapeColours(strokeArgb, fillArgb).change().let { copy(strokeArgb = it.stroke, fillArgb = it.fill) }
    val deleteShortcut = symItem("delete", Sym.Delete, "Delete", danger = true, small = true) { surface.updateEditedShape { null } }
    val items = buildList {
        add(BarItem("lasso", "Lasso the shape", group = 0, onClick = onLasso) { tint -> SymIcon(Sym.LassoSelect, size = 20.dp, tint = tint) })
        add(BarItem("colour", "Line colour", group = 1, popup = { open, close ->
            ColourRowPopover(open, close, colors, current = shape.strokeArgb.takeIf { !noBorder }, none = closed, night = night, onOpacity = { c, done ->
                surface.previewEditedShape { it.copy(strokeArgb = c) }
                if (done) surface.endShapePreview(commit = true)
            }) { c -> surface.updateEditedShape { it.with { withStroke(c) } } }
        }) { tint ->
            if (noBorder) NoColourIcon(tint, 20.dp) else Box(Modifier.size(20.dp).border(4.dp, Color(shape.strokeArgb).inkAt(night), CircleShape))
        })
        if (closed) add(BarItem("fill", "Fill colour", group = 1, popup = { open, close ->
            ColourRowPopover(open, close, TableFills, current = shape.fillArgb, none = true, edit = PaletteId.TABLE_FILL, onOpacity = { c, done ->
                surface.previewEditedShape { it.with { withFill(c) } }
                if (done) surface.endShapePreview(commit = true)
            }) { c -> surface.updateEditedShape { it.with { withFill(c) } } }
        }) { tint ->
            val fill = shape.fillArgb
            if (fill == null) SymIcon(Sym.FormatColorFill, size = 20.dp, tint = tint)
            else Box(Modifier.size(20.dp).clip(CircleShape).background(Color(fill).fillAt(night)).border(1.dp, Oi.colors.outline, CircleShape))
        })
        add(BarItem("type", "Line type", group = 1, icon = { tint -> LineStyleGlyph(style, tint, 20.dp) }, popup = { open, close ->
            OiMenu(open, close, width = 210.dp) {
                OiMenuLabel("Line type")
                LineStyle.entries.forEach { s ->
                    OiMenuRow(s.label, selected = s == style, onClick = { surface.updateEditedShape { it.copy(lineStyle = s.name) }; close() }) { tint -> LineStyleGlyph(s, tint) }
                }
            }
        }))
        add(BarItem("width", "Stroke width", group = 1, popup = { open, close ->
            if (open) SliderPopup(
                "Stroke width", shape.strokeWidth.coerceIn(0.5f, 12f), 0.5f..12f, steps = 22,
                format = { "${(it * 10).roundToInt() / 10f} pt".replace(".0 pt", " pt") },
                onSlide = { w -> surface.previewEditedShape { it.copy(strokeWidth = w) } }, onDone = { surface.endShapePreview(commit = true) }, onClose = close,
            )
        }) { SymIcon(Sym.LineWeight, size = 20.dp, tint = it) })
        add(BarItem("frame", if (surface.shapeFrameShown) "Edit points" else "Resize and turn", selected = surface.shapeFrameShown, group = 2, onClick = { surface.showShapeFrame(!surface.shapeFrameShown) }) { FrameIcon(it) })
        add(BarItem("delete", "Delete shape", danger = true, group = 2, onClick = { surface.updateEditedShape { null } }) { SymIcon(Sym.Delete, size = 20.dp, tint = it) })
        addAll(moreItems(surface, more, aligns = surface.editedShapeAligns(), reorders = true, locked = shape.locked) { action -> surface.withShapeSelected(action) })
    }
    // Out of the way while a dot is being pulled.
    Box(Modifier.alpha(if (surface.draggingShape) 0.35f else 1f)) {
        CustomBar(items, ShapeBarStandard, layout, moreDivider = false, compactMore = true, moreShortcut = deleteShortcut.takeIf { more.onCopy != null })
    }
}

/** All there is for something locked. */
@Composable
internal fun LockedBar(onUnlock: () -> Unit, onCopy: (() -> Unit)? = null, onScreenshot: (() -> Unit)? = null, onLasso: (() -> Unit)? = null) {
    ContextBar {
        BarPill("Unlock", Sym.LockOpen, "Unlock", onClick = onUnlock)
        if (onLasso != null) ContextSymButton(Sym.LassoSelect, "Lasso it", onClick = onLasso)
        if (onCopy != null) ContextSymButton(Sym.ContentCopy, "Copy", onClick = onCopy)
        if (onScreenshot != null) ContextSymButton(Sym.Screenshot, "Screenshot", onClick = onScreenshot)
    }
}

/** A dashed square with a dot on each corner. */
@Composable
private fun FrameIcon(color: Color) {
    Canvas(Modifier.size(20.dp)) {
        val a = 3.dp.toPx()
        val s = size.width - 2 * a
        drawRect(color, Offset(a, a), Size(s, s), style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.5.dp.toPx(), 2.dp.toPx()))))
        for (x in listOf(a, a + s)) for (y in listOf(a, a + s)) drawCircle(color, 2.5.dp.toPx(), Offset(x, y))
    }
}
