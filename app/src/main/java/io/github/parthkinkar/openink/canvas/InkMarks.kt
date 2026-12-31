package io.github.parthkinkar.openink.canvas

import androidx.ink.brush.InputToolType
import androidx.ink.strokes.Stroke
import io.github.parthkinkar.openink.audio.InkMark
import io.github.parthkinkar.openink.model.NOTES_LAYER_ID
import io.github.parthkinkar.openink.model.isLayerId
import java.util.WeakHashMap

/**
 * Which strokes were written during an audio recording, and when. Ink's strokes can't carry extra
 * data, so it's kept beside them (by identity, gone with the stroke) and saved in the `.ink` file.
 * Code that rebuilds a stroke (move, recolour, erase…) passes the mark on with [carry].
 */
object InkMarks {
    private val marks = WeakHashMap<Stroke, InkMark>()

    fun of(stroke: Stroke): InkMark? = synchronized(marks) { marks[stroke] }

    fun set(stroke: Stroke, mark: InkMark?) {
        if (mark != null) synchronized(marks) { marks[stroke] = mark }
    }

    /** For a stroke that leaves its notebook for good. */
    fun forgetRecording(stroke: Stroke) { synchronized(marks) { marks.remove(stroke) } }

    private val dates = WeakHashMap<Stroke, Long>()

    /** When a highlighter stroke or an [underline][isUnderline] was drawn (clock time in milliseconds); 0 = unknown, also for writing. */
    fun dateOf(stroke: Stroke): Long = synchronized(dates) { dates[stroke] } ?: 0L

    /** A line the text bar drew under selected words: the only pen ink that has a date. */
    fun isUnderline(stroke: Stroke): Boolean = dateOf(stroke) != 0L && !InkOrder.isHighlighter(stroke)

    /** A line the text bar drew under or through words, not writing: only two points, and no pen or finger drew them. */
    fun isTextLine(stroke: Stroke): Boolean =
        stroke.inputs.size == 2 && stroke.inputs[0].toolType == InputToolType.MOUSE && !InkOrder.isHighlighter(stroke)

    fun setDate(stroke: Stroke, at: Long) {
        if (at != 0L) synchronized(dates) { dates[stroke] = at }
    }

    private val cells = WeakHashMap<Stroke, CellAnchor>()

    /** The table cell the stroke belongs to, if any. */
    fun cellOf(stroke: Stroke): CellAnchor? = synchronized(cells) { cells[stroke] }

    /** For a stroke not on the page yet: undo keeps strokes, not this. */
    fun setCell(stroke: Stroke, cell: CellAnchor?) {
        synchronized(cells) { if (cell != null) cells[stroke] = cell else cells.remove(stroke) }
    }

    private val links = WeakHashMap<Stroke, String>()

    /** The id of the link badge the stroke belongs to, if any (see [LinkRegions]). */
    fun linkOf(stroke: Stroke): String? = synchronized(links) { links[stroke] }

    /** For a stroke not on the page yet, like [setCell]. */
    fun setLink(stroke: Stroke, badgeId: String?) {
        synchronized(links) { if (badgeId != null) links[stroke] = badgeId else links.remove(stroke) }
    }

    private val layers = WeakHashMap<Stroke, String>()

    /** Only a non-default layer is stored beside the stroke. */
    fun layerOf(stroke: Stroke): String = synchronized(layers) { layers[stroke] } ?: NOTES_LAYER_ID

    /** Set only on a new or detached stroke: history keeps the original stroke instance. */
    fun setLayer(stroke: Stroke, id: String?) {
        synchronized(layers) {
            if (id != null && id != NOTES_LAYER_ID && isLayerId(id)) layers[stroke] = id
            else layers.remove(stroke)
        }
    }

    private val locks = WeakHashMap<Stroke, Boolean>()
    /** Most notebooks have none: then nothing is looked up. */
    @Volatile private var anyLocks = false

    /** The stroke stays as it is until it's unlocked, like a locked object. */
    fun isLocked(stroke: Stroke): Boolean = anyLocks && synchronized(locks) { stroke in locks }

    /** For a stroke not on the page yet, like [setLink]. */
    fun setLocked(stroke: Stroke, on: Boolean) {
        if (on) { synchronized(locks) { locks[stroke] = true }; anyLocks = true } else if (anyLocks) synchronized(locks) { locks.remove(stroke) }
    }

    /** [to] is [from] in another form: it keeps its moment, date, table cell, link, layer and lock. Returns [to]. */
    fun carry(from: Stroke, to: Stroke): Stroke = to.also {
        set(it, of(from))
        setDate(it, dateOf(from))
        setCell(it, cellOf(from))
        setLink(it, linkOf(from))
        setLayer(it, layerOf(from))
        setLocked(it, isLocked(from))
    }

    /** The same writing as a stroke of its own (strokes are told apart by identity). */
    fun copyOf(stroke: Stroke): Stroke = carry(stroke, Stroke(stroke.brush, stroke.inputs))
}
