package io.github.parthkinkar.openink.canvas

import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * "Tidy up" for handwriting: finds lines and words in the selected ink and works out how each word
 * should move so that lines are level, words are about equally big and evenly spaced, and lines sit
 * on the paper's printed lines. Letters keep their shapes: a word is only moved, turned and scaled
 * as a whole. Plain maths on pen samples (document coordinates, y down), so it can be unit-tested.
 */
object Tidy {

    /** Taller strokes (points, about 3 cm) are drawings, not letters. */
    private const val BIGGEST_LETTER = 90f

    /** One stroke's samples. */
    class Ink(val xs: FloatArray, val ys: FloatArray) {
        val left = xs.min()
        val right = xs.max()
        val top = ys.min()
        val bottom = ys.max()
        val width get() = right - left
        val height get() = bottom - top
        /** How far the ink strays from a straight line between its ends: small for rules, at any slope. */
        val bend: Float get() {
            val dx = xs.last() - xs[0]
            val dy = ys.last() - ys[0]
            val length = hypot(dx, dy)
            if (length < 0.01f) return max(width, height)
            return xs.indices.maxOf { abs((xs[it] - xs[0]) * dy - (ys[it] - ys[0]) * dx) / length }
        }
        val cx get() = (left + right) / 2
        val cy get() = (top + bottom) / 2
    }

    /** Printed lines at [first], [first] + [spacing], … up to [last]. */
    class Guide(val first: Float, val spacing: Float, val last: Float)

    /**
     * What fully tidying does to one word: turn by [degrees] and scale by [scale] about
     * ([px], [py]) (the left end of its baseline), then move by ([dx], [dy]).
     */
    class Move(val px: Float, val py: Float, val degrees: Float, val scale: Float, val dx: Float, val dy: Float) {
        /** A point after the move, at [t] from 0 (as written) to 1 (fully tidy). */
        fun map(x: Float, y: Float, t: Float): Pair<Float, Float> {
            val a = Math.toRadians((degrees * t).toDouble())
            val s = 1 + (scale - 1) * t
            val rx = (x - px) * s
            val ry = (y - py) * s
            return (px + rx * cos(a) - ry * sin(a) + dx * t).toFloat() to (py + rx * sin(a) + ry * cos(a) + dy * t).toFloat()
        }
    }

    /** [moves]: one per stroke given to [plan]; null = this stroke stays (a drawing, a long rule). */
    class Plan(val moves: List<Move?>, val lineCount: Int, private val words: List<Pair<Ink, Move>>) {
        private fun distance(b: Ink, x: Float, y: Float) = max(max(b.left - x, x - b.right), 0f) + max(max(b.top - y, y - b.bottom), 0f)

        private fun nearest(x: Float, y: Float, reach: Float): Pair<Ink, Move>? =
            words.minByOrNull { distance(it.first, x, y) }?.takeIf { distance(it.first, x, y) <= reach }

        /** How a mark at a point (a link badge) moves: along with the nearest word. Null when none is near. */
        fun follow(x: Float, y: Float, reach: Float): Move? {
            val (box, m) = nearest(x, y, reach) ?: return null
            // Where the nearest point of the word ends up.
            val nx = x.coerceIn(box.left, box.right)
            val ny = y.coerceIn(box.top, box.bottom)
            val (tx, ty) = m.map(nx, ny, 1f)
            return Move(x, y, 0f, 1f, tx - nx, ty - ny)
        }

        /** How an underline or highlighter stroke moves: just like its word; over several words, turned with them only. */
        fun follow(mark: Ink, reach: Float): Move? {
            val (box, m) = nearest(mark.cx, mark.cy, reach) ?: return null
            if (mark.width <= 1.5f * box.width) return m
            val at = follow(mark.cx, mark.cy, reach) ?: return null
            return Move(mark.cx, mark.cy, m.degrees, 1f, at.dx, at.dy)
        }
    }

    private class Word(val strokes: MutableList<Int>, val ink: Ink) {
        var baseline = 0f // height of the line under the word's left end
        var slope = 0f
        var offset = 0f // how far the word sits off that line (down = positive)
        var scale = 1f
    }

