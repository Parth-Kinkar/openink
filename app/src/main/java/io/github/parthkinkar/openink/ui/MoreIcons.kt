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
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.parthkinkar.openink.canvas.AlignTo

/*
 * Icons of the More menu that aren't in the app's symbol font, drawn on its 24-unit grid with its line weight.
 */

private const val MORE_GRID = 24f

@Composable
private fun MoreIcon24(size: Dp, draw: DrawScope.(u: Float) -> Unit) {
    Canvas(Modifier.size(size)) { draw(this.size.minDimension / MORE_GRID) }
}

private fun line(u: Float, width: Float = 1.8f) = Stroke(width * u, cap = StrokeCap.Round, join = StrokeJoin.Round)

/** Two bars against the line they are lined up with. */
@Composable
internal fun AlignIcon(to: AlignTo, tint: Color, size: Dp = 20.dp) = MoreIcon24(size) { u ->
    val upright = to == AlignTo.LEFT || to == AlignTo.CENTER || to == AlignTo.RIGHT
    val at = when (to) { AlignTo.LEFT, AlignTo.TOP -> 4f; AlignTo.CENTER, AlignTo.MIDDLE -> 12f; else -> 20f }
    /** Along the line [along], across it from [from] over [length]. */
    fun bar(along: Float, length: Float) {
        val from = when (to) { AlignTo.LEFT, AlignTo.TOP -> 6.6f; AlignTo.CENTER, AlignTo.MIDDLE -> 12 - length / 2; else -> 17.4f - length }
        if (upright) drawRoundRect(tint, Offset(from * u, along * u), Size(length * u, 4 * u), CornerRadius(1.2f * u))
        else drawRoundRect(tint, Offset(along * u, from * u), Size(4 * u, length * u), CornerRadius(1.2f * u))
    }
    if (upright) drawLine(tint, Offset(at * u, 3 * u), Offset(at * u, 21 * u), 1.6f * u, StrokeCap.Round)
    else drawLine(tint, Offset(3 * u, at * u), Offset(21 * u, at * u), 1.6f * u, StrokeCap.Round)
    bar(6f, 11f)
    bar(14f, 7f)
}

/** Two sheets, the one that is moved filled: in [front] of the other or behind it. */
@Composable
internal fun OrderIcon(front: Boolean, tint: Color, size: Dp = 20.dp) = MoreIcon24(size) { u ->
    val one = Offset(3.5f * u, 3.5f * u)
    val two = Offset(9.5f * u, 9.5f * u)
    val sheet = Size(11 * u, 11 * u)
    val corner = CornerRadius(2 * u)
    if (front) {
        drawRoundRect(tint, one, sheet, corner)
        // The part of the back sheet that can be seen.
        val back = Path().apply { moveTo(17 * u, 9.5f * u); lineTo(20.5f * u, 9.5f * u); lineTo(20.5f * u, 20.5f * u); lineTo(9.5f * u, 20.5f * u); lineTo(9.5f * u, 17 * u) }
        drawPath(back, tint, style = line(u))
    } else {
        val behind = Path().apply {
            moveTo(3.5f * u, 3.5f * u); lineTo(14.5f * u, 3.5f * u); lineTo(14.5f * u, 7 * u); lineTo(7 * u, 7 * u); lineTo(7 * u, 14.5f * u); lineTo(3.5f * u, 14.5f * u); close()
        }
        drawPath(behind, tint)
        drawPath(behind, tint, style = line(u, 1.2f))
        drawRoundRect(tint, two, sheet, corner, style = line(u))
    }
}

/** A shape and its mirror image. */
@Composable
internal fun FlipIcon(horizontal: Boolean, tint: Color, size: Dp = 20.dp) = MoreIcon24(size) { u ->
    rotate(if (horizontal) 0f else 90f, Offset(12 * u, 12 * u)) {
        val left = Path().apply { moveTo(9.5f * u, 5 * u); lineTo(9.5f * u, 19 * u); lineTo(2.5f * u, 19 * u); close() }
        val right = Path().apply { moveTo(14.5f * u, 5 * u); lineTo(14.5f * u, 19 * u); lineTo(21.5f * u, 19 * u); close() }
        drawPath(left, tint)
        drawPath(left, tint, style = line(u, 1.4f))
        drawPath(right, tint, style = line(u, 1.6f))
        drawLine(tint, Offset(12 * u, 2.5f * u), Offset(12 * u, 21.5f * u), 1.4f * u, StrokeCap.Round, PathEffect.dashPathEffect(floatArrayOf(2 * u, 2.6f * u)))
    }
}

/** A frame with a corner inside another: it keeps its proportions. */
@Composable
internal fun AspectIcon(tint: Color, size: Dp = 20.dp) = MoreIcon24(size) { u ->
    drawRoundRect(tint, Offset(2.5f * u, 4.5f * u), Size(19 * u, 15 * u), CornerRadius(2 * u), style = line(u))
    val a = Path().apply { moveTo(6 * u, 11 * u); lineTo(6 * u, 8 * u); lineTo(9.5f * u, 8 * u) }
    val b = Path().apply { moveTo(18 * u, 13 * u); lineTo(18 * u, 16 * u); lineTo(14.5f * u, 16 * u) }
    drawPath(a, tint, style = line(u))
    drawPath(b, tint, style = line(u))
}
