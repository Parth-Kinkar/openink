package io.github.parthkinkar.openink.focus

import org.json.JSONArray
import org.json.JSONObject

/*
 * The focus timer's rules, without Android: phases, what Start / Pause / Skip do, and what
 * happens when a phase ends. Time is always worked out from a fixed end time (wall clock), never
 * counted in steps, so the timer stays exact when the app is closed or the tablet sleeps.
 */

enum class FocusPhaseKind { FOCUS, SHORT_BREAK, LONG_BREAK }

enum class FocusRun { IDLE, RUNNING, PAUSED, FOCUS_DONE, BREAK_OVER }

/** Settings → Focus (this tablet only). */
data class FocusSettings(
    val focusMinutes: Int = 25,
    val shortBreakMinutes: Int = 5,
    val longBreakMinutes: Int = 15,
    val longBreakEvery: Int = 4,
    val autoStartBreaks: Boolean = false,
    val autoStartFocus: Boolean = false,
    val keepScreenOn: Boolean = true,
    val alertSound: Boolean = true,
    val alertVibrate: Boolean = true,
    val linkTasks: Boolean = false,
    /** Focus sounds mixed (up to [FocusMix.MAX], play during focus sessions only), binaural beat in Hz, master volume 0–1. */
    val mix: List<MixLayer> = emptyList(),
    val beatHz: Int = 10,
    val soundVolume: Float = 0.6f,
    /** Whether the timer card's Sound section is open. */
    val soundOpen: Boolean = false,
) {

    fun minutes(phase: FocusPhaseKind) = when (phase) {
        FocusPhaseKind.FOCUS -> focusMinutes
        FocusPhaseKind.SHORT_BREAK -> shortBreakMinutes
        FocusPhaseKind.LONG_BREAK -> longBreakMinutes
    }

    fun lengthMs(phase: FocusPhaseKind) = minutes(phase) * 60_000L

    fun json() = JSONObject()
        .put("focus", focusMinutes).put("short", shortBreakMinutes).put("long", longBreakMinutes).put("every", longBreakEvery)
        .put("autoBreaks", autoStartBreaks).put("autoFocus", autoStartFocus).put("screenOn", keepScreenOn)
        .put("sound", alertSound).put("vibrate", alertVibrate).put("linkTasks", linkTasks)
        .put("mix", JSONArray().apply { mix.forEach { put(JSONObject().put("id", it.id).put("vol", it.volume.toDouble())) } })
        .put("beat", beatHz).put("soundVolume", soundVolume.toDouble()).put("soundOpen", soundOpen)

    companion object {
        fun from(o: JSONObject?): FocusSettings {
            val d = FocusSettings()
            if (o == null) return d
            return FocusSettings(
                focusMinutes = o.optInt("focus", d.focusMinutes).coerceIn(1, 180),
                shortBreakMinutes = o.optInt("short", d.shortBreakMinutes).coerceIn(1, 60),
                longBreakMinutes = o.optInt("long", d.longBreakMinutes).coerceIn(1, 120),
                longBreakEvery = o.optInt("every", d.longBreakEvery).coerceIn(1, 12),
                autoStartBreaks = o.optBoolean("autoBreaks", d.autoStartBreaks),
                autoStartFocus = o.optBoolean("autoFocus", d.autoStartFocus),
                keepScreenOn = o.optBoolean("screenOn", d.keepScreenOn),
                alertSound = o.optBoolean("sound", d.alertSound),
                alertVibrate = o.optBoolean("vibrate", d.alertVibrate),
                linkTasks = o.optBoolean("linkTasks", d.linkTasks),
                mix = o.optJSONArray("mix")?.let { a ->
                    (0 until a.length()).mapNotNull { i -> a.optJSONObject(i) }
                        .mapNotNull { m -> m.optString("id").takeIf { it.isNotBlank() }?.let { MixLayer(it, m.optDouble("vol", 0.7).toFloat().coerceIn(0f, 1f)) } }
                        .distinctBy { it.id }.take(FocusMix.MAX)
                }
                    // 2.3.0 kept one sound: "focusSound": "BROWN" etc.
                    ?: o.optString("focusSound").takeIf { it.isNotBlank() && it != "OFF" }?.let { listOf(MixLayer(it.lowercase(), MixLayer.DEFAULT_VOLUME)) }
                    ?: d.mix,
                beatHz = o.optInt("beat", d.beatHz).coerceIn(1, 40),
                soundVolume = o.optDouble("soundVolume", d.soundVolume.toDouble()).toFloat().coerceIn(0f, 1f),
                soundOpen = o.optBoolean("soundOpen", d.soundOpen),
            )
        }
    }
}

/**
 * Where the timer is. [endAt] (wall clock, ms) counts while RUNNING; [leftMs] while PAUSED.
 * [totalMs] is the running phase's length including "+5 min". [done] = focus sessions finished in
 * this cycle (back to 0 after the long break). In FOCUS_DONE, [nextBreak] is the break that's due.
 */
