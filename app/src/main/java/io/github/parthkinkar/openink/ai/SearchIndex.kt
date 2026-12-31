package io.github.parthkinkar.openink.ai

import android.graphics.RectF
import io.github.parthkinkar.openink.storage.writeAtomically
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Where a line of searchable text came from. */
enum class TextSource { INK, TYPED, PDF }

/**
 * One searchable line: [text], other readings of it ([alternatives], handwriting only) and its box
 * in region coordinates. [hash] identifies the ink it was read from, so unchanged lines aren't read again.
 */
class SearchLine(val text: String, val alternatives: List<String>, val box: RectF, val hash: String = "")

/** The lines of one source in one region, and what they were made from ([signature]). */
class SourceLines(val signature: String, val lines: List<SearchLine>)

/** Region key (a page id, or [CANVAS_REGION]) → source → lines. */
typealias NotebookIndex = Map<String, Map<TextSource, SourceLines>>

/** The infinite canvas is indexed as a whole (writing crosses its tiles), in canvas coordinates. */
const val CANVAS_REGION = "canvas"

/** A place a search matched. [page] is 0-based; null on the canvas. */
class SearchHit(
    val notebookId: String,
    val regionKey: String,
    val page: Int?,
    val box: RectF,
    val line: String,
    val source: TextSource,
)

/**
 * The search index on disk: one small JSON file per notebook in `files/search/`. It's local only
 * (not part of the notebook, not synced) and can always be rebuilt from the notes.
 */
class SearchStore(private val dir: File) {

    private class Cached(val stamp: Long, val index: NotebookIndex)
    private val cache = ConcurrentHashMap<String, Cached>()

    private fun file(id: String) = File(dir, "$id.json")

    /** Changes whenever the notebook's index does (0 = none yet). */
    fun stamp(id: String): Long = file(id).lastModified()

    @Synchronized
    fun read(id: String): NotebookIndex {
        val file = file(id)
        if (!file.exists()) return emptyMap()
        val stamp = file.lastModified()
        cache[id]?.let { if (it.stamp == stamp) return it.index }
        val index = runCatching { parse(JSONObject(file.readText())) }.getOrDefault(emptyMap())
        cache[id] = Cached(stamp, index)
        return index
    }

    @Synchronized
    fun write(id: String, index: NotebookIndex) {
        dir.mkdirs()
        writeAtomically(file(id)) { it.write(toJson(index).toString().toByteArray()) }
        cache.remove(id)
    }

    /** A synced/imported replacement may reuse an existing notebook id. Do not keep its
     * previous recognized text on disk or in the in-memory cache. */
    @Synchronized
    fun invalidate(id: String) {
        val file = file(id)
        check(!file.exists() || file.delete()) { "Could not invalidate old search index" }
        cache.remove(id)
    }

    /** Drops the index of notebooks that no longer exist. */
    fun keepOnly(ids: Set<String>) {
        dir.listFiles()?.forEach { if (it.name.removeSuffix(".json") !in ids) it.delete() }
    }

    private fun toJson(index: NotebookIndex) = JSONObject().apply {
        for ((region, sources) in index) put(region, JSONObject().apply {
            for ((source, content) in sources) put(source.name, JSONObject()
                .put("sig", content.signature)
                .put("lines", JSONArray(content.lines.map { l ->
                    JSONObject().put("t", l.text).put("a", JSONArray(l.alternatives)).put("h", l.hash)
                        .put("r", JSONArray(listOf(l.box.left, l.box.top, l.box.right, l.box.bottom).map { it.toDouble() }))
                })))
        })
    }

    private fun parse(o: JSONObject): NotebookIndex = o.keys().asSequence().associateWith { region ->
        val sources = o.getJSONObject(region)
        TextSource.entries.mapNotNull { source ->
            val s = sources.optJSONObject(source.name) ?: return@mapNotNull null
            val lines = s.getJSONArray("lines")
            source to SourceLines(s.getString("sig"), List(lines.length()) { i ->
                val l = lines.getJSONObject(i)
                val a = l.getJSONArray("a")
                val r = l.getJSONArray("r")
                SearchLine(
                    l.getString("t"), List(a.length()) { a.getString(it) },
                    RectF(r.getDouble(0).toFloat(), r.getDouble(1).toFloat(), r.getDouble(2).toFloat(), r.getDouble(3).toFloat()),
                    l.optString("h"),
                )
            })
        }.toMap()
    }
}

/** Case and spacing don't matter when searching. */
fun normaliseQuery(text: String) = text.lowercase().trim().replace(Regex("\\s+"), " ")

/**
 * Matches [query] (normalised) against a line. Returns the box to highlight: the matched part of the
 * line, estimated from its position in the text, or the whole line if only another reading matched.
 */
fun matchBox(line: SearchLine, source: TextSource, query: String): RectF? {
    val text = normaliseQuery(line.text)
    val at = text.indexOf(query)
    if (at < 0) return if (line.alternatives.any { query in normaliseQuery(it) }) RectF(line.box) else null
    if (source == TextSource.TYPED || text.isEmpty()) return RectF(line.box) // a whole text box
    val perChar = line.box.width() / text.length
    return RectF(
        (line.box.left + (at - 0.5f) * perChar).coerceAtLeast(line.box.left), line.box.top,
        (line.box.left + (at + query.length + 0.5f) * perChar).coerceAtMost(line.box.right), line.box.bottom,
    )
}
