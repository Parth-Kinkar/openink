package io.github.parthkinkar.openink.focus

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate

class FocusStatsTest {
    private val min = 60_000L
    private val s = FocusSettings()
    private val t0 = 1_000_000L

    private fun ses(id: String, day: String, minutes: Int = 25, books: Map<String, Int> = emptyMap(), task: String? = null, early: Boolean = false, byHand: Boolean = false, start: Long = 0, at: Long = 1) =
        FocusSession(id, day, start, start + minutes * min, minutes, books, task, early, byHand, at)
    private fun of(vararg l: FocusSession) = l.fold(FocusHistory()) { h, x -> h.add(x) }
    private fun d(x: String) = LocalDate.parse(x)
    private val names = FocusStats.Names({ it.uppercase() }, { "Task $it" }, { "${it / min}m" })

    // ---- Time per notebook while the timer runs

    @Test fun timeIsSplitByOpenNotebook() {
        var st = FocusTimer.opened(FocusState(), "a", t0)
        st = FocusTimer.start(st, s, t0)
        st = FocusTimer.opened(st, null, t0 + 10 * min)
        st = FocusTimer.opened(st, "b", t0 + 12 * min)
        val f = FocusTimer.advance(st, s, t0 + 40 * min).finished.single()
        assertEquals(t0, f.start)
        assertEquals(t0 + 25 * min, f.at)
        assertEquals(mapOf("a" to 600, "b" to 13 * 60), f.books)
        assertEquals(false, f.early)
    }

    @Test fun pausedTimeAndBreaksDontCount() {
        var st = FocusTimer.start(FocusTimer.opened(FocusState(), "a", 0), s, t0)
        st = FocusTimer.pause(st, t0 + 5 * min)
        st = FocusTimer.opened(st, "b", t0 + 30 * min)
        st = FocusTimer.resume(st, t0 + 60 * min)
        val step = FocusTimer.advance(st, s.copy(autoStartBreaks = true, autoStartFocus = true), t0 + 80 * min)
        assertEquals(mapOf("a" to 300, "b" to 1200), step.finished.single().books)
        // The break, then the next focus counts from zero for the notebook still open.
        val next = FocusTimer.advance(step.state, s.copy(autoStartBreaks = true, autoStartFocus = true), t0 + 110 * min).finished.single()
        assertEquals(mapOf("b" to 1500), next.books)
        assertEquals(t0 + 85 * min, next.start)
    }

    @Test fun leavingLateCountsOnlyUpToTheEnd() {
        val st = FocusTimer.opened(FocusTimer.start(FocusTimer.opened(FocusState(), "a", 0), s, t0), null, t0 + 90 * min)
        assertEquals(mapOf("a" to 1500), FocusTimer.advance(st, s, t0 + 91 * min).finished.single().books)
    }

    @Test fun trackSurvivesARestartWithoutTheOpenNotebook() {
        var st = FocusTimer.start(FocusTimer.opened(FocusState(), "a", 0), s, t0)
        st = FocusTimer.opened(st, null, t0 + 4 * min)
        st = FocusState.from(JSONObject(st.json().toString()))
        assertNull(st.track.book)
        st = FocusTimer.opened(st, "a", t0 + 20 * min)
        assertEquals(mapOf("a" to 540), FocusTimer.advance(st, s, t0 + 25 * min).finished.single().books)
    }

