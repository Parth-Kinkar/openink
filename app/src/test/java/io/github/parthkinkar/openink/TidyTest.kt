package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.canvas.Tidy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.abs
import kotlin.math.sin

/** Made-up handwriting: letters are zigzag strokes with the heights of real ones. */
class TidyTest {
    private val x = 10f // x-height; tall letters 16, tails 6 below the line

    private class Page {
        val inks = mutableListOf<Tidy.Ink>()
        val wordOf = mutableListOf<Int>()
        var words = 0
    }

    private fun letter(c: Char, left: Float, base: Float, s: Float): Tidy.Ink {
        val top = if (c in "bdfhkltABCDEFGHIJKLMNOPQRSTUVWXYZ") 1.6f * x else x
        val low = if (c in "gjpqy") 0.6f * x else 0f
        val w = 0.6f * x
        // Down the stem (with its tail), back up, and along the bottom like a real letter's bowl.
        val pts = listOf(0f to -x, 0f to -top, 0f to -0.5f * x, 0f to low, 0f to 0f, 0.5f * w to 0f, w to 0f, w to -x)
        val xs = ArrayList<Float>(); val ys = ArrayList<Float>()
        pts.zipWithNext { a, b -> for (i in 0..5) { xs += left + s * (a.first + (b.first - a.first) * i / 6); ys += base + s * (a.second + (b.second - a.second) * i / 6) } }
        return Tidy.Ink(xs.toFloatArray(), ys.toFloatArray())
    }

    private fun Page.line(text: String, left: Float, base: (Float) -> Float, gaps: List<Float> = listOf(9f), scales: Map<Int, Float> = emptyMap()) {
        var at = left
        text.split(' ').forEachIndexed { i, word ->
            val s = scales[i] ?: 1f
            for (c in word) {
                inks += letter(c, at, base(at), s); wordOf += words
                at += s * (0.6f * x + 1.5f)
            }
            at += gaps[i % gaps.size] - 1.5f
            words++
        }
    }

    private class Result(val left: Float, val right: Float, val top: Float, val base: Float)

    /** Each word after tidying: its box, with the baseline as the median lowest point of its letters. */
    private fun Page.after(plan: Tidy.Plan, t: Float = 1f): List<Result> = (0 until words).map { w ->
        val boxes = inks.indices.filter { wordOf[it] == w }.map { i ->
            val p = inks[i].xs.indices.map { k -> plan.moves[i]?.map(inks[i].xs[k], inks[i].ys[k], t) ?: (inks[i].xs[k] to inks[i].ys[k]) }
            // The last corner but one is on the baseline.
            listOf(p.minOf { it.first }, p.maxOf { it.first }, p.minOf { it.second }, p[p.size - 6].second)
        }
        Result(boxes.minOf { it[0] }, boxes.maxOf { it[1] }, boxes.minOf { it[2] }, boxes.map { it[3] }.sorted()[boxes.size / 2])
    }

    private val text = "the quick brown fox jumps over a lazy dog again"

    @Test fun slopingLinesBecomeLevel() {
        for (slope in listOf(-0.2f, -0.1f, 0.05f, 0.12f, 0.25f)) {
            val p = Page().apply { for (l in 0..3) line(text, 40f, { 100f + l * 26 + slope * (it - 40) }) }
            val plan = Tidy.plan(p.inks)
            assertEquals("lines at $slope", 4, plan.lineCount)
            p.after(plan).chunked(10).forEachIndexed { l, row -> row.forEach { assertEquals("slope $slope", 100f + l * 26, it.base, 1.6f) } }
        }
    }

    @Test fun wavyLineBecomesLevel() {
        val p = Page().apply { line("$text $text", 40f, { 100f + 6 * sin(it / 90f) }) }
        val bases = p.after(Tidy.plan(p.inks)).map { it.base }
        assertTrue("spread ${bases.max() - bases.min()}", bases.max() - bases.min() < 4f) // was 12
    }

    @Test fun tidyWritingHardlyMoves() {
        val p = Page().apply { for (l in 0..2) line(text, 40f, { 100f + l * 24 }) }
        val plan = Tidy.plan(p.inks)
        p.after(plan, 0f).zip(p.after(plan)).forEach { (a, b) ->
            assertEquals(a.base, b.base, 1f); assertEquals(a.left, b.left, 2f); assertEquals(a.top, b.top, 1.2f)
        }
    }