    /**
     * [guide] gives the printed lines at a point of the document, or null (blank or dotted paper).
     * [maxRight] is how far right writing may go at a point (the page's edge), or null for no limit.
     */
    fun plan(inks: List<Ink>, guide: (x: Float, y: Float) -> Guide? = { _, _ -> null }, maxRight: (x: Float, y: Float) -> Float? = { _, _ -> null }): Plan {
        val nothing = Plan(List(inks.size) { null }, 0, emptyList())
        if (inks.isEmpty()) return nothing
        // Typical letter height: a high-ish percentile, so dots and dashes don't pull it down.
        val heights = inks.map { it.height }.sorted()
        val h = heights[(heights.size * 7 / 10).coerceAtMost(heights.lastIndex)].coerceIn(4f, 80f)
        val isWriting = inks.map { it.height <= min(5 * h, BIGGEST_LETTER) && it.width <= 60 * h && !(it.width > 3 * h && it.bend < 0.35f * h) && it.width <= 6 * h + 14 * it.height }
        val writing = inks.indices.filter { isWriting[it] }
        if (writing.isEmpty()) return nothing

        // Everything is worked out with the general slope taken away.
        val tilt = generalSlope(writing.map { inks[it] }, h)
        val flat = inks.map { ink -> Ink(ink.xs, FloatArray(ink.ys.size) { i -> ink.ys[i] - tilt * ink.xs[i] }) }
        val lines = lines(writing, flat, h)
        if (lines.isEmpty()) return nothing
        val gaps = lines.flatMap { gapsOf(it, flat) }
        // Joined-up writing: strokes are mostly whole words, so every gap is one between words.
        val joined = median(writing.map { inks[it] }.filter { it.height >= 0.4f * h }.map { it.width }) > 1.1f * h
        val wordGap = if (joined) 0.25f * h else wordGap(gaps, h)
        val rows = lines.map { words(it, flat, wordGap) }
        rows.forEach { fitBaseline(it, h) }
        evenSizes(rows, h)

        // Where each line's baseline goes: level at the height it starts at, then onto a printed line.
        val starts = rows.map { row -> row.first().let { it.baseline + tilt * it.ink.left } }
        val targets = snap(rows, starts, h, guide)

        val spaces = rows.flatMap { row -> row.zipWithNext { a, b -> b.ink.left - a.ink.right } }.filter { it in 0.2f * h..2.5f * h }.sorted()
        val space = (spaces.getOrNull(spaces.size / 2) ?: (0.8f * h)).coerceIn(0.45f * h, 1.3f * h)

        val moves = arrayOfNulls<Move>(inks.size)
        val placed = mutableListOf<Pair<Ink, Move>>()
        rows.forEachIndexed { r, row ->
            // Along the line: the first word stays, the next ones follow with even gaps.
            // Wide gaps (a tab, a table column) were meant, so they stay as they are.
            fun layout(squeeze: Float): FloatArray {
                val lefts = FloatArray(row.size)
                var x = row[0].ink.left
                for (i in row.indices) {
                    if (i > 0) {
                        val gap = row[i].ink.left - row[i - 1].ink.right
                        x += if (gap > 2.5f * h) gap else space * squeeze
                    }
                    lefts[i] = x
                    x += row[i].ink.width * row[i].scale
                }
                return lefts
            }
            val oldRight = row.last().ink.right
            val edge = maxRight(row[0].ink.left, starts[r])?.let { max(oldRight, it) } ?: Float.MAX_VALUE
            var lefts = layout(1f)
            fun right() = lefts.last() + row.last().let { it.ink.width * it.scale }
            for (squeeze in floatArrayOf(0.85f, 0.7f, 0.55f)) if (right() > edge) lefts = layout(squeeze)
            if (right() > edge) lefts = FloatArray(row.size) { row[it].ink.left }

            row.forEachIndexed { i, w ->
                val x = w.ink.left
                val y = w.baseline + tilt * x
                val m = Move(
                    px = x, py = y, degrees = -Math.toDegrees(atan((w.slope + tilt).toDouble())).toFloat(),
                    scale = w.scale, dx = lefts[i] - x, dy = targets[r] - y - w.offset * w.scale,
                )
                w.strokes.forEach { moves[it] = m }
                placed += union(w.strokes.map { inks[it] }) to m
            }
        }
        val plan = Plan(moves.toList(), rows.size, placed)
        // Underlines and other flat strokes go along with the words they're next to.
        val all = inks.indices.map { i ->
            moves[i] ?: inks[i].takeIf { it.bend < 0.35f * h }?.let { plan.follow(it, 1.2f * h) }
        }
        return Plan(all, rows.size, placed)
    }

    private fun union(inks: List<Ink>) = Ink(
        floatArrayOf(inks.minOf { it.left }, inks.maxOf { it.right }),
        floatArrayOf(inks.minOf { it.top }, inks.maxOf { it.bottom }),
    )

