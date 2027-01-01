package io.github.parthkinkar.openink.storage

import org.json.JSONObject
import java.io.File

/**
 * Where each notebook was left: scroll position, zoom, "Lock zoom" and whether the slim Pages bar
 * was open. Kept on this tablet only
 * (`files/view_states.json`, outside the library folder, so Drive sync never sees it): another
 * screen size would want a different position anyway.
 *
 * Every call reads or writes the file, so call it on [DiskDispatcher].
 */
class ViewStates(private val file: File) {

    /**
     * The view of one notebook. [regionKey] is the page at the top of the screen (pages; null on the
     * canvas), [x]/[y] the document point at the top-left of the free area, relative to that page's
     * corner (canvas: canvas coordinates), and [zoom] the zoom relative to the default (1 = 100%).
     */
    data class ViewState(
        val regionKey: String?,
        val x: Float,
        val y: Float,
        val zoom: Float,
        val zoomLocked: Boolean = false,
        /** The Pages bar preference, not transient visibility when the current pane is too narrow. */
        val pagesRailOpen: Boolean = false,
    )

    private var cache: MutableMap<String, ViewState>? = null

    fun get(notebookId: String): ViewState? = all()[notebookId]

    fun put(notebookId: String, state: ViewState) {
        val map = all()
        if (map[notebookId] == state) return
        map[notebookId] = state
        write(map)
    }

    /** Updates only the remembered view anchored to this page. On DiskDispatcher. */
    fun shiftPage(notebookId: String, pageId: String, dx: Float, dy: Float) {
        get(notebookId)?.let { put(notebookId, it.shiftPage(pageId, dx, dy)) }
    }

    fun remove(notebookIds: Collection<String>) {
        val map = all()
        if (notebookIds.none { it in map }) return
        notebookIds.forEach { map.remove(it) }
        write(map)
    }

    private fun all(): MutableMap<String, ViewState> = cache ?: read().also { cache = it }

    private fun read(): MutableMap<String, ViewState> {
        val map = mutableMapOf<String, ViewState>()
        if (!file.exists()) return map
        runCatching {
            val json = JSONObject(file.readText())
            for (id in json.keys()) {
                val o = json.getJSONObject(id)
                map[id] = ViewState(
                    regionKey = o.optString("region").takeIf { it.isNotEmpty() },
                    x = o.optDouble("x", 0.0).toFloat(),
                    y = o.optDouble("y", 0.0).toFloat(),
                    zoom = o.optDouble("zoom", 1.0).toFloat(),
                    zoomLocked = o.optBoolean("zoomLocked", false),
                    pagesRailOpen = o.optBoolean("pagesRailOpen", false),
                )
            }
        }
        return map
    }

    private fun write(map: Map<String, ViewState>) {
        val json = JSONObject()
        for ((id, s) in map) {
            json.put(id, JSONObject().apply {
                s.regionKey?.let { put("region", it) }
                put("x", s.x.toDouble())
                put("y", s.y.toDouble())
                put("zoom", s.zoom.toDouble())
                if (s.zoomLocked) put("zoomLocked", true)
                if (s.pagesRailOpen) put("pagesRailOpen", true)
            })
        }
        runCatching { writeAtomically(file) { it.write(json.toString().toByteArray()) } }
    }
}

/** The region at the screen's top-left anchors a saved view, which can differ from the page
 * in the middle of the screen. Relative zoom and the local UI preferences are unchanged. */
fun ViewStates.ViewState.shiftPage(pageId: String, dx: Float, dy: Float): ViewStates.ViewState {
    require(dx.isFinite() && dy.isFinite())
    if (regionKey != pageId || dx == 0f && dy == 0f) return this
    val nextX = x + dx
    val nextY = y + dy
    // Historical local view files are best-effort; malformed coordinates must not prevent the edit.
    if (!nextX.isFinite() || !nextY.isFinite()) return this
    return copy(x = nextX, y = nextY)
}
