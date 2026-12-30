package io.github.parthkinkar.openink.canvas

import android.graphics.Canvas
import android.graphics.Paint
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.LineHeightSpan
import android.text.style.MetricAffectingSpan
import io.github.parthkinkar.openink.model.TextElement
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * A text box laid out. Android puts lines on whole units, which in points would be too coarse for
 * text that sits on printed lines, so boxes with their own spacing are laid out [unit] times larger
 * and drawn smaller. Everything here is in points, from the text's top-left corner.
 */
class TextBoxLayout(private val inner: StaticLayout, private val unit: Float) {
    val height get() = inner.height / unit
    val lineCount get() = inner.lineCount
    fun getLineForOffset(offset: Int) = inner.getLineForOffset(offset)
    fun getLineForVertical(y: Float) = inner.getLineForVertical((y * unit).toInt())
    fun getLineStart(line: Int) = inner.getLineStart(line)
    fun getLineEnd(line: Int) = inner.getLineEnd(line)
    fun getLineTop(line: Int) = inner.getLineTop(line) / unit
    fun getLineBottom(line: Int) = inner.getLineBottom(line) / unit
    fun getLineBaseline(line: Int) = inner.getLineBaseline(line) / unit
    fun getLineLeft(line: Int) = inner.getLineLeft(line) / unit
    fun getLineRight(line: Int) = inner.getLineRight(line) / unit
    fun getPrimaryHorizontal(offset: Int) = inner.getPrimaryHorizontal(offset) / unit

    fun draw(canvas: Canvas) {
        if (unit == 1f) { inner.draw(canvas); return }
        val save = canvas.save()
        canvas.scale(1 / unit, 1 / unit)
        inner.draw(canvas)
        canvas.restoreToCount(save)
    }
}

/** Every line exactly [height] high, its letters standing [descent] above the line's lower edge. */
internal class ExactLineSpan(private val height: Int, private val descent: Int) : LineHeightSpan {
    override fun chooseHeight(text: CharSequence, start: Int, end: Int, spanstartv: Int, lineHeight: Int, fm: Paint.FontMetricsInt) {
        fm.descent = descent
        fm.bottom = descent
        fm.ascent = descent - height
        fm.top = fm.ascent
    }
}

/** Wider spaces between words, by [em] of the text's size. */
internal class WordSpaceSpan(private val em: Float) : MetricAffectingSpan() {
    override fun updateMeasureState(paint: TextPaint) { paint.letterSpacing += em }
    override fun updateDrawState(paint: TextPaint) { paint.letterSpacing += em }
}

/**
 * The paper's printed lines around a point, in document coordinates: [first], [first] + [spacing], …
 * up to [last]; on grid and dotted paper also its columns, every [columnStep] from [columnStart] (0 = none).
 */
class TextGuide(val first: Float, val spacing: Float, val last: Float, val columnStart: Float = 0f, val columnStep: Float = 0f)

/** Where text goes that snaps to the paper's lines (plain numbers: unit-tested). */
object TextSnap {
    /** How many printed lines one line of text takes that needs [height]. Letters may reach a little into the line above. */
    fun rows(height: Float, spacing: Float): Int = ceil(height / spacing - 0.25f).toInt().coerceAtLeast(1)

    /** The printed line nearest to [y]. */
    fun line(g: TextGuide, y: Float): Float {
        val steps = ((g.last - g.first) / g.spacing).roundToInt().coerceAtLeast(0)
        return g.first + ((y - g.first) / g.spacing).roundToInt().coerceIn(0, steps) * g.spacing
    }

    /** The column nearest to [x], or [x] itself on paper without columns. */
    fun column(g: TextGuide, x: Float): Float =
        if (g.columnStep <= 0f) x else g.columnStart + ((x - g.columnStart) / g.columnStep).roundToInt() * g.columnStep

    fun upright(rotation: Float): Boolean = abs(((rotation % 360f) + 540f) % 360f - 180f) < 0.5f
}

/** Changes to a text box that keep its place: a new width, and standing on the paper's lines. */
object TextFit {
    /** [e] made [width] wide, the text wrapped again. Its top edge stays, and the side opposite [side] (-1 left, 1 right) too. */
    fun widened(e: TextElement, side: Int, width: Float): TextElement {
        val w = width.coerceAtLeast(maxOf(TextMeasure.MIN_WIDTH, e.fontSize + 2 * TextMeasure.PAD))
        return moved(e, e.copy(width = w), side * (w - e.width) / 2)
    }

    /**
     * The [width] wanted for [e] (document coordinates), changed so that text that snaps still starts
     * at a column of the paper when its left side is pulled.
     */
    fun onColumn(e: TextElement, side: Int, width: Float, guide: TextGuide?): Float {
        if (side > 0 || !e.snap || guide == null || guide.columnStep <= 0f || e.align == "CENTER" || e.align == "RIGHT" || !TextSnap.upright(e.rotation)) return width
        val right = e.cx + e.width / 2
        return right - (TextSnap.column(guide, right - width + TextMeasure.PAD) - TextMeasure.PAD)
    }

    /** [e] as high as its text, its top edge where it was. */
    fun height(e: TextElement): TextElement = moved(e, e, 0f)

    private fun moved(before: TextElement, after: TextElement, dx: Float): TextElement {
        val h = TextMeasure.height(after)
        val dy = (h - before.height) / 2
        val a = Math.toRadians(before.rotation.toDouble())
        return after.copy(
            height = h,
            cx = before.cx + (dx * cos(a) - dy * sin(a)).toFloat(),
            cy = before.cy + (dx * sin(a) + dy * cos(a)).toFloat(),
        )
    }

    /**
     * [e] (document coordinates) with its letters on the lines of [guide], if it snaps and the paper
     * has lines; otherwise with its own line spacing. [sideways]: also move it to the nearest column.
     * [tapped]: it was just placed with its top edge at the tap, so it takes the line under the tap.
     */
    fun snapped(e: TextElement, guide: TextGuide?, sideways: Boolean = true, tapped: Boolean = false): TextElement {
        if (!e.snap || guide == null || guide.spacing < 2f || !TextSnap.upright(e.rotation)) {
            return if (e.lineHeight == 0f) e else height(e.copy(lineHeight = 0f))
        }
        val rows = TextSnap.rows(TextMeasure.naturalLine(e) * e.lineSpacing, guide.spacing)
        val next = e.copy(lineHeight = rows * guide.spacing)
        val toBaseline = TextMeasure.PAD + next.lineHeight - TextMeasure.descentIn(next, next.lineHeight)
        val top = e.cy - e.height / 2
        val near = if (tapped) top + 0.5f * guide.spacing else top + toBaseline
        val h = TextMeasure.height(next)
        val left = e.cx - e.width / 2 + TextMeasure.PAD
        val dx = if (sideways && e.align != "CENTER" && e.align != "RIGHT") TextSnap.column(guide, left) - left else 0f
        return next.copy(cx = e.cx + dx, cy = TextSnap.line(guide, near) - toBaseline + h / 2, height = h)
    }
}
