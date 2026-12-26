package io.github.parthkinkar.openink.canvas

import androidx.ink.strokes.Stroke
import io.github.parthkinkar.openink.audio.InkMark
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

    /** [to] is [from] in another form: it keeps its moment. Returns [to]. */
    fun carry(from: Stroke, to: Stroke): Stroke = to.also { set(it, of(from)) }
}
