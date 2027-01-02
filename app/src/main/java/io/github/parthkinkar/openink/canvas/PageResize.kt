package io.github.parthkinkar.openink.canvas

import io.github.parthkinkar.openink.model.Page
import io.github.parthkinkar.openink.model.PageStyle
import io.github.parthkinkar.openink.model.PageTemplate
import io.github.parthkinkar.openink.model.PaperSize
import kotlin.math.ceil
import kotlin.math.round
import kotlin.math.roundToInt

/**
 * What a resize made of each stroke and object. Undo steps before and after it look for the very
 * ones they know, so undoing and redoing the resize swaps them rather than making new ones.
 */
internal class ResizePairs<T : Any>(pairs: List<Pair<T, T>>) {
    private val after = java.util.IdentityHashMap<T, T>().apply { pairs.forEach { (old, new) -> put(old, new) } }
    private val before = java.util.IdentityHashMap<T, T>().apply { pairs.forEach { (old, new) -> put(new, old) } }

    /** [item] as it was before the resize ([back]) or is after it; null if it wasn't there then. */
    fun other(item: T, back: Boolean): T? = (if (back) before else after)[item]
}

/** Signed edge deltas, in document points. Existing ink is translated, never scaled. */
object PageResize {
    // The existing custom-paper size limits in PageStyleEditor (50–600 mm).
    val MIN_SIDE = 50f / 25.4f * 72f
    val MAX_SIDE = 600f / 25.4f * 72f

    data class Bounds(val left: Float, val top: Float, val right: Float, val bottom: Float) {
        val finite get() = listOf(left, top, right, bottom).all { it.isFinite() } && left <= right && top <= bottom
        fun union(other: Bounds) = Bounds(minOf(left, other.left), minOf(top, other.top),
            maxOf(right, other.right), maxOf(bottom, other.bottom))
    }

    data class Plan(val left: Float, val top: Float, val right: Float, val bottom: Float,
        val width: Float, val height: Float, val error: String? = null) {
        val valid get() = error == null
        val changed get() = left != 0f || top != 0f || right != 0f || bottom != 0f
        fun styleOf(before: PageStyle): PageStyle = before.copy(
            size = PaperSize.CUSTOM, customWidth = width, customHeight = height, landscape = width > height,
        )
    }

    fun eligible(page: Page): Boolean = page.pdf == null && page.source == null && page.style.own.isEmpty() &&
        page.style.template in setOf(PageTemplate.BLANK, PageTemplate.RULED, PageTemplate.GRID, PageTemplate.DOTTED)

    /** Same pattern spacings as PagePainter, including density. Only origin edges shift the pattern. */
    fun patternStep(style: PageStyle, horizontal: Boolean): Float? = when (style.template) {
        PageTemplate.RULED -> if (horizontal) null else style.spacing(24f)
        PageTemplate.GRID, PageTemplate.DOTTED -> style.spacing(18f)
        else -> null
    }

    /** Only the page geometry belongs to resize history, not independent bookmark changes. */
    fun sameGeometry(live: Page, saved: Page): Boolean = live.id == saved.id &&
        live.style == saved.style && live.pdf == saved.pdf && live.source == saved.source && live.topOffset == saved.topOffset

    /** Restore only the saved page style and cumulative top offset. Other page metadata (e.g. bookmark and its name) stays live. */
    fun restoreStyle(live: Page, saved: Page): Page = live.copy(style = saved.style, topOffset = saved.topOffset)

    /**
     * A coordinate anchored inside the old page must stay on the resized page, even if the margin
     * it used to point at is gone. Pre-existing outside-paper coordinates (centering, page-gap
     * scroll positions) keep their normal meaning; this is not a general ViewState migration.
     */
    fun shiftedViewCoordinate(value: Float, delta: Float, oldSpan: Float, newSpan: Float): Float {
        val shifted = value + delta
        if (!shifted.isFinite() || !oldSpan.isFinite() || !newSpan.isFinite() || oldSpan <= 0f || newSpan <= 0f) return value
        return if (value in 0f..oldSpan) shifted.coerceIn(0f,newSpan) else shifted
    }