    /** The slope (dy/dx) at which the ink falls into the clearest rows; 0 for short writing. */
    private fun generalSlope(inks: List<Ink>, h: Float): Float {
        val left = inks.minOf { it.left }
        val span = inks.maxOf { it.right } - left
        if (span < 5 * h) return 0f
        val letters = inks.filter { it.height >= 0.4f * h }
        val each = (4000 / max(letters.size, 1)).coerceIn(4, 24) // a whole page stays quick
        val points = letters.flatMap { ink ->
            val step = max(1, ink.xs.size / each)
            (ink.xs.indices step step).map { ink.xs[it] - left to ink.ys[it] }
        }
        if (points.size < 8) return 0f
        val bin = 0.3f * h
        fun sharpness(slope: Float): Double {
            val counts = HashMap<Int, Double>()
            for ((x, y) in points) {
                // Shared between two bins, so the score changes smoothly.
                val p = (y - slope * x) / bin
                val k = floor(p)
                counts.merge(k.toInt(), 1.0 - (p - k), Double::plus)
                counts.merge(k.toInt() + 1, (p - k).toDouble(), Double::plus)
            }
            return counts.values.sumOf { it * it }
        }
        var best = 0f
        var bestScore = sharpness(0f) * 1.03 // level unless something is clearly better
        for (i in -50..50) {
            val s = i * 0.008f // up to about 22°
            val score = sharpness(s)
            if (score > bestScore) { bestScore = score; best = s }
        }
        return best
    }

    /** Groups strokes into lines, left to right, so a line may still climb or sag a little. */
    private fun lines(writing: List<Int>, inks: List<Ink>, h: Float): List<List<Int>> {
        class Line(first: Int) {
            val items = mutableListOf(first)
            var right = inks[first].right
            /** How far a letter is off this line, by its middle or its foot (tall stems, tails), whichever fits. */
            fun off(ink: Ink, last: List<Int> = items.takeLast(6)): Float {
                return min(abs(ink.cy - last.map { inks[it].cy }.average().toFloat()), abs(ink.bottom - median(last.map { inks[it].bottom })))
            }
        }
        val (small, large) = writing.partition { inks[it].height < 0.4f * h }
        val lines = mutableListOf<Line>()
        for (i in large.sortedBy { inks[it].left }) {
            val ink = inks[i]
            val line = lines.filter { ink.left - it.right <= 5 * h && it.off(ink) <= 0.9f * h }
                .minByOrNull { it.off(ink) }
            if (line == null) lines += Line(i) else { line.items += i; line.right = max(line.right, ink.right) }
        }
        // A piece that goes on where a line leaves off, at about its height, is part of that line (a
        // word that dips, an odd letter).
        for (piece in lines.sortedBy { it.items.size }) {
            val from = piece.items.minOf { inks[it].left }
            val to = piece.items.maxOf { inks[it].right }
            val home = lines.filter { line ->
                line !== piece && line.items.size >= piece.items.size && line.items.none { inks[it].cx in from..to } &&
                    line.items.minOf { max(from - inks[it].right, inks[it].left - to) } <= 5 * h
            }.map { line ->
                line to piece.items.map { i -> line.off(inks[i], line.items.sortedBy { abs(inks[it].cx - inks[i].cx) }.take(6)) }.average()
            }.minByOrNull { it.second } ?: continue
            if (home.second <= 1.1f * h) {
                home.first.items += piece.items
                lines -= piece
            }
        }
        // Dots, dashes and commas belong to the nearest letter.
        for (i in small) {
            val ink = inks[i]
            val best = lines.map { line ->
                line to line.items.minOf { j ->
                    val b = inks[j]
                    val gap = b.top - ink.bottom
                    // Right above a stem: the dot of an i or j, even if it touches the line above.
                    if (max(ink.width, ink.height) < 0.3f * h && b.width < 0.4f * h && b.height > 0.4f * h &&
                        ink.cx > b.left - 0.3f * h && ink.cx < b.right + 0.3f * h && gap > 0 && gap < 0.8f * h
                    ) return@minOf -1f
                    // Above a letter is the usual place; below one is rare.
                    max(max(b.left - ink.right, ink.left - b.right), 0f) + max(max(0.7f * gap, 2.5f * (ink.top - b.bottom)), 0f)
                }
            }.minByOrNull { it.second } ?: continue
            if (best.second <= 1.6f * h) best.first.items += i
        }
        return lines.map { l -> l.items.sortedBy { inks[it].left } }.sortedBy { l -> inks[l.first()].cy }
    }

