package io.github.parthkinkar.openink.tasks

/**
 * Checkbox lines in text boxes: a paragraph starting with "☐ " is an open item, "☑ " a ticked one
 * (drawn faded and struck through). Stored as plain text, so they survive copy, sync and export.
 */
object Checklist {
    const val OPEN = '☐'
    const val DONE = '☑'
    const val OPEN_PREFIX = "$OPEN "

    fun isItem(line: String) = line.startsWith(OPEN) || line.startsWith(DONE)

    /** Every line an item (adds "☐ " where missing), or, if they all are already, plain text again. */
    fun toggle(text: String): String {
        val lines = text.split('\n')
        val all = lines.filter { it.isNotBlank() }.let { it.isNotEmpty() && it.all(::isItem) }
        return if (all) lines.joinToString("\n") { if (isItem(it)) it.drop(1).removePrefix(" ") else it }
        else lines.joinToString("\n") { if (isItem(it) || (it.isBlank() && lines.size > 1)) it else OPEN_PREFIX + it }
    }

    /** Ticks or unticks the item whose paragraph starts at [start]; null if it isn't one. */
    fun flipAt(text: String, start: Int): String? = when (text.getOrNull(start)) {
        OPEN -> text.substring(0, start) + DONE + text.substring(start + 1)
        DONE -> text.substring(0, start) + OPEN + text.substring(start + 1)
        else -> null
    }

    /**
     * Typing Enter at the end of an item starts the next item; Enter on an empty item ends the list.
     * Returns the new text and cursor, or null to keep the edit as typed.
     */
    fun continueOnEnter(old: String, new: String, cursor: Int): Pair<String, Int>? {
        if (new.length != old.length + 1 || cursor < 1 || new.getOrNull(cursor - 1) != '\n') return null
        val lineStart = new.lastIndexOf('\n', cursor - 2) + 1
        val line = new.substring(lineStart, cursor - 1)
        if (!isItem(line)) return null
        return if (line.drop(1).isBlank()) {
            // An empty item + Enter: leave the list (drop the empty box and the new line).
            new.substring(0, lineStart) + new.substring(cursor) to lineStart
        } else {
            new.substring(0, cursor) + OPEN_PREFIX + new.substring(cursor) to cursor + OPEN_PREFIX.length
        }
    }

    /** Character ranges of ticked items' text (after "☑ "), for drawing them faded. */
    fun doneRanges(text: String): List<IntRange> {
        if (text.indexOf(DONE) < 0) return emptyList()
        val out = mutableListOf<IntRange>()
        var start = 0
        while (start <= text.length) {
            val end = text.indexOf('\n', start).let { if (it < 0) text.length else it }
            if (text.getOrNull(start) == DONE && end > start + 1) out += (start + 1) until end
            start = end + 1
        }
        return out
    }
}
