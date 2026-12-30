package io.github.parthkinkar.openink.audio

import org.json.JSONArray
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.util.Locale

/** One audio recording of a notebook. Its sound is `recordings/<id>.m4a` in the notebook's folder. */
data class Recording(
    val id: String, val name: String, val createdAt: Long, val durationMs: Long,
    /** By time. Older app versions drop them when they save the list. */
    val bookmarks: List<Bookmark> = emptyList(),
) {
    val fileName get() = "$id.m4a"
}

/** A moment of a recording worth finding again. No two of one recording have the same [ms]. */
data class Bookmark(val ms: Long, val name: String)

/** The rules of a recording's bookmarks (pure, unit-tested). */
object Bookmarks {
    /** A second tap this soon after a bookmark (or just before it) adds none. */
    const val APART_MS = 1000L

    /** [list] with a bookmark at [ms], named "Bookmark 3" when 1 and 2 are in use; [list] itself if there is one. */
    fun add(list: List<Bookmark>, ms: Long): List<Bookmark> {
        if (list.any { kotlin.math.abs(it.ms - ms) < APART_MS }) return list
        val highest = list.mapNotNull { NAME.matchEntire(it.name)?.groupValues?.get(1)?.toIntOrNull() }.maxOrNull() ?: 0
        return (list + Bookmark(ms, "Bookmark ${highest + 1}")).sortedBy { it.ms }
    }

    fun rename(list: List<Bookmark>, ms: Long, name: String) = list.map { if (it.ms == ms) it.copy(name = name.take(120)) else it }
    fun delete(list: List<Bookmark>, ms: Long) = list.filter { it.ms != ms }

    fun write(list: List<Bookmark>) = JSONArray(list.map { JSONObject().put("ms", it.ms).put("name", it.name) })

    fun parse(a: JSONArray?): List<Bookmark> = (0 until (a?.length() ?: 0)).mapNotNull { a!!.optJSONObject(it) }
        .map { Bookmark(it.optLong("ms").coerceAtLeast(0), it.optString("name").ifBlank { "Bookmark" }) }
        .distinctBy { it.ms }.sortedBy { it.ms }

    private val NAME = Regex("Bookmark (\\d{1,6})")
}

/** A notebook's list of recordings, `recordings.json` in its folder (part of the notebook when it syncs). */
object RecordingIndex {
    fun parse(text: String): List<Recording> {
        val a = JSONObject(text).optJSONArray("recordings") ?: return emptyList()
        return (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            // The id becomes a file name: only what we write ourselves is accepted.
            val id = o.optString("id").takeIf { ID.matches(it) } ?: return@mapNotNull null
            Recording(id, o.optString("name").ifBlank { "Recording" }, o.optLong("createdAt"), o.optLong("durationMs"), Bookmarks.parse(o.optJSONArray("bookmarks")))
        }
    }

    fun write(list: List<Recording>): String = JSONObject().put("recordings", JSONArray(list.map {
        JSONObject().put("id", it.id).put("name", it.name).put("createdAt", it.createdAt).put("durationMs", it.durationMs)
            .apply { if (it.bookmarks.isNotEmpty()) put("bookmarks", Bookmarks.write(it.bookmarks)) }
    })).toString()

    /** "Recording 3" when 1 and 2 exist (or existed: the highest number in use counts). */
    fun nextName(list: List<Recording>): String {
        val highest = list.mapNotNull { NAME.matchEntire(it.name)?.groupValues?.get(1)?.toIntOrNull() }.maxOrNull() ?: 0
        return "Recording ${highest + 1}"
    }

    private val ID = Regex("[A-Za-z0-9-]{1,64}")
    private val NAME = Regex("Recording (\\d{1,6})")
}

/** When a stroke was written: [ms] into recording [recording]. */
data class InkMark(val recording: String, val ms: Long)

/**
 * The optional end of an `.ink` file: which strokes were written during a recording, and when. Older
 * app versions stop reading after the last stroke, so they open these files (and drop the marks when
 * they save the page).
 *
 * ```
 * int  magic "RECT"
 * int  number of recordings, then each one's id (UTF)
 * int  number of marks, then each: int stroke index, int recording index, long milliseconds
 * ```
 */
object InkMarkBlock {
    private const val MAGIC = 0x52454354 // "RECT"

    fun write(out: DataOutputStream, marks: List<InkMark?>) {
        if (marks.all { it == null }) return
        val ids = marks.mapNotNull { it?.recording }.distinct()
        out.writeInt(MAGIC)
        out.writeInt(ids.size)
        ids.forEach(out::writeUTF)
        out.writeInt(marks.count { it != null })
        marks.forEachIndexed { i, m ->
            if (m == null) return@forEachIndexed
            out.writeInt(i)
            out.writeInt(ids.indexOf(m.recording))
            out.writeLong(m.ms)
        }
    }

