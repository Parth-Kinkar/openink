package io.github.parthkinkar.openink.focus

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** What the charts of the focus stats page show, without Android: colours of notebooks, hours of the day. */
object FocusCharts {
    /** Notebooks with a colour of their own; the others share a grey. */
    const val COLORS = 7
    /** Days that count for which notebooks have a colour, and for [hours]. */
    const val RECENT_DAYS = 90

    fun recent(today: LocalDate) = List(RECENT_DAYS) { today.minusDays(RECENT_DAYS - 1L - it) }

    /**
     * The colour number of each notebook: of those focused in most lately, then ever. One that has a
     * colour ([kept]) keeps it until more than [COLORS] others were used more; new ones take the free
     * numbers in the order they were first used. [exists]: not deleted.
     */
    fun colors(h: FocusHistory, today: LocalDate, kept: Map<String, Int>, exists: (String) -> Boolean): Map<String, Int> {
        fun sums(days: List<LocalDate>) = FocusStats.books(h, days).mapNotNull { (id, s) -> id?.let { it to s } }.toMap()
        val lately = sums(recent(today))
        val ever = HashMap<String, Int>()
        val first = HashMap<String, Long>()
        h.byDay.toSortedMap().values.flatten().forEach { s ->
            s.books.forEach { (id, sec) -> ever[id] = (ever[id] ?: 0) + sec; first.putIfAbsent(id, s.end) }
        }
        val most = ever.keys.filter(exists)
            .sortedWith(compareByDescending<String> { lately[it] ?: 0 }.thenByDescending { ever[it] }.thenBy { it }).take(COLORS).toSet()
        val out = kept.filter { (id, n) -> id in most && n in 0 until COLORS }.toMutableMap()
        val free = ((0 until COLORS) - out.values.toSet()).iterator()
        most.filter { it !in out }.sortedWith(compareBy({ first[it] }, { it })).forEach { if (free.hasNext()) out[it] = free.next() }
        return out
    }

    /** Seconds per colour number in [days], in the order of the numbers; what has none comes last, as null. */
    fun parts(h: FocusHistory, days: List<LocalDate>, color: (String) -> Int?): List<Pair<Int?, Int>> {
        val out = HashMap<Int?, Int>()
        FocusStats.books(h, days).forEach { (id, s) -> id?.let(color).let { out[it] = (out[it] ?: 0) + s } }
        FocusStats.oldMinutes(h, days).takeIf { it > 0 }?.let { out[null] = (out[null] ?: 0) + it * 60 }
        return out.toList().sortedBy { it.first ?: COLORS }
    }

    /** The notebook most of a session went to. */
    fun mainBook(s: FocusSession): String? = FocusStats.split(s).maxByOrNull { it.value }?.key

    /** A session on the clock of its day, in minutes from midnight. */
    data class Block(val from: Int, val to: Int, val session: FocusSession)

    fun clock(h: FocusHistory, day: LocalDate, zone: ZoneId): List<Block> {
        val zero = day.atStartOfDay(zone).toInstant().toEpochMilli()
        fun minute(t: Long) = ((t - zero) / 60_000).coerceIn(0, 24 * 60).toInt()
        return h.byDay[day.toString()].orEmpty().filter { !it.byHand && it.end > it.start }
            .map { Block(minute(it.start), minute(it.end), it) }.filter { it.to > it.from }
    }

    /** Minutes focused in each hour of the day, over [days]. Time added by hand has no hours. */
    fun hours(h: FocusHistory, days: List<LocalDate>, zone: ZoneId): List<Int> {
        val out = DoubleArray(24)
        for (d in days) for (s in h.byDay[d.toString()].orEmpty()) {
            if (s.byHand || s.end <= s.start) continue
            // Pauses aren't noted, so the minutes are spread over the whole session. A changed clock must not make this endless.
            val end = minOf(s.end, s.start + 24 * 3_600_000L)
            var t = s.start
            while (t < end) {
                val at = Instant.ofEpochMilli(t).atZone(zone)
                val next = minOf(at.truncatedTo(ChronoUnit.HOURS).plusHours(1).toInstant().toEpochMilli(), end)
                out[at.hour] += s.minutes * (next - t) / (end - s.start).toDouble()
                t = next
            }
        }
        return out.map { Math.round(it).toInt() }
    }

    /** The first of the two hours in a row with most focus time, or null when there's none. */
    fun peak(hours: List<Int>): Int? = (0..22).maxByOrNull { hours[it] + hours[it + 1] }?.takeIf { hours[it] + hours[it + 1] > 0 }
}
