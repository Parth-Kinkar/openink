package io.github.parthkinkar.openink.focus

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/** The numbers and texts of the focus stats page, without Android. */
object FocusStats {
    data class Total(val sessions: Int = 0, val minutes: Int = 0)

    /** Minutes of a day in the calendar: 0 = none, 1 = under 30, 2 = under 60, 3 = under 120, 4 = more. */
    fun level(minutes: Int) = when {
        minutes <= 0 -> 0
        minutes < 30 -> 1
        minutes < 60 -> 2
        minutes < 120 -> 3
        else -> 4
    }

    fun total(h: FocusHistory, day: LocalDate) = h.days[day.toString()]?.let { Total(it.first, it.second) } ?: Total()

    fun total(h: FocusHistory, days: List<LocalDate>) = days.fold(Total()) { t, d -> total(h, d).let { Total(t.sessions + it.sessions, t.minutes + it.minutes) } }

    fun all(h: FocusHistory) = Total(h.days.values.sumOf { it.first }, h.days.values.sumOf { it.second })

    fun week(day: LocalDate, first: DayOfWeek): List<LocalDate> {
        val start = day.with(TemporalAdjusters.previousOrSame(first))
        return List(7) { start.plusDays(it.toLong()) }
    }

    fun month(day: LocalDate): List<LocalDate> = List(day.lengthOfMonth()) { day.withDayOfMonth(it + 1) }

    /** Days in a row with a finished session, up to today; a today without one yet doesn't end it. */
    fun streak(h: FocusHistory, today: LocalDate): Int {
        fun done(d: LocalDate) = (h.days[d.toString()]?.first ?: 0) > 0
        var day = if (done(today)) today else today.minusDays(1)
        var n = 0
        while (done(day)) { n++; day = day.minusDays(1) }
        return n
    }

    /** Seconds of [s] per notebook (null = without one); together exactly its minutes. */
    fun split(s: FocusSession): Map<String?, Int> {
        val all = s.minutes * 60
        val sum = s.books.values.sum()
        val out = LinkedHashMap<String?, Int>()
        // A changed clock can't give the notebooks more than the session had.
        s.books.entries.sortedByDescending { it.value }.forEach { (k, v) -> out[k] = if (sum > all) (v.toLong() * all / sum).toInt() else v }
        // Seconds lost to rounding a session to minutes aren't "without a notebook".
        val rest = all - out.values.sum()
        if (rest >= 60 || out.isEmpty()) out[null] = rest
        else out.keys.first().let { out[it] = out.getValue(it) + rest }
        return out
    }

    /** Seconds per notebook in [days], most first; null = without one. Older totals aren't in it: see [oldMinutes]. */
    fun books(h: FocusHistory, days: List<LocalDate>): List<Pair<String?, Int>> {
        val out = HashMap<String?, Int>()
        days.forEach { d -> h.byDay[d.toString()]?.forEach { s -> split(s).forEach { (k, v) -> out[k] = (out[k] ?: 0) + v } } }
        return out.filterValues { it > 0 }.toList().sortedByDescending { it.second }
    }

    /** Minutes per linked task in [days], most first. */
    fun tasks(h: FocusHistory, days: List<LocalDate>): List<Pair<String, Int>> =
        days.flatMap { h.byDay[it.toString()].orEmpty() }.filter { it.task != null }
            .groupBy { it.task!! }.mapValues { (_, l) -> l.sumOf { it.minutes } }.toList().sortedByDescending { it.second }

    /** Minutes in [days] from before notebooks were noted. */
    fun oldMinutes(h: FocusHistory, days: List<LocalDate>) = days.sumOf { h.oldDays[it.toString()]?.second ?: 0 }

    /** Minutes between two lines of the chart: at most four lines above zero. */
    fun step(maxMinutes: Int) = listOf(5, 10, 15, 30, 60, 120, 180, 240, 360).firstOrNull { maxMinutes <= it * 4 } ?: 480

    fun span(minutes: Int): String {
        val m = minutes.coerceAtLeast(0)
        return when {
            m < 60 -> "$m min"
            m % 60 == 0 -> "${m / 60} h"
            else -> "${m / 60} h ${m % 60} min"
        }
    }

