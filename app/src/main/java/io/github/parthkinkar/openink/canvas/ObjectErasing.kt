package io.github.parthkinkar.openink.canvas

import android.graphics.RectF
import androidx.ink.brush.InputToolType
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.ink.strokes.StrokeInput
import io.github.parthkinkar.openink.model.ShapeElement
import io.github.parthkinkar.openink.model.ShapeKind
import io.github.parthkinkar.openink.model.TextElement
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Erasing parts of objects. All coordinates are the object's region coordinates.
 *
 * - A shape under the partial eraser becomes ordinary ink with the same look ([shapeAsInk]), which
 *   the partial eraser then cuts like any stroke.
 * - Text loses only the words the eraser touches ([eraseWords]).
 */
object ObjectErasing {
    private const val SAMPLE_MS = 12L

    /** The shape's outline as ink strokes (an arrow is two: the line and its head), of the moment it was drawn. */
    fun shapeAsInk(e: ShapeElement): List<Stroke> {
        // Only a fill: it has no line that could stay.
        if (ShapeOutlines.borderless(e)) return emptyList()
        val hw = e.width / 2
        val hh = e.height / 2
        val rounded = e.shape == ShapeKind.RECTANGLE && e.cornerRadius > 0f
        val outlines: List<List<Pair<Float, Float>>> = if (rounded) emptyList() else when (e.shape) {
            // Straight parts are separate strokes: Ink smooths a stroke's sharp turns, which would
            // round the corners.
            ShapeKind.LINE -> listOf(listOf(-hw to 0f, hw to 0f))
            ShapeKind.ARROW -> {
                val head = (e.strokeWidth * 4).coerceAtLeast(6f)
                listOf(listOf(-hw to 0f, hw to 0f), listOf(hw - head to -head * 0.6f, hw to 0f), listOf(hw to 0f, hw - head to head * 0.6f))
            }
            ShapeKind.RECTANGLE -> listOf(
                listOf(-hw to -hh, hw to -hh), listOf(hw to -hh, hw to hh), listOf(hw to hh, -hw to hh), listOf(-hw to hh, -hw to -hh),
            )
            ShapeKind.ELLIPSE -> listOf((0..96).map { i ->
                val t = 2 * Math.PI * i / 96
                (hw * cos(t)).toFloat() to (hh * sin(t)).toFloat()
            })
            else -> emptyList()
        }
        val style = LineStyle.entries.firstOrNull { it.name == e.lineStyle } ?: LineStyle.SOLID
        val lines = outlines.map { it to style } + when {
            outlines.isNotEmpty() -> emptyList()
            else -> ShapeOutlines.of(e).flatMap { o -> o.parts.map { part -> part.map { it.x to it.y } to if (o.hidden) LineStyle.DASHED else style } }
        }
        val brushes = lines.map { it.second }.distinct().associateWith { Brushes.shapeBrush(e.strokeArgb, e.strokeWidth, it) }
        val a = Math.toRadians(e.rotation.toDouble())
        val c = cos(a).toFloat()
        val s = sin(a).toFloat()
        return lines.mapNotNull { (points, line) ->
            val batch = MutableStrokeInputBatch()
            var time = 0L
            // Ink evens out what lies close in time: samples too quick after one another flatten the curves.
            // Dense samples (every ~2 pt), so the eraser can cut anywhere along the outline.
            for (k in 0 until points.size - 1) {
                val (x0, y0) = points[k]
                val (x1, y1) = points[k + 1]
                val steps = (hypot(x1 - x0, y1 - y0) / 2f).toInt().coerceAtLeast(1)
                for (step in 0 until steps + if (k == points.size - 2) 1 else 0) {
                    val t = step.toFloat() / steps
                    val lx = x0 + (x1 - x0) * t
                    val ly = y0 + (y1 - y0) * t
                    batch.add(StrokeInput.create(
                        x = e.cx + lx * c - ly * s,
                        y = e.cy + lx * s + ly * c,
                        elapsedTimeMillis = time.also { time += SAMPLE_MS },
                        toolType = InputToolType.TOUCH,
                    ))
                }
            }
            runCatching { Stroke(brushes.getValue(line), batch) }.getOrNull()?.also {
                InkMarks.set(it, e.moment)
                InkMarks.setLayer(it, e.layerId)
            }
        }
    }