    @Test fun gapsBecomeEven() {
        val p = Page().apply { line(text, 40f, { 100f }, gaps = listOf(6f, 15f, 9f, 20f, 7f)) }
        val r = p.after(Tidy.plan(p.inks))
        val gaps = r.zipWithNext { a, b -> b.left - a.right }
        assertTrue("$gaps", gaps.max() - gaps.min() < 1.5f)
        assertEquals(40f, r.first().left, 0.1f)
    }

    @Test fun joinedUpWritingKeepsItsWordsApart() {
        // One stroke per word, so every gap is between words.
        val p = Page().apply { line(text, 40f, { 100f }, gaps = listOf(6f, 15f, 9f, 20f, 7f)) }
        val joined = (0 until p.words).map { w -> p.inks.filterIndexed { i, _ -> p.wordOf[i] == w }.let { l -> Tidy.Ink(l.flatMap { it.xs.toList() }.toFloatArray(), l.flatMap { it.ys.toList() }.toFloatArray()) } }
        val plan = Tidy.plan(joined)
        val ends = joined.mapIndexed { i, ink -> plan.moves[i]!!.map(ink.left, 100f, 1f).first to plan.moves[i]!!.map(ink.right, 100f, 1f).first }
        val gaps = ends.zipWithNext { u, v -> v.first - u.second }
        assertTrue("$gaps", gaps.max() - gaps.min() < 1.5f)
    }

    @Test fun wideGapsStay() {
        val p = Page().apply { line("name date place", 40f, { 100f }, gaps = listOf(60f)) }
        val r = p.after(Tidy.plan(p.inks))
        r.zipWithNext { a, b -> assertEquals(60f, b.left - a.right, 1.5f) }
    }

    @Test fun oddSizedWordsMoveToTheUsualSize() {
        val p = Page().apply { line(text, 40f, { 100f }, scales = mapOf(1 to 1.4f, 7 to 0.7f)) }
        val r = p.after(Tidy.plan(p.inks))
        assertEquals(16f, r[1].base - r[1].top, 1.6f)
        assertEquals(16f, r[7].base - r[7].top, 1.8f)
    }

    @Test fun lettersWithoutStemsAreNotBlownUp() {
        val p = Page().apply { line("all bold hills are common tall", 40f, { 100f }) }
        val r = p.after(Tidy.plan(p.inks))
        assertEquals(10f, r[3].base - r[3].top, 0.6f)
        assertEquals(16f, r[0].base - r[0].top, 0.6f)
    }

    @Test fun headingKeepsItsSize() {
        val p = Page().apply { line("My big title", 40f, { 60f }, scales = mapOf(0 to 2f, 1 to 2f, 2 to 2f), gaps = listOf(18f)); for (l in 0..2) line(text, 40f, { 110f + l * 26 }) }
        val r = p.after(Tidy.plan(p.inks))
        assertEquals(32f, r[0].base - r[0].top, 2f)
    }

    @Test fun snapsToPrintedLines() {
        val guide = Tidy.Guide(72f, 24f, 816f)
        val p = Page().apply { for (l in 0..3) line(text, 40f, { 100f + l * 25 + 0.04f * (it - 40) }) }
        p.after(Tidy.plan(p.inks, { _, _ -> guide })).chunked(10).forEachIndexed { l, row -> row.forEach { assertEquals(96f + l * 24, it.base, 1.2f) } }
    }

    @Test fun twoLinesNeverShareAPrintedLine() {
        // Small writing, two lines per printed line: only levelled.
        val guide = Tidy.Guide(72f, 40f, 816f)
        val p = Page().apply { for (l in 0..5) line(text, 40f, { 100f + l * 20 }) }
        val rows = p.after(Tidy.plan(p.inks, { _, _ -> guide })).chunked(10).map { it.first().base }
        rows.zipWithNext { a, b -> assertTrue("$rows", b - a > 14f) }
    }

    @Test fun staysOnThePage() {
        val p = Page().apply { line(text, 40f, { 100f }, gaps = listOf(5f, 14f), scales = mapOf(2 to 0.65f, 4 to 0.65f, 7 to 0.65f)) }
        val old = p.after(Tidy.plan(p.inks), 0f).last().right
        assertTrue(p.after(Tidy.plan(p.inks, maxRight = { _, _ -> old })).last().right <= old + 0.5f)
    }

