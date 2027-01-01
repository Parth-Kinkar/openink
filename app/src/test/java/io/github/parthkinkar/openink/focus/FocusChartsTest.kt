package io.github.parthkinkar.openink.focus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class FocusChartsTest {
    private val zone = ZoneId.of("Asia/Kolkata") // half an hour off the full hours of UTC
    private val today = LocalDate.parse("2027-01-10")
    private fun ms(t: String) = LocalDateTime.parse(t).atZone(zone).toInstant().toEpochMilli()
    private fun ses(from: String, to: String, vararg books: Pair<String, Int>, minutes: Int? = null, byHand: Boolean = false): FocusSession {
        val m = minutes ?: ((ms(to) - ms(from)) / 60_000).toInt()
        return FocusSession("$from-${books.toList()}", to.take(10), ms(from), ms(to), m, books.associate { it.first to it.second * 60 }, byHand = byHand)
    }
    private fun of(vararg l: FocusSession) = l.fold(FocusHistory()) { h, x -> h.add(x) }
    private fun books(vararg minutes: Pair<String, Int>) =
        of(*minutes.mapIndexed { i, (b, m) -> ses("2027-01-0${1 + i % 9}T1$i:00".take(16), "2027-01-0${1 + i % 9}T1$i:50", b to m, minutes = m) }.toTypedArray())

    @Test fun colorsGoInTheOrderOfFirstUse() {
        assertEquals(mapOf("a" to 0, "b" to 1, "c" to 2), FocusCharts.colors(books("a" to 5, "b" to 40, "c" to 20), today, emptyMap()) { true })
    }

    @Test fun aNotebookKeepsItsColor() {
        val h = books("a" to 5, "b" to 40, "c" to 20)
        assertEquals(mapOf("a" to 3, "b" to 0, "c" to 1), FocusCharts.colors(h, today, mapOf("a" to 3), { true }))
        // A deleted one gives its colour back.
        assertEquals(mapOf("b" to 1, "c" to 0), FocusCharts.colors(h, today, mapOf("a" to 0, "b" to 1)) { it != "a" })
    }

    @Test fun onlyTheMostUsedHaveColors() {
        val h = books("a" to 1, "b" to 10, "c" to 11, "d" to 12, "e" to 13, "f" to 14, "g" to 15, "h" to 16)
        val kept = "abcdefg".mapIndexed { i, x -> "$x" to i }.toMap()
        val now = FocusCharts.colors(h, today, kept) { true }
        assertEquals(kept - "a" + ("h" to 0), now)
        assertNull(now["a"])
    }

    @Test fun lateUseCountsMoreThanOld() {
        val old = ses("2026-01-05T10:00", "2026-01-05T15:00", "old" to 300)
        val new = "abcdefg".mapIndexed { i, x -> ses("2027-01-05T1$i:00", "2027-01-05T1$i:10", "$x" to 10) }
        assertNull(FocusCharts.colors(of(old, *new.toTypedArray()), today, mapOf("old" to 0)) { true }["old"])
        assertEquals(0, FocusCharts.colors(of(old, new[0]), today, emptyMap()) { true }["old"])
    }

    @Test fun partsAddUpToTheDay() {
        val h = of(ses("2027-01-05T10:00", "2027-01-05T11:00", "a" to 30, "b" to 10), ses("2027-01-05T12:00", "2027-01-05T12:20", "x" to 20))
            .copy(old = mapOf("t" to FocusLog(days = mapOf("2027-01-05" to (1 to 15)))))
        val parts = FocusCharts.parts(h, listOf(LocalDate.parse("2027-01-05"))) { mapOf("a" to 4, "b" to 2)[it] }
        assertEquals(listOf(2 to 600, 4 to 1800, null to (20 + 20 + 15) * 60), parts)
        assertEquals(FocusStats.total(h, LocalDate.parse("2027-01-05")).minutes * 60, parts.sumOf { it.second })
    }

    @Test fun sessionsOnTheClock() {
        val h = of(ses("2027-01-04T23:40", "2027-01-05T00:20", "a" to 40), ses("2027-01-05T09:00", "2027-01-05T09:50", "b" to 50), ses("2027-01-05T10:00", "2027-01-05T10:30", byHand = true))
        assertEquals(listOf(0 to 20, 540 to 590), FocusCharts.clock(h, LocalDate.parse("2027-01-05"), zone).map { it.from to it.to })
    }

    @Test fun minutesPerHour() {
        // 60 minutes of focus within 90 minutes: a pause.
        val h = of(ses("2027-01-05T09:30", "2027-01-05T11:00", "a" to 60, minutes = 60), ses("2027-01-05T14:00", "2027-01-05T15:00", byHand = true))
        val hours = FocusCharts.hours(h, listOf(LocalDate.parse("2027-01-05")), zone)
        assertEquals(mapOf(9 to 20, 10 to 40), hours.withIndex().filter { it.value > 0 }.associate { it.index to it.value })
        assertEquals(9, FocusCharts.peak(hours))
        assertNull(FocusCharts.peak(List(24) { 0 }))
    }
}
