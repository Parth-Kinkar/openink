package io.github.parthkinkar.openink.focus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FocusTimerTest {
    private val s = FocusSettings()
    private val min = 60_000L

    @Test fun startRunsFocusFromAFixedEnd() {
        val st = FocusTimer.start(FocusState(), s, 1000)
        assertEquals(FocusRun.RUNNING, st.run)
        assertEquals(1000 + 25 * min, st.endAt)
        assertEquals(10 * min, st.remainingMs(1000 + 15 * min))
    }

    @Test fun pauseKeepsTimeLeftAndResumeMovesTheEnd() {
        var st = FocusTimer.start(FocusState(), s, 0)
        st = FocusTimer.pause(st, 10 * min)
        assertEquals(15 * min, st.remainingMs(99 * min))
        st = FocusTimer.resume(st, 50 * min)
        assertEquals(65 * min, st.endAt)
    }

    @Test fun focusEndsIntoFocusDoneAndCounts() {
        val st = FocusTimer.start(FocusState(taskId = "t"), s, 0)
        val step = FocusTimer.advance(st, s, 25 * min)
        assertEquals(FocusRun.FOCUS_DONE, step.state.run)
        assertEquals(1, step.state.done)
        assertEquals(FocusPhaseKind.SHORT_BREAK, step.state.nextBreak)
        assertEquals(listOf(FinishedFocus(25 * min, 25, "t")), step.finished)
        assertEquals(FocusPhaseKind.FOCUS, step.ended)
    }

    @Test fun notYetEndedChangesNothing() {
        val st = FocusTimer.start(FocusState(), s, 0)
        val step = FocusTimer.advance(st, s, 25 * min - 1)
        assertEquals(st, step.state)
        assertNull(step.ended)
    }

    @Test fun fourthSessionGivesTheLongBreakWhichResetsTheCycle() {
        var st = FocusState(done = 3)
        st = FocusTimer.advance(FocusTimer.start(st, s, 0), s, 25 * min).state
        assertEquals(FocusPhaseKind.LONG_BREAK, st.nextBreak)
        st = FocusTimer.start(st, s, 30 * min)
        assertEquals(FocusPhaseKind.LONG_BREAK, st.phase)
        assertEquals(30 * min + 15 * min, st.endAt)
        st = FocusTimer.advance(st, s, 45 * min).state
        assertEquals(FocusRun.BREAK_OVER, st.run)
        assertEquals(0, st.done)
    }

    @Test fun autoStartChainsPhasesFromTheirEndTimesWhileClosed() {
        val auto = s.copy(autoStartBreaks = true, autoStartFocus = true)
        val st = FocusTimer.start(FocusState(), auto, 0)
        // 25 focus + 5 break + 25 focus = 55 min; at 58 min we are 3 min into the 2nd break.
        val step = FocusTimer.advance(st, auto, 58 * min)
        assertEquals(2, step.finished.size)
        assertEquals(FocusPhaseKind.SHORT_BREAK, step.state.phase)
        assertEquals(FocusRun.RUNNING, step.state.run)
        assertEquals(60 * min, step.state.endAt)
        assertEquals(2, step.state.done)
    }

    @Test fun skipFocusDoesNotCount() {
        val st = FocusTimer.skip(FocusTimer.start(FocusState(), s, 0), s, min)
        assertEquals(FocusRun.IDLE, st.run)
        assertEquals(FocusPhaseKind.SHORT_BREAK, st.phase)
        assertEquals(0, st.done)
    }

    @Test fun skipLongBreakFromDoneResetsCycle() {
        val st = FocusTimer.skip(FocusState(run = FocusRun.FOCUS_DONE, done = 4, nextBreak = FocusPhaseKind.LONG_BREAK), s, 0)
        assertEquals(FocusRun.IDLE, st.run)
        assertEquals(FocusPhaseKind.FOCUS, st.phase)
        assertEquals(0, st.done)
    }

    @Test fun plusFiveExtendsRunningAndPaused() {
        val run = FocusTimer.start(FocusState(), s, 0)
        assertEquals(30 * min, FocusTimer.addFive(run).endAt)
        val paused = FocusTimer.pause(run, 5 * min)
        assertEquals(25 * min, FocusTimer.addFive(paused).leftMs)
    }

    @Test fun jsonRoundTrips() {
        val st = FocusState(FocusPhaseKind.LONG_BREAK, FocusRun.PAUSED, 0, 1234, 9999, 3, FocusPhaseKind.LONG_BREAK, "abc", 77)
        assertEquals(st, FocusState.from(st.json()))
        val set = FocusSettings(30, 7, 20, 3, true, true, false, false, true, true)
        assertEquals(set, FocusSettings.from(set.json()))
        val log = FocusLog().add("2026-12-13", FinishedFocus(0, 25, "t")).add("2026-12-13", FinishedFocus(0, 30, null))
        assertEquals(2 to 55, log.days["2026-12-13"])
        assertEquals(1 to 25, log.tasks["t"])
        assertEquals(log, FocusLog.from(log.json()))
    }
}