    @Test fun drawingsStayAndUnderlinesFollow() {
        val p = Page().apply { for (l in 0..2) line(text, 40f, { 100f + l * 26 + 0.1f * (it - 40) }) }
        val n = p.inks.size
        val box = Tidy.Ink(floatArrayOf(40f, 240f, 240f, 40f, 40f), floatArrayOf(300f, 300f, 420f, 420f, 300f))
        val under = Tidy.Ink(FloatArray(20) { 45f + it * 5 }, FloatArray(20) { 104f + 0.5f * it })
        val plan = Tidy.plan(p.inks + box + under)
        assertNull(plan.moves[n])
        val m = plan.moves[n + 1]!!
        assertTrue(abs(m.map(under.xs.last(), under.ys.last(), 1f).second - m.map(under.xs[0], under.ys[0], 1f).second) < 1.5f)
    }

    @Test fun strengthZeroChangesNothingAndHalfIsHalfway() {
        val p = Page().apply { line(text, 40f, { 100f + 0.2f * (it - 40) }) }
        val plan = Tidy.plan(p.inks)
        val m = plan.moves.last()!!
        val (x0, y0) = m.map(500f, 190f, 0f)
        assertEquals(500f, x0, 0.01f); assertEquals(190f, y0, 0.01f)
        val b = listOf(0f, 0.5f, 1f).map { p.after(plan, it).last().base }
        assertEquals((b[0] + b[2]) / 2, b[1], 1f)
    }

    @Test fun shortOrOddSelectionsAreSafe() {
        assertEquals(0, Tidy.plan(emptyList()).lineCount)
        val drawing = Tidy.Ink(floatArrayOf(0f, 130f, 130f, 0f, 0f), floatArrayOf(0f, 0f, 100f, 100f, 0f))
        assertEquals(0, Tidy.plan(listOf(drawing)).lineCount)
        val dot = Tidy.Ink(floatArrayOf(5f), floatArrayOf(5f))
        Tidy.plan(listOf(dot)); Tidy.plan(listOf(dot, dot))
        val r = Random(4)
        repeat(300) {
            val inks = List(1 + r.nextInt(30)) { val n = 1 + r.nextInt(30); val a = r.nextFloat() * 500; val b = r.nextFloat() * 700; Tidy.Ink(FloatArray(n) { a + r.nextFloat() * 60 }, FloatArray(n) { b + r.nextFloat() * 40 }) }
            Tidy.plan(inks, { _, _ -> Tidy.Guide(72f, 24f, 816f) }, { _, _ -> 595f }).moves.filterNotNull().forEach { m ->
                assertTrue(listOf(m.px, m.py, m.degrees, m.scale, m.dx, m.dy).all { it.isFinite() } && m.scale in 0.6f..1.6f)
            }
        }
    }

    // ---- Realistic writing: drawn letters, uneven sizes, gaps and heights, sloping lines --------

    /** Letter shapes as corner points: x-height 10, tall 17, tails -7. */
    private val shapes = mapOf(
        'a' to "9 9 5 10 1 8 0 4 2 0 6 1 9 4 9 9 9 2 11 0", 'b' to "0 17 0 0 0 7 4 10 8 8 9 4 7 1 3 0 0 2", 'c' to "8 8 5 10 1 8 0 4 2 0 6 0 9 2", 'd' to "9 9 5 10 1 8 0 4 2 0 6 1 9 4 9 17 9 0",
        'e' to "0 5 8 6 7 9 4 10 1 8 0 4 2 0 6 0 9 2", 'f' to "8 16 5 17 3 14 3 0|0 10 7 10", 'g' to "9 9 5 10 1 8 0 4 2 1 6 1 9 4 9 10 9 -4 6 -7 1 -5", 'h' to "0 17 0 0 0 6 4 10 7 9 8 6 8 0",
        'i' to "0 10 0 0|0 14 1 15", 'j' to "3 10 3 -4 0 -7|3 14 4 15", 'k' to "0 17 0 0|7 10 0 4 8 0", 'l' to "0 17 0 2 2 0",
        'm' to "0 10 0 0 0 7 3 10 5 8 5 0 5 7 8 10 10 8 10 0", 'n' to "0 10 0 0 0 6 4 10 7 9 8 6 8 0", 'o' to "5 10 1 8 0 4 2 0 6 0 9 4 8 8 5 10", 'p' to "0 10 0 -7 0 7 4 10 8 8 9 4 7 1 3 0 0 2",
        'q' to "9 9 5 10 1 8 0 4 2 0 6 1 9 4 9 10 9 -7", 'r' to "0 10 0 0 0 6 3 9 6 10", 's' to "7 9 4 10 1 8 3 5 7 4 7 1 4 0 0 1", 't' to "3 15 3 2 6 0|0 10 7 10",
        'u' to "0 10 0 3 3 0 7 2 8 5 8 10 8 0", 'v' to "0 10 4 0 8 10", 'w' to "0 10 3 0 5 8 8 0 10 10", 'x' to "0 10 8 0|8 10 0 0", 'y' to "0 10 4 1|9 10 2 -7", 'z' to "0 10 8 10 0 0 9 0",
    )