    @Test fun stoppingEarlyKeepsWholeMinutes() {
        val st = FocusTimer.start(FocusTimer.opened(FocusState(taskId = "x"), "a", 0), s, t0)
        assertNull(FocusTimer.stoppedEarly(st, t0 + min - 1))
        val f = FocusTimer.stoppedEarly(st, t0 + 7 * min + 59_000)!!
        assertEquals(7, f.minutes); assertTrue(f.early); assertEquals("x", f.taskId); assertEquals(t0, f.start)
        // Stopped hours after pausing: it ended at the pause.
        val p = FocusTimer.stoppedEarly(FocusTimer.pause(st, t0 + 3 * min), t0 + 500 * min)!!
        assertEquals(3, p.minutes); assertEquals(t0 + 3 * min, p.at); assertEquals(mapOf("a" to 180), p.books)
        // A break, or nothing running, has none.
        assertNull(FocusTimer.stoppedEarly(FocusTimer.start(FocusState(phase = FocusPhaseKind.SHORT_BREAK), s, t0), t0 + 4 * min))
        assertNull(FocusTimer.stoppedEarly(FocusState(), t0))
        // "+5 min" isn't focus time by itself.
        assertEquals(2, FocusTimer.stoppedEarly(FocusTimer.addFive(st), t0 + 2 * min)!!.minutes)
    }

    // ---- History

    @Test fun earlySessionsCountTheirTimeOnly() {
        val h = of(ses("1", "2026-12-30", task = "x"), ses("2", "2026-12-30", 7, task = "x", early = true))
        assertEquals(1 to 32, h.days["2026-12-30"])
        assertEquals(1 to 32, h.tasks["x"])
    }

    @Test fun olderTotalsAreAddedOnce() {
        val a = FocusHistory(old = mapOf("tab" to FocusLog(mapOf("2026-12-01" to (2 to 50)), mapOf("x" to (1 to 25))))).add(ses("1", "2026-12-01", task = "x"))
        val b = FocusHistory(old = mapOf("other" to FocusLog(mapOf("2026-12-01" to (1 to 10)))))
        val m = a.merged(b).merged(b).merged(a)
        assertEquals(4 to 85, m.days["2026-12-01"])
        assertEquals(2 to 50, m.tasks["x"])
        assertEquals(60, FocusStats.oldMinutes(m, listOf(d("2026-12-01"))))
    }

    @Test fun deletedStaysDeletedAndUndoWins() {
        val x = ses("1", "2026-12-30", at = 10)
        val both = of(x)
        val del = both.delete("1", 20)
        assertTrue(del.merged(both).sessions.isEmpty())
        assertTrue(both.merged(del).sessions.isEmpty())
        val undone = del.restore(x, 20)
        assertEquals(setOf("1"), undone.merged(del).sessions.keys)
        assertEquals(setOf("1"), del.merged(undone).sessions.keys)
        assertTrue(del.merged(undone).gone.isEmpty())
    }

    @Test fun mergeIsTheSameBothWaysAndQuietWhenNothingIsNew() {
        val a = of(ses("1", "2026-12-30"), ses("2", "2026-12-31")).delete("2", 9)
        val b = of(ses("3", "2026-12-29"))
        assertTrue(a.merged(b).sameAs(b.merged(a)))
        val m = a.merged(b)
        assertSame(m, m.merged(b))
    }

    @Test fun historyRoundTripsAndSkipsBrokenSessions() {
        val h = of(ses("1", "2026-12-30", books = mapOf("a" to 90), task = "x"), ses("2", "2026-12-31", byHand = true)).delete("2", 9)
            .copy(old = mapOf("tab" to FocusLog(mapOf("2026-12-01" to (2 to 50)))))
        val o = JSONObject(h.json().put("rev", h.rev).toString())
        assertEquals(h, FocusHistory.from(o))
        o.getJSONArray("sessions").put(JSONObject().put("id", "bad").put("day", "yesterday"))
        assertEquals(setOf("1"), FocusHistory.from(o).sessions.keys)
        assertTrue(FocusHistory.from(JSONObject()).isEmpty)
    }

    // ---- Stats