    /** The words (character ranges) of [e] that the eraser swipe (ax,ay)–(bx,by) with radius [r] touches. */
    fun touchedWords(e: TextElement, ax: Float, ay: Float, bx: Float, by: Float, r: Float): List<IntRange> {
        // The swipe in the text's own frame: (0,0) = top-left of the text inside the box margin.
        val a = Math.toRadians(-e.rotation.toDouble())
        val c = cos(a).toFloat()
        val s = sin(a).toFloat()
        val ox = e.width / 2 - TextMeasure.PAD
        val oy = e.height / 2 - TextMeasure.PAD
        fun lx(x: Float, y: Float) = (x - e.cx) * c - (y - e.cy) * s + ox
        fun ly(x: Float, y: Float) = (x - e.cx) * s + (y - e.cy) * c + oy
        val p = floatArrayOf(lx(ax, ay), ly(ax, ay), lx(bx, by), ly(bx, by))

        val layout = TextMeasure.boxLayout(e, e.width)
        val touched = ArrayList<IntRange>()
        val rect = RectF()
        for (word in Regex("\\S+").findAll(e.text)) {
            val start = word.range.first
            val end = word.range.last + 1
            val firstLine = layout.getLineForOffset(start)
            val lastLine = layout.getLineForOffset(end - 1)
            val hit = (firstLine..lastLine).any { line ->
                val x0 = if (line == firstLine) layout.getPrimaryHorizontal(start) else layout.getLineLeft(line)
                val x1 = if (line == lastLine) layout.getPrimaryHorizontal(end).let { if (layout.getLineForOffset(end) != line) layout.getLineRight(line) else it } else layout.getLineRight(line)
                rect.set(minOf(x0, x1) - r, layout.getLineTop(line) - r, maxOf(x0, x1) + r, layout.getLineBottom(line) + r)
                segmentHitsRect(p, rect)
            }
            if (hit) touched += start until end
        }
        return touched
    }

    /**
     * The text box without the words [ranges]; null if no text is left. Each word goes with one
     * neighbouring space so no double spaces remain. The box keeps its width and top edge.
     */
    fun removeWords(e: TextElement, ranges: Collection<IntRange>): TextElement? {
        if (ranges.isEmpty()) return e
        val text = StringBuilder(e.text)
        for (range in ranges.sortedBy { it.first }.asReversed()) {
            if (range.last >= text.length) continue
            var from = range.first
            var to = range.last + 1
            if (to < text.length && text[to] == ' ') to++ else if (from > 0 && text[from - 1] == ' ') from--
            text.delete(from, to)
        }
        val remaining = text.toString()
        if (remaining.isBlank()) return null
        val updated = e.copy(text = remaining)
        val h = TextMeasure.height(updated)
        val shift = (h - e.height) / 2
        val rot = Math.toRadians(e.rotation.toDouble())
        return updated.copy(height = h, cx = e.cx - shift * sin(rot).toFloat(), cy = e.cy + shift * cos(rot).toFloat())
    }

    /** The swipe segment [p] (x0,y0,x1,y1) touches or crosses [rect]. */
    private fun segmentHitsRect(p: FloatArray, rect: RectF): Boolean {
        if (rect.contains(p[0], p[1]) || rect.contains(p[2], p[3])) return true
        // Sample along the segment (swipe segments are short: consecutive touch samples).
        val len = hypot(p[2] - p[0], p[3] - p[1])
        val steps = (len / 2f).toInt().coerceIn(1, 200)
        for (i in 1 until steps) {
            val t = i.toFloat() / steps
            if (rect.contains(p[0] + (p[2] - p[0]) * t, p[1] + (p[3] - p[1]) * t)) return true
        }
        return false
    }
}
