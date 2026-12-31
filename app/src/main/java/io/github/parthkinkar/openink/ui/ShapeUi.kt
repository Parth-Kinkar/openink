package io.github.parthkinkar.openink.ui

import android.widget.Toast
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.parthkinkar.openink.canvas.Flip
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

/** Bar of the shape being changed: lasso it, colours, line type, thickness, own dots or frame, delete, more. */
@Composable
internal fun ShapeBar(surface: InkSurfaceView, shape: ShapeElement, colors: List<Color>, night: Boolean, onLasso: () -> Unit) {
    val style = LineStyle.entries.firstOrNull { it.name == shape.lineStyle } ?: LineStyle.SOLID
    val context = LocalContext.current
    fun copy() { surface.copyEditedShape(); Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show() }
    if (surface.isHeld(shape)) { LockedBar(onUnlock = { surface.lockEditedShape(false) }, onLasso = onLasso, onCopy = ::copy); return }
    // Out of the way while a dot is being pulled.
    Box(Modifier.alpha(if (surface.draggingShape) 0.35f else 1f)) {
        ContextBar {
            ContextButton("Lasso the shape", onClick = onLasso) { tint -> SymIcon(Sym.LassoSelect, size = 20.dp, tint = tint) }
            ContextDivider()
            ColourButton("Line colour", colors, current = shape.strokeArgb, night = night, onPick = { c -> if (c != null) surface.updateEditedShape { it.copy(strokeArgb = c) } }) {
                Box(Modifier.size(20.dp).border(4.dp, Color(shape.strokeArgb).inkAt(night), CircleShape))
            }
            if (ShapeOutlines.fillable(shape.shape)) {
                ColourButton("Fill colour", TableFills, current = shape.fillArgb, none = true, edit = PaletteId.TABLE_FILL, onOpacity = { c, done ->
                    surface.previewEditedShape { it.copy(fillArgb = c) }
                    if (done) surface.endShapePreview(commit = true)
                }, onPick = { c -> surface.updateEditedShape { it.copy(fillArgb = c) } }) { tint ->
                    val fill = shape.fillArgb
                    if (fill == null) SymIcon(Sym.FormatColorFill, size = 20.dp, tint = tint)
                    else Box(Modifier.size(20.dp).clip(CircleShape).background(Color(fill).fillAt(night)).border(1.dp, Oi.colors.outline, CircleShape))
                }
            }
            ContextMenuButton("Line type", "Line type", width = 210.dp, icon = { tint -> LineStyleGlyph(style, tint, 20.dp) }) { close ->
                LineStyle.entries.forEach { s ->
                    OiMenuRow(s.label, selected = s == style, onClick = { surface.updateEditedShape { it.copy(lineStyle = s.name) }; close() }) { tint -> LineStyleGlyph(s, tint) }
                }
            }
            SliderButton(
                Sym.LineWeight, "Stroke width", shape.strokeWidth.coerceIn(0.5f, 12f), 0.5f..12f, steps = 22,
                format = { "${(it * 10).roundToInt() / 10f} pt".replace(".0 pt", " pt") },
                onSlide = { w -> surface.previewEditedShape { it.copy(strokeWidth = w) } }, onDone = { surface.endShapePreview(commit = true) },
            )
            ContextDivider()
            ContextButton(if (surface.shapeFrameShown) "Edit points" else "Resize and turn", selected = surface.shapeFrameShown, onClick = { surface.showShapeFrame(!surface.shapeFrameShown) }) { FrameIcon(it) }
            ContextSymButton(Sym.Delete, "Delete shape", danger = true) { surface.updateEditedShape { null } }
            ContextMenuButton("More", "More", width = 220.dp, icon = { tint -> SymIcon(Sym.MoreHoriz, size = 20.dp, tint = tint) }) { close ->
                OiMenuItem("Copy", Sym.ContentCopy, onClick = { close(); copy() })
                OiMenuItem("Duplicate", Sym.ControlPointDuplicate, onClick = { close(); surface.duplicateEditedShape() })
                OiMenuItem("Bring to front", Sym.ArrowUpward, onClick = { close(); surface.layerEditedShape(front = true) })
                OiMenuItem("Send to back", Sym.ArrowDownward, onClick = { close(); surface.layerEditedShape(front = false) })
                OiMenuItem("Flip horizontally", Sym.SwapHoriz, onClick = { close(); surface.updateEditedShape { Flip.element(it, true, it.cx, it.cy) as ShapeElement } })
                OiMenuItem("Flip vertically", Sym.SwapVert, onClick = { close(); surface.updateEditedShape { Flip.element(it, false, it.cx, it.cy) as ShapeElement } })
                OiMenuItem(if (shape.locked) "Unlock" else "Lock", if (shape.locked) Sym.LockOpen else Sym.Lock, onClick = { close(); surface.lockEditedShape(!shape.locked) })
            }
        }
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