    /** Space between neighbouring strokes of a line, where there is any. */
    private fun gapsOf(line: List<Int>, inks: List<Ink>): List<Float> {
        val out = mutableListOf<Float>()
        var right = inks[line.first()].right
        for (i in line.drop(1)) {
            val gap = inks[i].left - right
            if (gap > 0) out += gap
            right = max(right, inks[i].right)
        }
        return out
    }

    /** The gap that separates words from letters: between the two groups of gaps, if there are two. */
    private fun wordGap(gaps: List<Float>, h: Float): Float {
        val low = 0.3f * h
        val high = 0.9f * h
        // Square roots: word gaps differ a lot among themselves, but all are far from letter gaps.
        val sorted = gaps.map { sqrt(min(it, 1.5f * h)) }.sorted()
        if (sorted.size < 4) return 0.45f * h
        var best = 0.45f * h
        var bestScore = 0.0
        for (k in 1 until sorted.size) {
            val a = sorted.subList(0, k)
            val b = sorted.subList(k, sorted.size)
            val d = b.average() - a.average()
            val score = d * d * k * (sorted.size - k)
            if (score > bestScore) {
                bestScore = score
                val middle = (sorted[k - 1] + sorted[k]) / 2
                best = middle * middle
            }
        }
        return best.coerceIn(low, high)
    }

    private fun words(line: List<Int>, inks: List<Ink>, gap: Float): List<Word> {
        val groups = mutableListOf(mutableListOf(line.first()))
        var right = inks[line.first()].right
        for (i in line.drop(1)) {
            if (inks[i].left - right > gap) groups += mutableListOf(i) else groups.last() += i
            right = max(right, inks[i].right)
        }
        return groups.map { g ->
            val parts = g.map { inks[it] }
            val xs = FloatArray(parts.sumOf { it.xs.size })
            val ys = FloatArray(xs.size)
            var n = 0
            for (p in parts) for (k in p.xs.indices) { xs[n] = p.xs[k]; ys[n++] = p.ys[k] }
            Word(g, Ink(xs, ys))
        }
    }

    /**
     * The ink cut into narrow columns: for each, its middle x and its highest and lowest ink. Most
     * columns of a word end on the baseline, whatever the letters; hanging tails are the exception.
     */
    private fun columns(ink: Ink, h: Float): List<Triple<Float, Float, Float>> {
        val n = ceil(ink.width / (0.4f * h)).toInt().coerceIn(1, 400)
        val w = max(ink.width / n, 0.001f)
        val top = FloatArray(n) { Float.MAX_VALUE }
        val bottom = FloatArray(n) { -Float.MAX_VALUE }
        for (i in ink.xs.indices) {
            val k = ((ink.xs[i] - ink.left) / w).toInt().coerceIn(0, n - 1)
            top[k] = min(top[k], ink.ys[i])
            bottom[k] = max(bottom[k], ink.ys[i])
        }
        return (0 until n).filter { bottom[it] > -Float.MAX_VALUE }.map { Triple(ink.left + (it + 0.5f) * w, top[it], bottom[it]) }
    }

    private fun median(values: List<Float>): Float = values.sorted().let { if (it.isEmpty()) 0f else if (it.size % 2 == 1) it[it.size / 2] else (it[it.size / 2 - 1] + it[it.size / 2]) / 2 }

    /** Finds the line each word sits on: a straight fit for short lines, one that bends for long ones. */
    private fun fitBaseline(row: List<Word>, h: Float) {
        val big = row.filter { it.ink.height >= 0.4f * h }
        val points = big.flatMap { w -> columns(w.ink, h).map { it.first to it.third } }
        val left = row.first().ink.left
        val span = row.maxOf { it.ink.right } - left
        val level = median(points.map { it.second })

        /** Height and slope of the baseline at [x], from the points around it, ignoring tails. */
        fun fit(x: Float, reach: Float): Pair<Float, Float> {
            if (points.size < 5 || span < 4 * h) return level to 0f
            var a = level
            var b = 0f
            // Starts from the median so tails don't tip it, then lets outliers count less and less.
            var limit = 1.6f * h
            repeat(6) {
                var sw = 0.0; var sx = 0.0; var sy = 0.0; var sxx = 0.0; var sxy = 0.0
                for ((px, py) in points) {
                    val d = abs(px - x) / reach
                    if (d >= 1) continue
                    val r = (py - (a + b * (px - x))) / limit
                    if (abs(r) >= 1) continue
                    val near = 1 - d * d
                    val good = 1 - r * r
                    val w = (near * good * good).toDouble()
                    val u = (px - x).toDouble()
                    sw += w; sx += w * u; sy += w * py; sxx += w * u * u; sxy += w * u * py
                }
                val det = sw * sxx - sx * sx
                if (sw < 1.5 || det < 1e-3) return a to b
                b = ((sw * sxy - sx * sy) / det).toFloat().coerceIn(-0.35f, 0.35f)
                a = ((sy - b * sx) / sw).toFloat()
                limit = max(limit * 0.7f, 0.35f * h)
            }
            return a to b
        }
        val reach = if (span < 14 * h) 3 * span else 14 * h
        for (w in row) {
            val (y, slope) = fit(w.ink.cx, reach)
            w.slope = slope
            w.baseline = y - slope * (w.ink.cx - w.ink.left)
            // The word's own height off the line. Unclear for dots and dashes, and a big one is
            // a superscript or a word of tails: those keep it.
            val off = median(columns(w.ink, h).map { (x, _, b) -> b - (w.baseline + slope * (x - w.ink.left)) })
            w.offset = if (w.ink.height >= 0.5f * h && w.ink.width >= 0.8f * h && abs(off) <= 0.65f * h) off else 0f
        }
    }

