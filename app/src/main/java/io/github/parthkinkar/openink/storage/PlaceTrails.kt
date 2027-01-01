package io.github.parthkinkar.openink.storage

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * A place someone was at: in notebook [notebookId], on page [pageId] (null on a canvas), number
 * [page] then (0-based). [view] is null for a place in another notebook, which opens where it was left.
 */
data class Stop(val notebookId: String, val pageId: String?, val page: Int?, val view: ViewStates.ViewState?)

/** The places to go back and forward to from one notebook, the next one last in each list. Pure. */
data class Trail(val back: List<Stop> = emptyList(), val forward: List<Stop> = emptyList()) {
    val isEmpty get() = back.isEmpty() && forward.isEmpty()

    /**
     * After a jump away from [from]. [passing]: it's left soon after the last jump, so it was only
     * passed by; the place before it stays the one to go back to. [near]: whether the jump ended close to a place.
     * A short jump leaves no way back unless it must ([always], such as a link).
     */
    fun jumped(from: Stop, passing: Boolean, always: Boolean, near: (Stop) -> Boolean): Trail = when {
        passing && back.isNotEmpty() -> if (near(back.last())) copy(back = back.dropLast(1)) else this
        !always && near(from) -> this
        else -> Trail((back + from).takeLast(MOST))
    }

    fun goneBack(here: Stop) = Trail(back.dropLast(1), (forward + here).takeLast(MOST))
    fun goneForward(here: Stop) = Trail((back + here).takeLast(MOST), forward.dropLast(1))

    fun only(keep: (Stop) -> Boolean) = Trail(back.filter(keep), forward.filter(keep))

    /** Map both directions by the actual viewport anchor, not the page at the centre of the
     * screen. Stable page ids are retained; stops in other notebooks are unchanged. */
    fun shiftPage(notebookId: String, pageId: String, dx: Float, dy: Float): Trail {
        fun shift(s: Stop): Stop {
            if (s.notebookId != notebookId) return s
            val view = s.view ?: return s
            return s.copy(view = view.shiftPage(pageId, dx, dy))
        }
        return copy(back = back.map(::shift), forward = forward.map(::shift))
    }

    /** What was read from the file, with what happened since ([now]) after it. */
    fun then(now: Trail) = if (now.isEmpty) this else Trail((back + now.back).takeLast(MOST), now.forward)

    companion object {
        const val MOST = 30
        /** Someone who is at a place for this long has stayed there. */
        const val STAY_MS = 5000L
        /** Jumps over fewer pages than this are like turning the page. */
        const val FAR = 3
    }
}

/**
 * The [Trail]s of notebooks between uses, on this tablet only (`files/place_trails.json`, never
 * synced, like [ViewStates]). Call it on [DiskDispatcher].
 */
class PlaceTrails(private val file: File) {
    private var cache: MutableMap<String, Trail>? = null

    fun get(notebookId: String): Trail = all()[notebookId] ?: Trail()

    /** Only the places in the notebook itself are kept. */
    fun put(notebookId: String, trail: Trail) {
        val own = trail.only { it.notebookId == notebookId }
        if (own == get(notebookId)) return
        if (own.isEmpty) all().remove(notebookId) else all()[notebookId] = own
        write()
    }

    /** Updates the local saved trail (whose own stops alone are persisted). On DiskDispatcher. */
    fun shiftPage(notebookId: String, pageId: String, dx: Float, dy: Float) =
        put(notebookId, get(notebookId).shiftPage(notebookId, pageId, dx, dy))

    fun remove(notebookIds: Collection<String>) {
        if (notebookIds.count { all().remove(it) != null } > 0) write()
    }

    private fun all() = cache ?: read().also { cache = it }

    private fun read(): MutableMap<String, Trail> {
        val map = mutableMapOf<String, Trail>()
        if (file.exists()) runCatching {
            val json = JSONObject(file.readText())
            for (id in json.keys()) {
                val o = json.getJSONObject(id)
                map[id] = Trail(stops(id, o.optJSONArray("back")), stops(id, o.optJSONArray("forward")))
            }
        }
        return map
    }

    private fun stops(notebookId: String, a: JSONArray?) = (0 until (a?.length() ?: 0)).map { i ->
        val o = a!!.getJSONObject(i)
        val region = o.optString("region").takeIf { it.isNotEmpty() }
        Stop(
            notebookId, o.optString("page").takeIf { it.isNotEmpty() }, if (o.has("number")) o.getInt("number") else null,
            ViewStates.ViewState(region, o.optDouble("x", 0.0).toFloat(), o.optDouble("y", 0.0).toFloat(), o.optDouble("zoom", 1.0).toFloat()),
        )
    }

    private fun json(stops: List<Stop>) = JSONArray().apply {
        for (s in stops) s.view?.let { v ->
            put(JSONObject().apply {
                s.pageId?.let { put("page", it) }
                s.page?.let { put("number", it) }
                v.regionKey?.let { put("region", it) }
                put("x", v.x.toDouble()); put("y", v.y.toDouble()); put("zoom", v.zoom.toDouble())
            })
        }
    }

    private fun write() {
        val json = JSONObject()
        for ((id, t) in all()) json.put(id, JSONObject().put("back", json(t.back)).put("forward", json(t.forward)))
        runCatching { writeAtomically(file) { it.write(json.toString().toByteArray()) } }
    }
}