    /** The marks by stroke index; empty for files without them ([data] must support mark/reset). A damaged block never costs the ink. */
    fun read(data: DataInputStream): Map<Int, InkMark> = try {
        data.mark(4)
        // Something else follows the ink (InkDateBlock): left for its own reader.
        if (data.readInt() != MAGIC) { data.reset(); emptyMap() } else {
            val ids = List(data.readInt().also { require(it in 0..100_000) }) { data.readUTF() }
            val n = data.readInt()
            val out = HashMap<Int, InkMark>()
            repeat(n) {
                val stroke = data.readInt()
                val id = ids.getOrNull(data.readInt())
                val ms = data.readLong()
                if (id != null) out[stroke] = InkMark(id, ms)
            }
            out
        }
    } catch (_: EOFException) {
        emptyMap()
    } catch (_: java.io.IOException) {
        emptyMap()
    } catch (_: IllegalArgumentException) {
        emptyMap()
    }
}

/**
 * An optional part of an `.ink` file, after [InkMarkBlock]: when each highlighter stroke was
 * drawn. Older app versions don't read this far.
 *
 * ```
 * int  magic "DATE"
 * int  number of dates, then each: int stroke index, long clock time in milliseconds
 * ```
 */
object InkDateBlock {
    private const val MAGIC = 0x44415445 // "DATE"

    /** [dates] by stroke index, 0 = none. */
    fun write(out: DataOutputStream, dates: List<Long>) {
        val n = dates.count { it != 0L }
        if (n == 0) return
        out.writeInt(MAGIC)
        out.writeInt(n)
        dates.forEachIndexed { i, at -> if (at != 0L) { out.writeInt(i); out.writeLong(at) } }
    }

    /** The dates by stroke index; empty for files without them ([data] must support mark/reset). */
    fun read(data: DataInputStream): Map<Int, Long> = try {
        data.mark(4)
        // Something else follows (InkCellBlock): left for its own reader.
        if (data.readInt() != MAGIC) { data.reset(); emptyMap() }
        else HashMap<Int, Long>().also { out -> repeat(data.readInt()) { out[data.readInt()] = data.readLong() } }
    } catch (_: java.io.IOException) {
        emptyMap()
    }
}

/** The rules of playing a recording along with the writing (pure, unit-tested). */
object InkPlayback {
    /** A tap on a word starts this long before it was written: people write after they hear. */
    const val LEAD_MS = 3000L
    const val SKIP_MS = 10_000L
    /** Writing still to come is drawn this strongly, and grows to full over [FADE_MS] at its moment. */
    const val PALE = 0.2f
    const val FADE_MS = 450L
    private const val FADE_STEPS = 6
    /** Strokes this close in time and space belong to the word that was tapped. */
    private const val WORD_MS = 2000L

    val SPEEDS = listOf(0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)

    fun startFor(ms: Long) = (ms - LEAD_MS).coerceAtLeast(0)

    /**
     * The moment whose writing is shown at [position]. At the end that's everything: writing done in
     * a pause before Stop belongs to the last moment, which the player never quite reaches.
     */
    fun shown(position: Long, duration: Long) = if (position >= duration - END_MS) Long.MAX_VALUE / 2 else position
    private const val END_MS = 250L

    /** How strongly a stroke written at [ms] is drawn while the sound is at [position]. */
    fun alpha(ms: Long, position: Long): Float {
        val since = position - ms
        if (since < 0) return PALE
        if (since >= FADE_MS) return 1f
        val step = (since * FADE_STEPS / FADE_MS).toFloat() / FADE_STEPS
        return PALE + (1f - PALE) * step
    }

    /** Whether moving from [from] to [to] changes how anything written at [times] (sorted) looks. */
    fun changes(times: LongArray, from: Long, to: Long): Boolean {
        if (from == to) return false
        val i = countUpTo(times, minOf(from, to) - FADE_MS - 1)
        return i < times.size && times[i] <= maxOf(from, to)
    }

    /** How many of [times] (sorted) are at or before [position]. */
    fun countUpTo(times: LongArray, position: Long): Int {
        var lo = 0
        var hi = times.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (times[mid] <= position) lo = mid + 1 else hi = mid
        }
        return lo
    }

    /** A stroke's box and moment, all of one region. */
    class Piece(val ms: Long, val left: Float, val top: Float, val right: Float, val bottom: Float)

    /**
     * The moment the word around [tapped] was begun: goes back over strokes just before it in time
     * and right beside it. [pieces] sorted by time.
     */
    fun wordStart(pieces: List<Piece>, tapped: Int): Long {
        var at = tapped
        var left = pieces[tapped].left
        var right = pieces[tapped].right
        var top = pieces[tapped].top
        var bottom = pieces[tapped].bottom
        while (at > 0) {
            val p = pieces[at - 1]
            if (pieces[at].ms - p.ms > WORD_MS) break
            val reach = 0.35f * maxOf(bottom - top, p.bottom - p.top)
            val beside = p.left <= right + reach && p.right >= left - reach && p.top <= bottom + reach && p.bottom >= top - reach
            if (!beside) break
            left = minOf(left, p.left); right = maxOf(right, p.right)
            top = minOf(top, p.top); bottom = maxOf(bottom, p.bottom)
            at--
        }
        return pieces[at].ms
    }

    /** "4:05", "1:02:09". */
    fun clock(ms: Long): String {
        val s = ms.coerceAtLeast(0) / 1000
        return if (s >= 3600) String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
        else String.format(Locale.US, "%d:%02d", s / 60, s % 60)
    }
}
