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
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/*
 * Tool icons, drawn by hand so each tool has a clearly different silhouette:
 * - Pen: long and slim, with a pointed nib in the current ink colour.
 * - Highlighter: short and fat, with a wide chisel tip and a translucent colour stripe.
 * - Eraser: a two-tone block with a rubbed-out line under it.
 *
 * All are drawn on a 24×24 grid, tilted 45° like a tool held in the hand.
 */

private const val GRID = 24f

@Composable
fun PenIcon(outline: Color, ink: Color, modifier: Modifier = Modifier, size: Dp = 23.dp) {
    Canvas(modifier.size(size)) {
        onGrid {
            rotate(-45f, pivot = Offset(12f, 12f)) {
                val line = Stroke(width = 1.5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                // Nib: pointed tip on the left, filled with ink colour.
                val nib = Path().apply {
                    moveTo(2.5f, 12f); lineTo(7f, 10.2f); lineTo(7f, 13.8f); close()
                }
                drawPath(nib, ink)
                drawPath(nib, outline, style = line)
                // Grip and barrel.
                drawRoundRect(outline, Offset(7f, 10.2f), Size(3f, 3.6f), style = line)
                drawRoundRect(outline, Offset(10f, 9.8f), Size(11f, 4.4f), CornerRadius(1.6f), style = line)
                // Clip on the barrel.
                drawLine(outline, Offset(14f, 9.8f), Offset(19.5f, 9.8f), strokeWidth = 1.5f, cap = StrokeCap.Round)
            }
        }
    }
}

@Composable
fun HighlighterIcon(outline: Color, ink: Color, modifier: Modifier = Modifier, size: Dp = 23.dp) {
    Canvas(modifier.size(size)) {
        onGrid {
            rotate(-45f, pivot = Offset(12f, 12f)) {
                val line = Stroke(width = 1.5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                // Wide chisel tip, cut at an angle, filled with ink colour.
                val tip = Path().apply {
                    moveTo(2f, 9.5f); lineTo(6.5f, 8f); lineTo(6.5f, 16f); lineTo(2f, 14f); close()
                }
                drawPath(tip, ink)
                drawPath(tip, outline, style = line)
                // Fat body.
                drawRoundRect(outline, Offset(6.5f, 7f), Size(14.5f, 10f), CornerRadius(2f), style = line)
                // Translucent colour stripe across the body, like the cap colour of a real marker.
                drawRect(ink.copy(alpha = 0.45f), Offset(13f, 7.75f), Size(4f, 8.5f))
            }
        }
    }
}

@Composable
fun EraserIcon(outline: Color, accent: Color, modifier: Modifier = Modifier, size: Dp = 23.dp) {
    Canvas(modifier.size(size)) {
        onGrid {
            val line = Stroke(width = 1.5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            rotate(-45f, pivot = Offset(12f, 10.5f)) {
                // Rubber end (bottom-left), filled.
                drawRoundRect(accent, Offset(3.5f, 7f), Size(6.5f, 7f), CornerRadius(1.5f))
                // Whole block outline, with the divider between rubber and sleeve.
                drawRoundRect(outline, Offset(3.5f, 7f), Size(17f, 7f), CornerRadius(1.5f), style = line)
                drawLine(outline, Offset(10f, 7f), Offset(10f, 14f), strokeWidth = 1.5f)
            }
            // Rubbed-out line beneath.
            drawLine(outline, Offset(4f, 21f), Offset(9f, 21f), strokeWidth = 1.5f, cap = StrokeCap.Round)
            drawLine(outline.copy(alpha = 0.35f), Offset(11.5f, 21f), Offset(14f, 21f), strokeWidth = 1.5f, cap = StrokeCap.Round)
        }
    }
}

@Composable
fun LassoIcon(outline: Color, modifier: Modifier = Modifier, size: Dp = 23.dp) {
    Canvas(modifier.size(size)) {
        onGrid {
            // Dashed loop with a little tail, like a rope lasso.
            val dashed = Stroke(width = 1.5f, cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.6f, 2.2f)))
            drawOval(outline, Offset(3f, 3f), Size(18f, 12.5f), style = dashed)
            val tail = Path().apply {
                moveTo(8.5f, 14.8f)
                cubicTo(7f, 17f, 9.5f, 18.5f, 7.5f, 21.5f)
            }
            drawPath(tail, outline, style = Stroke(width = 1.5f, cap = StrokeCap.Round))
            drawCircle(outline, radius = 1.3f, center = Offset(8.5f, 14.8f))
        }
    }
}

/** A short sample of a line style, for the line-style menu and button. */
@Composable
fun LineStyleSample(style: io.github.parthkinkar.openink.canvas.LineStyle, color: Color, modifier: Modifier = Modifier, width: Dp = 56.dp) {
    Canvas(modifier.size(width = width, height = 16.dp)) {
        val w = 2.5.dp.toPx()
        val effect = when (style) {
            io.github.parthkinkar.openink.canvas.LineStyle.SOLID -> null
            io.github.parthkinkar.openink.canvas.LineStyle.DASHED -> PathEffect.dashPathEffect(floatArrayOf(w * 3, w * 2))
            io.github.parthkinkar.openink.canvas.LineStyle.LONG_DASH -> PathEffect.dashPathEffect(floatArrayOf(w * 7, w * 3))
            io.github.parthkinkar.openink.canvas.LineStyle.DOTTED -> PathEffect.dashPathEffect(floatArrayOf(0.01f, w * 2.2f))
        }
        drawLine(
            color, Offset(w, center.y), Offset(this.size.width - w, center.y),
            strokeWidth = w, cap = StrokeCap.Round, pathEffect = effect,
        )
    }
}

/** Eraser size choice: a dashed-feel circle outline whose size matches the eraser. */
@Composable
fun EraserSizeIcon(diameterFraction: Float, color: Color, modifier: Modifier = Modifier, size: Dp = 23.dp) {
    Canvas(modifier.size(size)) {
        drawCircle(
            color = color,
            radius = this.size.minDimension / 2 * diameterFraction,
            style = Stroke(width = 1.5.dp.toPx()),
        )
    }
}

/** Laser pointer: a slim pointer pen and the glowing dot it casts, in the laser colour. */
@Composable
fun LaserIcon(outline: Color, beam: Color, modifier: Modifier = Modifier, size: Dp = 23.dp) {
    Canvas(modifier.size(size)) {
        onGrid {
            // The dot, with a soft halo, at the bottom-left.
            drawCircle(beam.copy(alpha = 0.3f), radius = 3.6f, center = Offset(4.5f, 19.5f))
            drawCircle(beam, radius = 2f, center = Offset(4.5f, 19.5f))
            rotate(-45f, pivot = Offset(12f, 12f)) {
                val line = Stroke(width = 1.5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                // Pointer body and its button.
                drawRoundRect(outline, Offset(9.5f, 10.2f), Size(12f, 3.6f), CornerRadius(1.8f), style = line)
                drawLine(outline, Offset(14.5f, 10.2f), Offset(16.5f, 10.2f), strokeWidth = 2.2f, cap = StrokeCap.Round)
                // Short beam from the tip towards the dot.
                drawLine(beam.copy(alpha = 0.7f), Offset(5f, 12f), Offset(8f, 12f), strokeWidth = 1.3f, cap = StrokeCap.Round)
            }
        }
    }
}

/** Sticky note: a square note in its fill colour with the bottom-right corner folded up. */
@Composable
fun StickyIcon(outline: Color, fill: Color, modifier: Modifier = Modifier, size: Dp = 23.dp) {
    Canvas(modifier.size(size)) {
        onGrid {
            val line = Stroke(width = 1.5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val note = Path().apply {
                moveTo(4f, 4f); lineTo(20f, 4f); lineTo(20f, 14.5f); lineTo(14.5f, 20f); lineTo(4f, 20f); close()
            }
            drawPath(note, fill.copy(alpha = 0.85f))
            drawPath(note, outline, style = line)
            val flap = Path().apply { moveTo(14.5f, 20f); lineTo(14.5f, 14.5f); lineTo(20f, 14.5f) }
            drawPath(flap, outline, style = line)
        }
    }
}

/** Straight edge: a ruler at 45° with tick marks. */
@Composable
fun StraightEdgeIcon(outline: Color, modifier: Modifier = Modifier, size: Dp = 23.dp) {
    Canvas(modifier.size(size)) {
        onGrid {
            rotate(-45f, pivot = Offset(12f, 12f)) {
                val line = Stroke(width = 1.5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                drawRoundRect(outline, Offset(2f, 8.5f), Size(20f, 7f), CornerRadius(1.2f), style = line)
                for (i in 0..4) {
                    val x = 5.5f + i * 3.25f
                    drawLine(outline, Offset(x, 8.5f), Offset(x, if (i % 2 == 0) 12.5f else 11f), strokeWidth = 1.3f, cap = StrokeCap.Round)
                }
            }
        }
    }
}

/** Protractor: a half circle with degree ticks and its centre. */
@Composable
fun ProtractorIcon(outline: Color, modifier: Modifier = Modifier, size: Dp = 23.dp) {
    Canvas(modifier.size(size)) {
        onGrid {
            val line = Stroke(width = 1.5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val arc = Path().apply {
                moveTo(2.5f, 18f)
                arcTo(androidx.compose.ui.geometry.Rect(2.5f, 8.5f, 21.5f, 27.5f), 180f, 180f, false)
                close()
            }
            drawPath(arc, outline, style = line)
            for (i in 1..5) {
                val a = Math.toRadians(i * 30.0)
                val c = kotlin.math.cos(a).toFloat()
                val s = kotlin.math.sin(a).toFloat()
                drawLine(outline, Offset(12f + c * 9.5f, 18f - s * 9.5f), Offset(12f + c * 7f, 18f - s * 7f), strokeWidth = 1.3f, cap = StrokeCap.Round)
            }
            drawCircle(outline, radius = 1.2f, center = Offset(12f, 18f))
        }
    }
}

/** Set square: a right triangle with a triangular hole and ticks along its base. */
@Composable
fun TriangleIcon(outline: Color, modifier: Modifier = Modifier, size: Dp = 23.dp) {
    Canvas(modifier.size(size)) {
        onGrid {
            val line = Stroke(width = 1.5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val outer = Path().apply { moveTo(3.5f, 20.5f); lineTo(20.5f, 20.5f); lineTo(20.5f, 3.5f); close() }
            drawPath(outer, outline, style = line)
            val hole = Path().apply { moveTo(12f, 17.5f); lineTo(17.5f, 17.5f); lineTo(17.5f, 12f); close() }
            drawPath(hole, outline, style = Stroke(width = 1.2f, join = StrokeJoin.Round))
            for (i in 0..3) {
                val x = 6.5f + i * 3.2f
                drawLine(outline, Offset(x, 20.5f), Offset(x, 18.8f), strokeWidth = 1.2f, cap = StrokeCap.Round)
            }
        }
    }
}

/** Lets icon code use a 24×24 coordinate grid at any icon size. */
private inline fun DrawScope.onGrid(block: DrawScope.() -> Unit) {
    val s = size.minDimension / GRID
    scale(s, pivot = Offset.Zero) { block() }
}