    @Test fun weeksAndMonths() {
        assertEquals(d("2026-12-28"), FocusStats.week(d("2026-12-31"), DayOfWeek.MONDAY).first())
        assertEquals(d("2026-12-27"), FocusStats.week(d("2026-12-31"), DayOfWeek.SUNDAY).first())
        assertEquals(29, FocusStats.month(d("2028-02-10")).size)
        val h = of(ses("1", "2026-12-31"), ses("2", "2027-01-02", 40))
        assertEquals(FocusStats.Total(2, 65), FocusStats.total(h, FocusStats.week(d("2027-01-01"), DayOfWeek.MONDAY)))
        assertEquals(FocusStats.Total(1, 25), FocusStats.total(h, FocusStats.month(d("2026-12-05"))))
    }

    @Test fun streakNeedsFinishedSessions() {
        val h = of(ses("1", "2026-12-28"), ses("2", "2026-12-29"), ses("3", "2026-12-30"), ses("4", "2026-12-31", 5, early = true))
        assertEquals(3, FocusStats.streak(h, d("2026-12-31")))
        assertEquals(3, FocusStats.streak(h, d("2026-12-30")))
        assertEquals(0, FocusStats.streak(h, d("2027-01-01")))
    }

    @Test fun splitAddsUpToTheSession() {
        assertEquals(mapOf<String?, Int>(null to 1500), FocusStats.split(ses("1", "2026-12-30")))
        assertEquals(mapOf<String?, Int>("a" to 600, null to 900), FocusStats.split(ses("1", "2026-12-30", books = mapOf("a" to 600))))
        // Seconds short of the whole minutes belong to the notebook.
        assertEquals(mapOf<String?, Int>("a" to 1500), FocusStats.split(ses("1", "2026-12-30", books = mapOf("a" to 1498))))
        assertEquals(1500, FocusStats.split(ses("1", "2026-12-30", books = mapOf("a" to 4000, "b" to 900))).values.sum())
    }

    @Test fun partsInMinutesGiveTheWhole() {
        assertEquals(listOf(3, 1, 1), FocusStats.minutes(listOf(162, 48, 90)))
        assertEquals(listOf(1, 0, 0), FocusStats.minutes(listOf(20, 20, 20)))
        assertEquals(listOf("a" to "4 min", "b" to "under 1 min"), FocusStats.spans(listOf("a" to 230, "b" to 10)))
        val s = ses("1", "2026-12-30", 5, books = mapOf("a" to 162, "b" to 48))
        assertEquals("A 3 min, B 1 min, No notebook 1 min", FocusStats.books(s, names))
    }

    @Test fun levelsAndSteps() {
        assertEquals(listOf(0, 1, 1, 2, 3, 4), listOf(0, 1, 29, 30, 60, 120).map(FocusStats::level))
        assertEquals(5, FocusStats.step(20)); assertEquals(30, FocusStats.step(120)); assertEquals(60, FocusStats.step(130)); assertEquals(480, FocusStats.step(1500))
    }

    @Test fun textsForAJournal() {
        val h = of(
            ses("1", "2026-12-31", start = 540 * min, books = mapOf("a" to 900, "b" to 600), task = "x"),
            ses("2", "2026-12-31", 7, start = 600 * min, early = true), ses("3", "2026-12-30", 60, byHand = true, books = mapOf("a" to 3600)),
        )
        assertEquals(
            "Focus on Thursday, 31 December 2026\n32 min, 1 session\n- 540m–565m, 25 min, A 15 min, B 10 min, task: Task x\n- 600m–607m, 7 min, No notebook, stopped early",
            FocusStats.dayText(h, d("2026-12-31"), names),
        )
        val week = FocusStats.week(d("2026-12-31"), DayOfWeek.MONDAY)
        assertEquals(
            "Focus, 28 Dec – 3 Jan 2027\nTotal: 1 h 32 min, 2 sessions\n- Wed 30 Dec: 1 h, 1 session\n- Thu 31 Dec: 32 min, 1 session" +
                "\n\nBy notebook\n- A: 1 h 15 min\n- B: 10 min\n- No notebook: 7 min\n\nBy task\n- Task x: 25 min",
            FocusStats.rangeText(h, week, FocusStats.range(week), names),
        )
    }
}
