package io.github.parthkinkar.openink.canvas

import android.graphics.Matrix
import io.github.parthkinkar.openink.model.Element
import io.github.parthkinkar.openink.model.ImageElement
import io.github.parthkinkar.openink.model.LinkBox
import io.github.parthkinkar.openink.model.LinkMarkElement
import io.github.parthkinkar.openink.model.PdfPageElement
import io.github.parthkinkar.openink.model.RecordingMarkElement
import io.github.parthkinkar.openink.model.ShapeElement
import io.github.parthkinkar.openink.model.StickyElement
import io.github.parthkinkar.openink.model.TableElement
import io.github.parthkinkar.openink.model.TapeElement
import io.github.parthkinkar.openink.model.TaskMarkElement
import io.github.parthkinkar.openink.model.TextElement
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/** Where selected things are lined up: at a side or the middle of the box around them, or of the page. */
enum class AlignTo(val label: String, private val sideways: Boolean, private val at: Float) {
    LEFT("Align left", true, 0f), CENTER("Align centre", true, 0.5f), RIGHT("Align right", true, 1f),
    TOP("Align top", false, 0f), MIDDLE("Align middle", false, 0.5f), BOTTOM("Align bottom", false, 1f);

    /** How far [box] goes to be there in [within]. */
    fun shift(box: LinkBox, within: LinkBox): Pair<Float, Float> {
        fun by(from: Float, to: Float, start: Float, end: Float) = start + (end - start - (to - from)) * at - from
        return if (sideways) by(box.left, box.right, within.left, within.right) to 0f else 0f to by(box.top, box.bottom, within.top, within.bottom)
    }
}

/** [list] (back to front) with the [picked] ones in front of all others, or behind them; nothing goes behind [paper]. */
internal fun <T> reordered(list: List<T>, front: Boolean, paper: (T) -> Boolean, picked: (T) -> Boolean): List<T> {
    val (up, rest) = list.partition(picked)
    if (front) return rest + up
    val at = rest.indexOfLast(paper) + 1
    return rest.take(at) + up + rest.drop(at)
}

/** Resizing a selection freely, [sx] times as wide and [sy] times as high. Text and notes keep their proportions. */
internal object Stretch {
    /** Lines, borders and marks get thicker by this. */
    fun even(sx: Float, sy: Float) = sqrt(sx * sy)

    /** The two factors of [transform] if it only resizes, and by different ones; else null. */
    fun of(transform: Matrix): Pair<Float, Float>? {
        val v = FloatArray(9).also(transform::getValues)
        val sx = v[Matrix.MSCALE_X]
        val sy = v[Matrix.MSCALE_Y]
        return if (v[Matrix.MSKEW_X] != 0f || v[Matrix.MSKEW_Y] != 0f || sx <= 0f || sy <= 0f || abs(sx - sy) < 1e-4f) null else sx to sy
    }

    /** [e] resized, its centre now at [cx], [cy]. A turned box stays a box: each of its sides gets as long as it would be. */
    fun element(e: Element, sx: Float, sy: Float, cx: Float, cy: Float): Element {
        val s = even(sx, sy)
        val a = Math.toRadians(e.rotation.toDouble())
        val w = (e.width * hypot(cos(a) * sx, sin(a) * sy)).toFloat()
        val h = (e.height * hypot(sin(a) * sx, cos(a) * sy)).toFloat()
        return when (e) {
            is ShapeElement -> if (e.shape in ShapeHandles.STRAIGHT) e.copy(
                cx = cx, cy = cy, width = w, height = e.height * s, rotation = Math.toDegrees(atan2(sin(a) * sy, cos(a) * sx)).toFloat(), strokeWidth = e.strokeWidth * s,
            ) else e.copy(cx = cx, cy = cy, width = w, height = h, strokeWidth = e.strokeWidth * s, cornerRadius = e.cornerRadius * s)
            is ImageElement -> e.copy(cx = cx, cy = cy, width = w, height = h, borderWidth = e.borderWidth * s)
            is TapeElement, is PdfPageElement -> e.placed(cx, cy, w, h, e.rotation)
            is TableElement -> e.resized(cx, cy, w, h)
            is TextElement -> {
                // Its lines break anew; the box starts where it would have.
                val wide = w.coerceAtLeast(TextMeasure.MIN_WIDTH)
                val high = TextMeasure.height(e, wide)
                val down = (high - h) / 2
                e.copy(cx = cx - (sin(a) * down).toFloat(), cy = cy + (cos(a) * down).toFloat(), width = wide, height = high)
            }
            is StickyElement, is RecordingMarkElement -> e.placed(cx, cy, e.width * s, e.height * s, e.rotation)
            is TaskMarkElement -> e.copy(cx = cx, cy = cy, width = w, height = h, markSize = e.markSize * s)
            is LinkMarkElement -> e.copy(cx = cx, cy = cy, width = w, height = h, markSize = e.markSize * s, room = e.room?.times(s))
        }
    }
}
