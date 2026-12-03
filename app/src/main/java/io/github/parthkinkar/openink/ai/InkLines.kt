package io.github.parthkinkar.openink.ai

import android.graphics.RectF
import androidx.ink.strokes.Stroke
import androidx.ink.strokes.StrokeInput
import io.github.parthkinkar.openink.canvas.Brushes
import kotlin.math.abs
import kotlin.math.max

/** A stroke and where its region sits: add ([dx], [dy]) to its samples. */
class PlacedStroke(val stroke: Stroke, val dx: Float = 0f, val dy: Float = 0f)

/** One line of handwriting: its strokes in the order written, and the box around them. */
class InkLine(val strokes: List<PlacedStroke>, val box: RectF)

/**
 * Splits a page of ink into lines of writing, because the recognizer reads one line at a time.
 * Strokes join a line whose middle is at about their height and that isn't far to the side;
 * highlighter ink, long rules and big drawings are left out.
 */
object InkLines {

    private class Item(val order: Int, val stroke: PlacedStroke, val box: RectF)

    private class Line(first: Item) {
        val items = mutableListOf(first)
        val box = RectF(first.box)
        private var sum = first.box.centerY()
        private var weight = 1
        val middle get() = sum / weight

        /** Dots and crossbars join a line but don't move its middle. */
        fun add(item: Item, small: Boolean) {
            items += item
            box.union(item.box)
            if (!small) {
                sum += item.box.centerY()
                weight++
            }
        }
    }

    fun boundsOf(s: PlacedStroke): RectF? {
        val inputs = s.stroke.inputs
        if (inputs.size == 0) return null
        val p = StrokeInput()
        var l = Float.MAX_VALUE
        var t = Float.MAX_VALUE
        var r = -Float.MAX_VALUE
        var b = -Float.MAX_VALUE
        for (i in 0 until inputs.size) {
            inputs.populate(i, p)
            l = minOf(l, p.x); r = maxOf(r, p.x)
            t = minOf(t, p.y); b = maxOf(b, p.y)
        }
        return RectF(l + s.dx, t + s.dy, r + s.dx, b + s.dy)
    }

    fun group(strokes: List<PlacedStroke>): List<InkLine> {
        val all = strokes.filter { !Brushes.isHighlighter(it.stroke.brush.family) }
            .mapIndexedNotNull { i, s -> boundsOf(s)?.let { Item(i, s, it) } }
        if (all.isEmpty()) return emptyList()
        // Typical letter height: a high-ish percentile, so dots and dashes don't pull it down.
        val heights = all.map { it.box.height() }.sorted()
        val h = heights[(heights.size * 7 / 10).coerceAtMost(heights.lastIndex)].coerceIn(5f, 80f)
        val writing = all.filter {
            val b = it.box
            b.height() <= 5 * h && b.width() <= 30 * h && !(b.height() < 0.15f * h && b.width() > 5 * h)
        }

        fun gap(a: RectF, b: RectF) = max(0f, max(a.left - b.right, b.left - a.right))

        val lines = mutableListOf<Line>()
        for (item in writing) {
            val small = item.box.height() < 0.4f * h
            val reach = if (small) 1.1f * h else 0.75f * h
            val line = lines.filter { abs(item.box.centerY() - it.middle) <= reach && gap(item.box, it.box) <= 4 * h }
                .minByOrNull { abs(item.box.centerY() - it.middle) + gap(item.box, it.box) / 8 }
            if (line != null) line.add(item, small) else lines += Line(item)
        }
        // Lines written in pieces (a word added later) come together.
        var merged = true
        while (merged) {
            merged = false
            outer@ for (i in lines.indices) for (j in i + 1 until lines.size) {
                val a = lines[i]
                val b = lines[j]
                if (abs(a.middle - b.middle) <= 0.6f * h && gap(a.box, b.box) <= 4 * h) {
                    b.items.forEach { a.add(it, it.box.height() < 0.4f * h) }
                    lines.removeAt(j)
                    merged = true
                    break@outer
                }
            }
        }
        return lines.sortedWith(compareBy<Line>({ it.middle }, { it.box.left }))
            .map { line -> InkLine(line.items.sortedBy { it.order }.map { it.stroke }, line.box) }
    }
}