    private class Written(val inks: List<Tidy.Ink>, val word: List<Int>, val line: List<Int>)

    private fun write(lines: List<String>, r: Random, spacing: Float, slopes: Float): Written {
        val inks = mutableListOf<Tidy.Ink>(); val word = mutableListOf<Int>(); val line = mutableListOf<Int>()
        var w = 0
        lines.forEachIndexed { l, text ->
            var at = 40f
            val slope = (r.nextFloat() * 2 - 1) * slopes
            for (t in text.split(' ')) {
                val s = listOf(1f, 1f, 1f, 0.75f, 1.3f)[r.nextInt(5)]
                val off = (r.nextFloat() - 0.5f) * 5f
                for (c in t) {
                    val parts = shapes.getValue(c).split('|').map { p -> p.split(' ').map { it.toFloat() }.chunked(2) }
                    for (p in parts) {
                        val xs = ArrayList<Float>(); val ys = ArrayList<Float>()
                        p.zipWithNext { a, b ->
                            for (i in 0..5) {
                                xs += at + s * (a[0] + (b[0] - a[0]) * i / 6f)
                                ys += 100f + l * spacing + off + slope * (at - 40) - s * (a[1] + (b[1] - a[1]) * i / 6f)
                            }
                        }
                        inks += Tidy.Ink(xs.toFloatArray(), ys.toFloatArray()); word += w; line += l
                    }
                    at += s * (parts.flatten().maxOf { it[0] } + 1.5f + r.nextFloat() * 2.5f)
                }
                at += listOf(6f, 9f, 16f)[r.nextInt(3)]
                w++
            }
        }
        return Written(inks, word, line)
    }

    /** Lines at the usual distance: 0.5% mistakes at most. */
    @Test fun realisticWriting() = realistic(spacing = 32f, allowed = 0.005f)

    /** Lines so close that tall letters and tails run into each other: some mistakes are unavoidable. */
    @Test fun crampedWriting() = realistic(spacing = 27f, allowed = 0.03f)

    private fun realistic(spacing: Float, allowed: Float) {
        val text = listOf("the quick fox jumps", "over a lazy dog", "and runs back home", "my notes are quite messy")
        var split = 0; var joined = 0; var words = 0; var badLines = 0; var off = 0; var spread = 0f
        val runs = 200
        for (seed in 0 until runs) {
            val t = write(text, Random(seed.toLong()), spacing, 0.07f)
            val plan = Tidy.plan(t.inks)
            if (plan.lineCount != text.size) badLines++
            val byWord = t.word.indices.groupBy { t.word[it] }
            byWord.values.forEach { g -> words++; if (g.map { plan.moves[it] }.distinct().size > 1) split++ }
            byWord.values.zipWithNext { a, b -> if (t.line[a[0]] == t.line[b[0]] && plan.moves[a[0]] === plan.moves[b[0]]) joined++ }
            // Bottoms of letters that stand on the line, after tidying.
            t.line.indices.groupBy { t.line[it] }.values.forEach { g ->
                val bottoms = g.filter { t.inks[it].height > 5 }.map { i -> t.inks[i].xs.indices.maxOf { k -> plan.moves[i]!!.map(t.inks[i].xs[k], t.inks[i].ys[k], 1f).second } }.sorted()
                val s = bottoms[bottoms.size * 6 / 10] - bottoms[bottoms.size / 10]
                spread += s / (runs * text.size)
                if (s > 4f) off++
            }
        }
        val report = "of $words words: $split split, $joined joined; of $runs: $badLines wrong line counts; $off uneven lines, spread $spread"
        println(report)
        assertTrue(report, split <= words * allowed && joined <= words * allowed && badLines <= runs * allowed && off <= runs * text.size * allowed)
    }

    @Test fun aFullPageIsQuick() {
        val words = List(40) { listOf("the quick fox jumps over a lazy dog and runs back home", "my notes are quite messy").let { l -> l[it % 2] } }
        val t = write(words, Random(1), 32f, 0.03f)
        Tidy.plan(t.inks) // warm up
        val start = System.nanoTime()
        val plan = Tidy.plan(t.inks)
        val ms = (System.nanoTime() - start) / 1_000_000
        assertEquals(40, plan.lineCount)
        println("${t.inks.size} strokes: $ms ms")
        assertTrue("$ms ms", ms < 400)
    }
}