    /** Last guide's index, using the same start, end and stepping as PagePainter.drawLines. */
    private fun lastGuide(span: Float, first: Float, step: Float, ruled: Boolean, dotted: Boolean): Int {
        if (dotted) return ((span - first) / step).toInt().coerceAtLeast(0)
        val end = span - if (ruled) 24f else 0f
        var at = first
        var index = -1
        while (at < end) { index++; at += step }
        return index
    }

    /**
     * Whole-line shifts preserve the phase, but the first/last *printed* guide may still disappear
     * (e.g. ruled paper's fixed top/bottom margins, or grid's first line one step from the edge).
     * Conservatively protect old guides adjacent to content within half a line step, rather than
     * pretend a removed guide still exists merely because the ink fits the new rectangle.
     */
    private fun losesGuide(style: PageStyle, newSpan: Float, leading: Float, trailing: Float,
                           low: Float, high: Float, horizontal: Boolean): Boolean {
        if (leading >= 0f && trailing >= 0f) return false
        val step = patternStep(style, horizontal) ?: return false
        val ruled = style.template == PageTemplate.RULED
        val dotted = style.template == PageTemplate.DOTTED
        val oldSpan = if (horizontal) style.width else style.height
        val first = if (ruled) 72f else step
        // Only bounded page dimensions are allowed; reject an abnormal old size rather than loop.
        if (oldSpan !in MIN_SIDE..MAX_SIDE) return true
        val oldLast = lastGuide(oldSpan,first,step,ruled,dotted)
        val newLast = lastGuide(newSpan,first,step,ruled,dotted)
        val shift = (leading / step).roundToInt()
        for (index in 0..oldLast) {
            val guide = first + index * step
            if (guide >= low - step / 2 && guide <= high + step / 2 && index + shift !in 0..newLast)
                return true
        }
        return false
    }

    /** For patterned paper round growth up and shrink toward zero: never remove more than requested. */
    private fun snap(delta: Float, step: Float?): Float {
        if (step == null || delta == 0f) return delta
        val units = delta.toDouble() / step
        // The buttons/drag produce n * step in Float. Its exact stored value can be a few
        // millionths of a step above n; ceil() would unexpectedly add another whole line.
        // Recognize that exact representable multiple, not an arbitrary fixed tolerance.
        val whole = (round(units) * step).toFloat()
        return if (delta == whole) delta else (ceil(units) * step).toFloat()
    }

    fun plan(style: PageStyle, left: Float, top: Float, right: Float, bottom: Float, content: Bounds? = null): Plan {
        if (!listOf(style.width, style.height, left, top, right, bottom).all { it.isFinite() })
            return Plan(0f, 0f, 0f, 0f, style.width, style.height, "Enter a valid size.")
        val dx = snap(left, patternStep(style, horizontal = true))
        val dy = snap(top, patternStep(style, horizontal = false))
        val width = style.width + dx + right
        val height = style.height + dy + bottom
        val error = when {
            width !in MIN_SIDE..MAX_SIDE || height !in MIN_SIDE..MAX_SIDE -> "Page sides must be 50–600 mm."
            content != null && !content.finite -> "Could not verify all page content."
            // Only a shrinking edge can cut additional content. Existing content beyond an unchanged
            // edge (e.g. an old cropped stroke) must not prevent space being added elsewhere.
            content != null && ((dx < 0f && content.left < -dx) ||
                (dy < 0f && content.top < -dy) ||
                (right < 0f && content.right > style.width + right) ||
                (bottom < 0f && content.bottom > style.height + bottom)) ->
                "This would cut off writing or an object, including hidden or locked content."
            content != null && (losesGuide(style,width,dx,right,content.left,content.right,true) ||
                losesGuide(style,height,dy,bottom,content.top,content.bottom,false)) ->
                "This would remove a paper line or dot next to existing content."
            else -> null
        }
        return Plan(dx, dy, right, bottom, width, height, error)
    }
}