    /**
     * Words clearly bigger or smaller than the others move to the usual size. Two signs must agree
     * (how high most of the word is, and its highest point), so "are" isn't mistaken for a small
     * "all". A whole line that's bigger is a heading and stays.
     */
    private fun evenSizes(rows: List<List<Word>>, h: Float) {
        class Size(val body: Float, val tall: Float)

        fun size(w: Word): Size? {
            if (w.ink.width < 0.8f * h || w.ink.height < 0.4f * h) return null
            val ups = columns(w.ink, h).map { (x, top, _) -> w.baseline + w.offset + w.slope * (x - w.ink.left) - top }.filter { it > 0.15f * h }.sorted()
            if (ups.size < 2) return null
            return Size(ups[ups.size / 3], ups.last())
        }
        val sizes = rows.map { row -> row.map(::size) }
        fun typical(list: List<Size>) = Size(median(list.map { it.body }), list.map { it.tall }.sorted().let { it[(it.size * 2 / 3).coerceAtMost(it.lastIndex)] })
        val all = sizes.flatten().filterNotNull()
        if (all.size < 3) return
        val usual = typical(all)
        rows.forEachIndexed { r, row ->
            val own = sizes[r].filterNotNull()
            if (own.isEmpty()) return@forEachIndexed
            val line = typical(own)
            val ratio = line.tall / usual.tall
            val heading = ratio > 1.3f || ratio < 1 / 1.3f
            if (heading && own.size < 3) return@forEachIndexed
            val goal = if (heading) line else usual
            row.forEachIndexed { i, w ->
                val s = sizes[r][i] ?: return@forEachIndexed
                val a = goal.body / s.body
                val b = goal.tall / s.tall
                val scale = when {
                    a > 1 && b > 1 -> min(a, b)
                    a < 1 && b < 1 -> max(a, b)
                    else -> 1f
                }
                w.scale = if (abs(scale - 1) < 0.08f) 1f else scale.coerceIn(0.6f, 1.6f)
            }
        }
    }

    /**
     * Baselines on printed lines: the nearest one, never two lines of writing on the same one.
     * If the writing doesn't fit the paper (a line would have to move by more than one spacing),
     * nothing is snapped and lines are only levelled.
     */
    private fun snap(rows: List<List<Word>>, starts: List<Float>, h: Float, guide: (Float, Float) -> Guide?): List<Float> {
        class Taken(val left: Float, val right: Float, val y: Float)

        val taken = mutableListOf<Taken>()
        val out = starts.toMutableList()
        for (r in starts.indices.sortedBy { starts[it] }) {
            val left = rows[r].first().ink.left
            val right = rows[r].maxOf { it.ink.right }
            val y = starts[r]
            val g = guide(left, y) ?: continue
            // Above the first or below the last printed line (a title in the margin).
            if (y < g.first - 0.5f * g.spacing || y > g.last + 0.5f * g.spacing) continue
            val steps = ((g.last - g.first) / g.spacing).roundToInt()
            var k = ((y - g.first) / g.spacing).roundToInt().coerceIn(0, max(steps, 0))
            while (taken.any { it.left < right && left < it.right && abs(it.y - (g.first + k * g.spacing)) < max(0.5f * g.spacing, 0.8f * h) }) k++
            val target = g.first + k * g.spacing
            if (abs(target - y) > max(g.spacing, h) || target > g.last + 0.5f * g.spacing) return starts
            taken += Taken(left, right, target)
            out[r] = target
        }
        return out
    }
}
