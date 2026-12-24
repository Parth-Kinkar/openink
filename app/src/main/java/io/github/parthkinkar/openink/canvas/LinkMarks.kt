package io.github.parthkinkar.openink.canvas

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import io.github.parthkinkar.openink.model.Element
import io.github.parthkinkar.openink.model.LinkMarkElement
import kotlin.math.cos
import kotlin.math.sin

/** Drawing and finding the link badges on pages ([LinkMarkElement]): a small circle with a link glyph. */
object LinkMarks {
    private const val BLUE = 0xFF3B5BDB.toInt()

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = 0xFFE8EDFF.toInt() }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = BLUE; strokeCap = Paint.Cap.ROUND }

    /** Draws the badge; the canvas is at the box centre, already rotated (see ElementPainter). */
    fun draw(canvas: Canvas, e: LinkMarkElement) {
        val r = e.markSize / 2
        val x = e.circleX
        val y = e.circleY
        canvas.drawCircle(x, y, r, fill)
        line.strokeWidth = e.markSize * 0.07f
        canvas.drawCircle(x, y, r - line.strokeWidth / 2, line)
        // The link: the outer halves of two rounded links and the bar joining them.
        line.strokeWidth = e.markSize * 0.085f
        val h = r * 0.27f
        val out = r * 0.62f
        val gap = r * 0.16f
        val save = canvas.save()
        canvas.translate(x, y)
        for (side in 0..1) {
            canvas.drawArc(RectF(-out, -h, -out + 2 * h, h), 90f, 180f, false, line)
            canvas.drawLine(-out + h, -h, -gap, -h, line)
            canvas.drawLine(-out + h, h, -gap, h, line)
            canvas.rotate(180f)
        }
        canvas.drawLine(-r * 0.24f, 0f, r * 0.24f, 0f, line)
        canvas.restoreToCount(save)
    }

    /** Region coordinates of a badge's centre (rotation included). */
    fun circleCenter(e: LinkMarkElement): Pair<Float, Float> {
        val a = Math.toRadians(e.rotation.toDouble())
        val x = e.circleX; val y = e.circleY
        return (e.cx + x * cos(a) - y * sin(a)).toFloat() to (e.cy + x * sin(a) + y * cos(a)).toFloat()
    }

    /** The badge at (x, y) (region coordinates), with [slop] extra reach. */
    fun hit(elements: List<Element>, x: Float, y: Float, slop: Float): LinkMarkElement? =
        elements.asReversed().firstOrNull { e ->
            e is LinkMarkElement && run {
                val (cx, cy) = circleCenter(e)
                val reach = e.markSize / 2 + slop
                (x - cx) * (x - cx) + (y - cy) * (y - cy) <= reach * reach
            }
        } as LinkMarkElement?
}
