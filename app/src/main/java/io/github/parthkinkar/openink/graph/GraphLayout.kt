package io.github.parthkinkar.openink.graph

import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Places the dots of the graph: every dot pushes the others away, lines pull their ends together,
 * and a light pull to the middle keeps separate groups close (a "force-directed" layout). The same
 * graph always gives the same picture; dots with a place already ([start]) stay there, or move a little to make room for new ones.
 */
object GraphLayout {
    class Point(val x: Float, val y: Float)

    /** Distance a line would like to have, in dp. */
    private const val IDEAL = 150f

    fun place(ids: List<String>, lines: List<Pair<String, String>>, start: Map<String, Point> = emptyMap(), wide: Boolean = true, cancelled: () -> Boolean = { false }): Map<String, Point> {
        val n = ids.size
        if (n == 0) return emptyMap()
        val index = ids.withIndex().associate { (i, id) -> id to i }
        val a = IntArray(lines.size)
        val b = IntArray(lines.size)
        var m = 0
        val degree = IntArray(n)
        for ((from, to) in lines) {
            val i = index[from] ?: continue
            val j = index[to] ?: continue
            if (i == j) continue
            a[m] = i; b[m] = j; m++
            degree[i]++; degree[j]++
        }
        val x = FloatArray(n)
        val y = FloatArray(n)
        val known = BooleanArray(n)
        ids.forEachIndexed { i, id -> start[id]?.let { x[i] = it.x; y[i] = it.y; known[i] = true } }
        val fresh = known.count { !it }
        // Nothing new: every dot stays where it is, also where the user dragged it.
        if (fresh == 0) return ids.associateWith { start.getValue(it) }
        // New dots start beside a neighbour that has a place, else on a spiral (busiest dots inside).
        for (l in 0 until m) {
            val (i, j) = a[l] to b[l]
            val (at, newOne) = when { known[i] && !known[j] -> i to j; known[j] && !known[i] -> j to i; else -> continue }
            val turn = newOne * GOLDEN
            x[newOne] = x[at] + cos(turn) * IDEAL * 0.6f; y[newOne] = y[at] + sin(turn) * IDEAL * 0.6f
            known[newOne] = true
        }
        ids.indices.filter { !known[it] }.sortedWith(compareByDescending<Int> { degree[it] }.thenBy { ids[it] }).forEachIndexed { rank, i ->
            val r = IDEAL * 0.6f * sqrt(rank + 0.5f)
            x[i] = cos(rank * GOLDEN) * r; y[i] = sin(rank * GOLDEN) * r
        }
        val rounds = if (n > 400) 180 else 320
        val hot = if (fresh * 2 < n) IDEAL * 0.2f else IDEAL * 0.8f
        // Squeezed towards the shape of the screen: lying in landscape, standing in portrait.
        val pullX = if (wide) 0.45f else 1.1f
        val pullY = if (wide) 1.1f else 0.45f
        val fx = FloatArray(n)
        val fy = FloatArray(n)
        for (round in 0 until rounds) {
            if (cancelled()) break
            fx.fill(0f); fy.fill(0f)
            for (i in 0 until n) for (j in i + 1 until n) {
                var dx = x[i] - x[j]
                var dy = y[i] - y[j]
                var d2 = dx * dx + dy * dy
                if (d2 < 1f) { dx = cos(i * GOLDEN); dy = sin(i * GOLDEN); d2 = 1f }
                val push = IDEAL * IDEAL / d2
                fx[i] += dx * push; fy[i] += dy * push
                fx[j] -= dx * push; fy[j] -= dy * push
            }
            for (l in 0 until m) {
                val i = a[l]; val j = b[l]
                val dx = x[i] - x[j]
                val dy = y[i] - y[j]
                val pull = hypot(dx, dy) / IDEAL
                fx[i] -= dx * pull; fy[i] -= dy * pull
                fx[j] += dx * pull; fy[j] += dy * pull
            }
            val heat = max(1f, hot * (1f - round / rounds.toFloat()))
            for (i in 0 until n) {
                fx[i] -= x[i] * pullX; fy[i] -= y[i] * pullY
                val f = hypot(fx[i], fy[i])
                if (f > 0f) { val s = min(f, heat) / f; x[i] += fx[i] * s; y[i] += fy[i] * s }
            }
        }
        return ids.withIndex().associate { (i, id) -> id to Point(x[i], y[i]) }
    }

    private const val GOLDEN = 2.3999632f
}
