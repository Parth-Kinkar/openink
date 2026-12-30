package io.github.parthkinkar.openink.focus

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/**
 * One focus session in the stats. [day] ("2026-12-31") is the day it ended on where it was done, so
 * travelling doesn't move it. [books] = seconds each notebook was open while the timer ran; what's
 * missing up to [minutes] was spent without a notebook. [early] = stopped or skipped: its time
 * counts, the session doesn't. [byHand] = typed in by the user: no clock times.
 */
data class FocusSession(
    val id: String,
    val day: String,
    val start: Long,
    val end: Long,
    val minutes: Int,
    val books: Map<String, Int> = emptyMap(),
    val task: String? = null,
    val early: Boolean = false,
    val byHand: Boolean = false,
    /** When it was saved or put back (for merging). */
    val at: Long = end,
) {
    val sessions get() = if (early) 0 else 1

    fun json(): JSONObject = JSONObject().put("id", id).put("day", day).put("start", start).put("end", end).put("min", minutes).put("at", at).apply {
        if (books.isNotEmpty()) put("books", JSONObject().apply { books.toSortedMap().forEach { (k, v) -> put(k, v) } })
        if (task != null) put("task", task)
        if (early) put("early", true)
        if (byHand) put("byHand", true)
    }

    companion object {
        fun from(o: JSONObject): FocusSession? {
            val id = o.optString("id").ifEmpty { return null }
            val day = o.optString("day")
            if (runCatching { LocalDate.parse(day) }.isFailure) return null
            val books = o.optJSONObject("books")?.let { b -> b.keys().asSequence().associateWith { b.optInt(it) }.filterValues { it > 0 } }.orEmpty()
            return FocusSession(
                id, day, o.optLong("start"), o.optLong("end"), o.optInt("min").coerceIn(0, 24 * 60), books,
                o.optString("task").ifEmpty { null }, o.optBoolean("early"), o.optBoolean("byHand"), o.optLong("at"),
            )
        }
    }
}

/**
 * Every focus session, kept for good and shared by the user's tablets through Drive when sync is on.
 * [old] = the totals per day and task from before sessions were kept, by the tablet that counted
 * them (so merging twice never doubles them). [gone] = deleted sessions, so another tablet's copy
 * doesn't bring them back.
 */
data class FocusHistory(
    val sessions: Map<String, FocusSession> = emptyMap(),
    val gone: Map<String, Long> = emptyMap(),
    val old: Map<String, FocusLog> = emptyMap(),
    val rev: Long = 0,
) {
    val isEmpty get() = sessions.isEmpty() && gone.isEmpty() && old.isEmpty()

    /** The sessions of each day, in the order they were done; those added by hand last. */
    val byDay: Map<String, List<FocusSession>> by lazy {
        sessions.values.groupBy { it.day }.mapValues { (_, l) -> l.sortedWith(compareBy({ it.byHand }, { it.start }, { it.at }, { it.id })) }
    }

    /** Older totals per day, all tablets together. */
    val oldDays: Map<String, Pair<Int, Int>> by lazy { old.values.map { it.days }.summed() }

    /** Sessions and minutes per day. */
    val days: Map<String, Pair<Int, Int>> by lazy { listOf(oldDays, byDay.mapValues { (_, l) -> l.sumOf { it.sessions } to l.sumOf { it.minutes } }).summed() }

    /** Sessions and minutes per task. */
    val tasks: Map<String, Pair<Int, Int>> by lazy {
        val now = sessions.values.filter { it.task != null }.groupBy { it.task!! }.mapValues { (_, l) -> l.sumOf { it.sessions } to l.sumOf { it.minutes } }
        (old.values.map { it.tasks } + now).summed()
    }

    fun add(s: FocusSession) = copy(sessions = sessions + (s.id to s), gone = gone - s.id, rev = rev + 1)

    fun delete(id: String, now: Long): FocusHistory {
        val s = sessions[id] ?: return this
        return copy(sessions = sessions - id, gone = gone + (id to maxOf(now, s.at + 1)), rev = rev + 1)
    }

    /** Undo of [delete]; newer than the deletion, so it wins on other tablets too. */
    fun restore(s: FocusSession, now: Long) = add(s.copy(at = maxOf(now, (gone[s.id] ?: 0) + 1)))

    /** Both tablets' sessions; of one that differs, the newer change. The same object if [remote] has nothing new. */
    fun merged(remote: FocusHistory): FocusHistory {
        val all = HashMap(sessions)
        for ((id, s) in remote.sessions) if ((all[id]?.at ?: Long.MIN_VALUE) < s.at) all[id] = s
        val dead = HashMap(gone)
        for ((id, at) in remote.gone) dead[id] = maxOf(at, dead[id] ?: 0)
        val back = dead.filter { (id, at) -> (all[id]?.at ?: Long.MIN_VALUE) > at }.keys
        dead -= back
        all -= dead.keys
        val next = FocusHistory(all, dead, remote.old + old, rev)
        return if (next == this) this else next.copy(rev = rev + 1)
    }

    /** The same content whatever the revision. */
    fun sameAs(o: FocusHistory) = sessions == o.sessions && gone == o.gone && old == o.old

    fun json(): JSONObject = JSONObject().put("version", 1)
        .put("sessions", JSONArray().apply { sessions.values.sortedWith(compareBy({ it.end }, { it.id })).forEach { put(it.json()) } })
        .put("gone", JSONObject().apply { gone.toSortedMap().forEach { (k, v) -> put(k, v) } })
        .put("old", JSONObject().apply { old.toSortedMap().forEach { (k, v) -> put(k, v.json()) } })

    companion object {
        fun from(o: JSONObject): FocusHistory {
            val list = o.optJSONArray("sessions")
            val sessions = (0 until (list?.length() ?: 0)).mapNotNull { i -> list!!.optJSONObject(i)?.let(FocusSession::from) }
            val gone = o.optJSONObject("gone")?.let { g -> g.keys().asSequence().associateWith { g.optLong(it) } }.orEmpty()
            val old = o.optJSONObject("old")?.let { g -> g.keys().asSequence().associateWith { FocusLog.from(g.optJSONObject(it)) } }.orEmpty()
            return FocusHistory(sessions.associateBy { it.id }, gone, old, o.optLong("rev"))
        }

        private fun List<Map<String, Pair<Int, Int>>>.summed(): Map<String, Pair<Int, Int>> {
            val out = HashMap<String, Pair<Int, Int>>()
            forEach { m -> m.forEach { (k, v) -> val t = out[k] ?: (0 to 0); out[k] = t.first + v.first to t.second + v.second } }
            return out
        }
    }
}