data class FocusState(
    val phase: FocusPhaseKind = FocusPhaseKind.FOCUS,
    val run: FocusRun = FocusRun.IDLE,
    val endAt: Long = 0,
    val leftMs: Long = 0,
    val totalMs: Long = 0,
    val done: Int = 0,
    val nextBreak: FocusPhaseKind = FocusPhaseKind.SHORT_BREAK,
    val taskId: String? = null,
    /** When the last phase ended (for the end alert; 0 = none). */
    val endedAt: Long = 0,
) {
    val active get() = run != FocusRun.IDLE

    fun remainingMs(now: Long) = when (run) {
        FocusRun.RUNNING -> (endAt - now).coerceAtLeast(0)
        FocusRun.PAUSED -> leftMs
        else -> 0
    }

    fun json() = JSONObject()
        .put("phase", phase.name).put("run", run.name).put("endAt", endAt).put("leftMs", leftMs)
        .put("totalMs", totalMs).put("done", done).put("nextBreak", nextBreak.name)
        .put("taskId", taskId ?: JSONObject.NULL).put("endedAt", endedAt)

    companion object {
        fun from(o: JSONObject?): FocusState {
            if (o == null) return FocusState()
            return FocusState(
                phase = enumOr(o.optString("phase"), FocusPhaseKind.FOCUS),
                run = enumOr(o.optString("run"), FocusRun.IDLE),
                endAt = o.optLong("endAt"),
                leftMs = o.optLong("leftMs"),
                totalMs = o.optLong("totalMs"),
                done = o.optInt("done"),
                nextBreak = enumOr(o.optString("nextBreak"), FocusPhaseKind.SHORT_BREAK),
                taskId = if (o.isNull("taskId")) null else o.optString("taskId").ifEmpty { null },
                endedAt = o.optLong("endedAt"),
            )
        }

        private inline fun <reified E : Enum<E>> enumOr(name: String, d: E): E = enumValues<E>().firstOrNull { it.name == name } ?: d
    }
}

/** A focus session that ran to its end. */
data class FinishedFocus(val at: Long, val minutes: Int, val taskId: String?)

/** Sessions and minutes, per day ("2026-12-13") and per task; kept for 60 days / all tasks. */
data class FocusLog(
    val days: Map<String, Pair<Int, Int>> = emptyMap(),
    val tasks: Map<String, Pair<Int, Int>> = emptyMap(),
) {
    fun add(day: String, f: FinishedFocus): FocusLog {
        val d = days[day] ?: (0 to 0)
        val nextDays = (days + (day to (d.first + 1 to d.second + f.minutes))).entries
            .sortedByDescending { it.key }.take(60).associate { it.key to it.value }
        val nextTasks = f.taskId?.let { id -> val t = tasks[id] ?: (0 to 0); tasks + (id to (t.first + 1 to t.second + f.minutes)) } ?: tasks
        return FocusLog(nextDays, nextTasks)
    }

    fun json() = JSONObject()
        .put("days", JSONObject().apply { days.forEach { (k, v) -> put(k, JSONArray().put(v.first).put(v.second)) } })
        .put("tasks", JSONObject().apply { tasks.forEach { (k, v) -> put(k, JSONArray().put(v.first).put(v.second)) } })

    companion object {
        fun from(o: JSONObject?): FocusLog {
            if (o == null) return FocusLog()
            fun map(m: JSONObject?) = buildMap {
                m?.keys()?.forEach { k -> m.optJSONArray(k)?.let { put(k, it.optInt(0) to it.optInt(1)) } }
            }
            return FocusLog(map(o.optJSONObject("days")), map(o.optJSONObject("tasks")))
        }
    }
}

/** The result of letting time pass: the new state, focus sessions that finished, the last phase that ended. */
data class FocusStep(val state: FocusState, val finished: List<FinishedFocus> = emptyList(), val ended: FocusPhaseKind? = null)

object FocusTimer {
    private const val FIVE_MIN = 5 * 60_000L

    /** The break after [done] finished focus sessions. */
    fun breakAfter(done: Int, s: FocusSettings) = if (done >= s.longBreakEvery) FocusPhaseKind.LONG_BREAK else FocusPhaseKind.SHORT_BREAK

    private fun runPhase(st: FocusState, phase: FocusPhaseKind, s: FocusSettings, from: Long): FocusState {
        val len = s.lengthMs(phase)
        return st.copy(phase = phase, run = FocusRun.RUNNING, endAt = from + len, totalMs = len, leftMs = 0)
    }

    /** Start (idle: the chosen phase), "Start break" (focus done), "Start focus" (break over). */
    fun start(st: FocusState, s: FocusSettings, now: Long): FocusState = when (st.run) {
        FocusRun.IDLE -> runPhase(st, st.phase, s, now)
        FocusRun.FOCUS_DONE -> runPhase(st, st.nextBreak, s, now)
        FocusRun.BREAK_OVER -> runPhase(st, FocusPhaseKind.FOCUS, s, now)
        FocusRun.PAUSED -> resume(st, now)
        FocusRun.RUNNING -> st
    }

