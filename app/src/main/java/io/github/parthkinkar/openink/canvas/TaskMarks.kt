package io.github.parthkinkar.openink.canvas

import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.ink.strokes.Stroke
import io.github.parthkinkar.openink.model.Element
import io.github.parthkinkar.openink.model.TaskMarkElement
import java.util.WeakHashMap
import kotlin.math.cos
import kotlin.math.sin

/**
 * Drawing the to-do ticks on pages ([TaskMarkElement]) and fading the ink of ticked tasks.
 * Whether a task is ticked lives in the to-do list; [isDone] is set by the app at start, so the
 * screen, thumbnails and PDF exports all show the same state.
 */
object TaskMarks {
    /** Ticked? (taskId → done). */
    @Volatile var isDone: (String) -> Boolean = { false }

    /** Ink of a ticked task is drawn at this share of its opacity. */
    private const val FADE = 0.38f
    private const val BLUE = 0xFF3B5BDB.toInt()

    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = BLUE }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = BLUE }
    private val check = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = 0xFFFFFFFF.toInt(); strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }

    /** Draws the circle; the canvas is at the box centre, already rotated (see ElementPainter). */
    fun draw(canvas: Canvas, e: TaskMarkElement) {
        val r = e.markSize / 2
        val x = e.circleX
        val y = e.circleY
        if (isDone(e.taskId)) {
            canvas.drawCircle(x, y, r, fill)
            check.strokeWidth = e.markSize * 0.12f
            val p = Path().apply {
                moveTo(x - r * 0.45f, y + r * 0.02f)
                lineTo(x - r * 0.1f, y + r * 0.36f)
                lineTo(x + r * 0.48f, y - r * 0.34f)
            }
            canvas.drawPath(p, check)
        } else {
            ring.strokeWidth = e.markSize * 0.11f
            canvas.drawCircle(x, y, r - ring.strokeWidth / 2, ring)
        }
    }

    /** Region coordinates of a mark's circle centre (rotation included). */
    fun circleCenter(e: TaskMarkElement): Pair<Float, Float> {
        val a = Math.toRadians(e.rotation.toDouble())
        val x = e.circleX; val y = e.circleY
        return (e.cx + x * cos(a) - y * sin(a)).toFloat() to (e.cy + x * sin(a) + y * cos(a)).toFloat()
    }

    /** The mark whose circle is at (x, y) (region coordinates), with [slop] extra reach. */
    fun hit(elements: List<Element>, x: Float, y: Float, slop: Float): TaskMarkElement? =
        elements.asReversed().firstOrNull { e ->
            e is TaskMarkElement && run {
                val (cx, cy) = circleCenter(e)
                val reach = e.markSize / 2 + slop
                (x - cx) * (x - cx) + (y - cy) * (y - cy) <= reach * reach
            }
        } as TaskMarkElement?

    private val faded = WeakHashMap<Stroke, Stroke>()

    /**
     * For the strokes of a region with [elements]: a function giving the faded copy of a stroke that
     * lies (by its middle) inside a ticked mark's box, or null when nothing is ticked there.
     */
    fun dimmer(elements: List<Element>): ((Stroke) -> Stroke)? {
        val done = elements.filterIsInstance<TaskMarkElement>().filter { isDone(it.taskId) }
        if (done.isEmpty()) return null
        val inverse = done.map { e ->
            Matrix().apply { setRotate(-e.rotation, e.cx, e.cy) } to RectF(e.cx - e.width / 2 + e.markSize, e.cy - e.height / 2, e.cx + e.width / 2, e.cy + e.height / 2)
        }
        val pt = FloatArray(2)
        return { s ->
            val box = s.shape.computeBoundingBox()
            if (box == null) s else {
                val inside = inverse.any { (m, r) ->
                    pt[0] = (box.xMin + box.xMax) / 2; pt[1] = (box.yMin + box.yMax) / 2
                    m.mapPoints(pt)
                    r.contains(pt[0], pt[1])
                }
                if (!inside) s else synchronized(faded) {
                    faded.getOrPut(s) {
                        val argb = s.brush.colorIntArgb
                        val alpha = ((argb ushr 24) * FADE).toInt().coerceIn(0, 255)
                        s.copy(s.brush.copyWithColorIntArgb((alpha shl 24) or (argb and 0xFFFFFF)))
                    }
                }
            }
        }
    }
}