    /** What the page and the texts call focus time from before notebooks were noted. */
    const val OLD = "Before notebooks were noted"

    /** Seconds of several parts as whole minutes that together still give the whole: the largest remainders get the minutes left over. */
    fun minutes(seconds: List<Int>): List<Int> {
        val out = seconds.map { it / 60 }.toMutableList()
        val left = (seconds.sum() + 30) / 60 - out.sum()
        seconds.indices.sortedByDescending { seconds[it] % 60 }.take(left).forEach { out[it]++ }
        return out
    }

    /** Named parts with their time in words. */
    fun spans(parts: List<Pair<String, Int>>): List<Pair<String, String>> =
        parts.map { it.first }.zip(minutes(parts.map { it.second }).map { if (it == 0) "under 1 min" else span(it) })

    fun sessions(n: Int) = if (n == 1) "1 session" else "$n sessions"

    private val LONG = DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", Locale.ENGLISH)
    private val SHORT = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
    private val DAY_MONTH = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
    private val MONTH = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)

    fun long(d: LocalDate): String = d.format(LONG)
    fun short(d: LocalDate): String = d.format(SHORT)
    fun monthName(d: LocalDate): String = d.format(MONTH)
    fun range(days: List<LocalDate>): String = "${days.first().format(DAY_MONTH)} – ${days.last().format(DAY_MONTH)} ${days.last().year}"

    /** What the texts call things: locked and deleted notebooks, and tasks, by the app's own rules. */
    class Names(val book: (String) -> String, val task: (String) -> String?, val time: (Long) -> String)

    /** "Physics" or "Physics 15 min, Maths 10 min". */
    fun books(s: FocusSession, n: Names): String {
        val parts = split(s).entries.groupBy({ it.key?.let(n.book) ?: "No notebook" }, { it.value }).mapValues { it.value.sum() }
        return if (parts.size == 1) parts.keys.first() else spans(parts.toList()).joinToString(", ") { "${it.first} ${it.second}" }
    }

    private fun line(s: FocusSession, n: Names) = buildList {
        add(if (s.byHand) span(s.minutes) else "${n.time(s.start)}–${n.time(s.end)}, ${span(s.minutes)}")
        add(books(s, n))
        s.task?.let(n.task)?.let { add("task: $it") }
        if (s.early) add("stopped early")
        if (s.byHand) add("added by hand")
    }.joinToString(", ")

    private fun sum(t: Total) = "${span(t.minutes)}, ${sessions(t.sessions)}"

    /** One day for a journal. */
    fun dayText(h: FocusHistory, day: LocalDate, n: Names): String = buildString {
        append("Focus on ").append(long(day)).append('\n').append(sum(total(h, day)))
        h.byDay[day.toString()]?.forEach { append("\n- ").append(line(it, n)) }
        h.oldDays[day.toString()]?.let { append("\n- ").append(sum(Total(it.first, it.second))).append(", no details kept") }
    }

    /** A week or month for a journal: the days with focus time, then notebooks and tasks. */
    fun rangeText(h: FocusHistory, days: List<LocalDate>, title: String, n: Names): String = buildString {
        append("Focus, ").append(title).append("\nTotal: ").append(sum(total(h, days)))
        days.forEach { d -> total(h, d).takeIf { it.minutes > 0 || it.sessions > 0 }?.let { append("\n- ").append(short(d)).append(": ").append(sum(it)) } }
        val books = books(h, days).groupBy({ it.first?.let(n.book) ?: "No notebook" }, { it.second }).mapValues { it.value.sum() }
        if (books.isNotEmpty()) {
            append("\n\nBy notebook")
            val old = oldMinutes(h, days)
            spans(books.toList() + if (old > 0) listOf(OLD to old * 60) else emptyList()).forEach { (k, v) -> append("\n- ").append(k).append(": ").append(v) }
        }
        val tasks = tasks(h, days).mapNotNull { (id, m) -> n.task(id)?.let { it to m } }
        if (tasks.isNotEmpty()) {
            append("\n\nBy task")
            tasks.forEach { (k, v) -> append("\n- ").append(k).append(": ").append(span(v)) }
        }
    }
}