    fun pause(st: FocusState, now: Long) =
        if (st.run == FocusRun.RUNNING) st.copy(run = FocusRun.PAUSED, leftMs = st.remainingMs(now), endAt = 0) else st

    fun resume(st: FocusState, now: Long) =
        if (st.run == FocusRun.PAUSED) st.copy(run = FocusRun.RUNNING, endAt = now + st.leftMs, leftMs = 0) else st

    fun addFive(st: FocusState) = when (st.run) {
        FocusRun.RUNNING -> st.copy(endAt = st.endAt + FIVE_MIN, totalMs = st.totalMs + FIVE_MIN)
        FocusRun.PAUSED -> st.copy(leftMs = st.leftMs + FIVE_MIN, totalMs = st.totalMs + FIVE_MIN)
        else -> st
    }

    /** Stop: back to idle on the same phase (a finished/over card goes back to focus). Sessions done stay. */
    fun reset(st: FocusState) = st.copy(
        run = FocusRun.IDLE, endAt = 0, leftMs = 0, totalMs = 0,
        phase = if (st.run == FocusRun.FOCUS_DONE || st.run == FocusRun.BREAK_OVER) FocusPhaseKind.FOCUS else st.phase,
    )

    /** Pick the phase on the idle card. */
    fun pick(st: FocusState, phase: FocusPhaseKind) = if (st.run == FocusRun.IDLE) st.copy(phase = phase) else st

    /**
     * Skip: a running focus goes to its break without counting as a session; a running break goes
     * to the next focus; "Skip break" and the break-over "Skip" go back to an idle focus. The next
     * phase starts by itself when its "Start … automatically" switch is on.
     */
    fun skip(st: FocusState, s: FocusSettings, now: Long): FocusState = when (st.run) {
        FocusRun.RUNNING, FocusRun.PAUSED -> if (st.phase == FocusPhaseKind.FOCUS) {
            val next = breakAfter(st.done, s)
            if (s.autoStartBreaks) runPhase(st, next, s, now)
            else st.copy(phase = next, run = FocusRun.IDLE, endAt = 0, leftMs = 0, totalMs = 0)
        } else {
            val done = if (st.phase == FocusPhaseKind.LONG_BREAK) 0 else st.done
            if (s.autoStartFocus) runPhase(st.copy(done = done), FocusPhaseKind.FOCUS, s, now)
            else st.copy(phase = FocusPhaseKind.FOCUS, run = FocusRun.IDLE, done = done, endAt = 0, leftMs = 0, totalMs = 0)
        }
        FocusRun.FOCUS_DONE -> st.copy(
            phase = FocusPhaseKind.FOCUS, run = FocusRun.IDLE, totalMs = 0,
            done = if (st.nextBreak == FocusPhaseKind.LONG_BREAK) 0 else st.done,
        )
        FocusRun.BREAK_OVER -> st.copy(phase = FocusPhaseKind.FOCUS, run = FocusRun.IDLE, totalMs = 0)
        FocusRun.IDLE -> st
    }

    /** How long "Focus done" / "Break over" waits for the user before the timer goes back to idle. */
    const val WAIT_MS = 60 * 60_000L

    /** Whether a finished phase has been waiting for [WAIT_MS]. */
    fun waitedOut(st: FocusState, now: Long) =
        (st.run == FocusRun.FOCUS_DONE || st.run == FocusRun.BREAK_OVER) && now - st.endedAt >= WAIT_MS

    /** Back to an idle focus once a finished phase has waited too long (sessions done stay, as with Skip). */
    fun expire(st: FocusState, s: FocusSettings, now: Long): FocusState = if (waitedOut(st, now)) skip(st, s, now) else st

    /**
     * Lets time pass up to [now]: each phase whose end time has come ends, at that end time (so an
     * automatic next phase starts exactly where the last one ended, even if the app was closed).
     */
    fun advance(st0: FocusState, s: FocusSettings, now: Long): FocusStep {
        var st = st0
        val finished = mutableListOf<FinishedFocus>()
        var ended: FocusPhaseKind? = null
        var guard = 0
        while (st.run == FocusRun.RUNNING && now >= st.endAt && guard++ < 500) {
            val at = st.endAt
            ended = st.phase
            st = if (st.phase == FocusPhaseKind.FOCUS) {
                finished += FinishedFocus(at, ((st.totalMs + 30_000) / 60_000).toInt(), st.taskId)
                val done = st.done + 1
                val next = breakAfter(done, s)
                if (s.autoStartBreaks) runPhase(st.copy(done = done), next, s, at)
                else st.copy(run = FocusRun.FOCUS_DONE, done = done, nextBreak = next, endAt = 0, totalMs = 0)
            } else {
                val done = if (st.phase == FocusPhaseKind.LONG_BREAK) 0 else st.done
                if (s.autoStartFocus) runPhase(st.copy(done = done), FocusPhaseKind.FOCUS, s, at)
                else st.copy(run = FocusRun.BREAK_OVER, done = done, endAt = 0, totalMs = 0)
            }
            st = st.copy(endedAt = at)
        }
        return FocusStep(st, finished, ended)
    }
}
