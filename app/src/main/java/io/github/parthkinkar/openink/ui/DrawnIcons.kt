package io.github.parthkinkar.openink.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/*
 * Icons that aren't in the app's symbol font, drawn on its 24-unit grid with its line weight.
 */

private const val GRID = 24f

@Composable
private fun DrawnIcon(size: Dp, draw: DrawScope.(u: Float) -> Unit) {
    Canvas(Modifier.size(size)) { draw(this.size.minDimension / GRID) }
}

private fun line(u: Float, width: Float = 1.8f) = Stroke(width * u, cap = StrokeCap.Round, join = StrokeJoin.Round)

/** A dropper: picks a colour off the page. */
@Composable
internal fun EyedropperIcon(tint: Color, size: Dp = 18.dp) = DrawnIcon(size) { u ->
    rotate(45f, Offset(12 * u, 12 * u)) {
        drawRoundRect(tint, Offset(9.2f * u, 0.8f * u), Size(5.6f * u, 7 * u), CornerRadius(2.4f * u))
        drawLine(tint, Offset(6.8f * u, 8.8f * u), Offset(17.2f * u, 8.8f * u), 2 * u, StrokeCap.Round)
        val tube = Path().apply {
            moveTo(9.4f * u, 9.5f * u); lineTo(9.4f * u, 18.2f * u); lineTo(12 * u, 22.4f * u); lineTo(14.6f * u, 18.2f * u); lineTo(14.6f * u, 9.5f * u)
        }
        drawPath(tube, tint, style = line(u, 1.7f))
    }
}

/** A pin, [filled] once something is pinned. */
@Composable
internal fun PinIcon(tint: Color, filled: Boolean, size: Dp = 14.dp) = DrawnIcon(size) { u ->
    val head = Path().apply {
        moveTo(8 * u, 3 * u); lineTo(16 * u, 3 * u); lineTo(15 * u, 5 * u); lineTo(15 * u, 10.5f * u); lineTo(18 * u, 14 * u)
        lineTo(6 * u, 14 * u); lineTo(9 * u, 10.5f * u); lineTo(9 * u, 5 * u); close()
    }
    if (filled) drawPath(head, tint)
    drawPath(head, tint, style = line(u, 2f))
    drawLine(tint, Offset(12 * u, 14 * u), Offset(12 * u, 21 * u), 2 * u, StrokeCap.Round)
}
