package io.github.parthkinkar.openink.storage

import io.github.parthkinkar.openink.model.Element
import io.github.parthkinkar.openink.model.ShapeElement
import io.github.parthkinkar.openink.model.ShapeKind
import io.github.parthkinkar.openink.model.TableCell
import io.github.parthkinkar.openink.model.TableElement
import io.github.parthkinkar.openink.model.TextElement

/**
 * The packs that come with the app. Made for Openink (GPL-3.0 like the rest of it) and drawn with its
 * own shapes, text and tables: there are no picture files, and what's inserted can be edited.
 */
object BuiltInElements {
    private const val ID = LibraryItem.BUILT_IN
    val packs = listOf(
        LibraryPack("${ID}callouts", "Callouts"), LibraryPack("${ID}arrows", "Arrows and badges"),
        LibraryPack("${ID}checkboxes", "Checkboxes"), LibraryPack("${ID}study", "Study labels"),
    )

    private class Entry(val item: LibraryItem, val elements: List<Element>)

    private const val INK = 0xFF1B1B1F.toInt()
    private const val BLUE = 0xFF2F5BD0.toInt(); private const val BLUE_SOFT = 0xFFDDE7FF.toInt()
    private const val GREEN = 0xFF1E7F4F.toInt(); private const val GREEN_SOFT = 0xFFD9F4E4.toInt()
    private const val AMBER = 0xFF9A6200.toInt(); private const val AMBER_SOFT = 0xFFFFEFC7.toInt()
    private const val RED = 0xFFB3261E.toInt(); private const val RED_SOFT = 0xFFFFE0DC.toInt()
    private const val VIOLET = 0xFF6A3FB5.toInt(); private const val VIOLET_SOFT = 0xFFECE2FF.toInt()

    /** Collects the objects of one item: boxes are left, top, width, height from its top-left corner. */
    private class Drawing(private val id: String) {
        val elements = ArrayList<Element>()
        private fun next() = "$id-${elements.size}"

        fun shape(kind: ShapeKind, x: Float, y: Float, w: Float, h: Float, line: Int = INK, fill: Int? = null, thick: Float = 1.6f, turn: Float = 0f, points: List<Float> = emptyList()) {
            elements += ShapeElement(next(), x + w / 2, y + h / 2, w, h, turn, kind, line, thick, fill, points = points)
        }

        fun text(text: String, x: Float, y: Float, w: Float, size: Float, color: Int = INK, bold: Boolean = false, align: String = "CENTER") {
            val h = size * 1.4f * text.lines().size
            elements += TextElement(next(), x + w / 2, y + h / 2, w, h, 0f, text, size, color, bold = bold, align = align)
        }

        fun table(x: Float, y: Float, w: Float, h: Float, rows: List<List<String>>) {
            val cols = rows.first().size
            elements += TableElement(
                next(), x + w / 2, y + h / 2, w, h, 0f, List(cols) { 1f / cols }, List(rows.size) { 1f / rows.size },
                rows.flatten().map { TableCell(it) }, fontSize = 11f,
            )
        }

        fun tick(x: Float, y: Float, size: Float, color: Int = GREEN) =
            shape(ShapeKind.POLYLINE, x, y, size, size * 0.75f, color, thick = 2.6f, points = listOf(-0.5f, 0.05f, -0.15f, 0.5f, 0.5f, -0.5f))
    }

    private fun entry(pack: String, key: String, name: String, tags: String, w: Float, h: Float, draw: Drawing.() -> Unit): Entry {
        val id = "$ID$pack-$key"
        return Entry(LibraryItem(id, LibraryKind.GROUP, name, "$ID$pack", LibraryIndex.tagsOf(tags), w, h), Drawing(id).apply(draw).elements)
    }

    /** A soft box with a round sign on the left, a heading, and room to write. */
    private fun note(key: String, name: String, tags: String, sign: String, line: Int, soft: Int) = entry("callouts", key, name, tags, 220f, 84f) {
        shape(ShapeKind.RECTANGLE, 1f, 1f, 218f, 82f, line, soft)
        shape(ShapeKind.ELLIPSE, 10f, 10f, 24f, 24f, line, 0xFFFFFFFF.toInt())
        text(sign, 10f, 12f, 24f, 14f, line, bold = true)
        text(name, 42f, 12f, 168f, 14f, line, bold = true, align = "LEFT")
    }

    private fun label(key: String, name: String, tags: String, line: Int, soft: Int) = entry("study", key, name, tags, 120f, 28f) {
        shape(ShapeKind.RECTANGLE, 1f, 1f, 118f, 26f, line, soft)
        text(name, 4f, 5f, 112f, 12.5f, line, bold = true)
    }

    private fun arrow(key: String, name: String, turn: Float) = entry("arrows", key, name, "arrow, direction, pointer", 72f, 72f) {
        shape(ShapeKind.BLOCK_ARROW, 4f, 16f, 64f, 40f, BLUE, BLUE_SOFT, turn = turn)
    }

    private fun number(n: Int) = entry("arrows", "number-$n", "Number $n", "badge, step, order, circle", 32f, 32f) {
        shape(ShapeKind.ELLIPSE, 1f, 1f, 30f, 30f, VIOLET, VIOLET_SOFT)
        text("$n", 1f, 5.5f, 30f, 15f, VIOLET, bold = true)
    }

    private val entries: List<Entry> by lazy {
        listOf(
            note("info", "Info", "callout, note, information", "i", BLUE, BLUE_SOFT),
            note("tip", "Tip", "callout, hint, idea, advice", "✓", GREEN, GREEN_SOFT),
            note("warning", "Warning", "callout, careful, caution", "!", AMBER, AMBER_SOFT),
            note("important", "Important", "callout, attention, remember", "!", RED, RED_SOFT),
            note("question", "Question", "callout, ask, unclear", "?", VIOLET, VIOLET_SOFT),
            entry("callouts", "speech", "Speech box", "callout, bubble, say, comment", 180f, 100f) { shape(ShapeKind.SPEECH_BOX, 2f, 2f, 176f, 96f, INK, 0xFFFFFFFF.toInt()) },
            entry("callouts", "thought", "Thought bubble", "callout, think, cloud, idea", 180f, 110f) { shape(ShapeKind.THOUGHT, 2f, 2f, 176f, 106f, INK, 0xFFFFFFFF.toInt()) },

            arrow("right", "Arrow right", 0f), arrow("down", "Arrow down", 90f), arrow("left", "Arrow left", 180f), arrow("up", "Arrow up", 270f),
            number(1), number(2), number(3), number(4), number(5),
            entry("arrows", "star", "Star badge", "badge, favourite, important, award", 44f, 44f) { shape(ShapeKind.STAR, 2f, 2f, 40f, 40f, AMBER, 0xFFFFD75E.toInt()) },
            entry("arrows", "heart", "Heart badge", "badge, love, like", 44f, 44f) { shape(ShapeKind.HEART, 3f, 4f, 38f, 36f, RED, 0xFFFF9C94.toInt()) },

            entry("checkboxes", "empty", "Checkbox", "task, to do, box, empty", 24f, 24f) { shape(ShapeKind.RECTANGLE, 2f, 2f, 20f, 20f) },
            entry("checkboxes", "done", "Checkbox, ticked", "task, done, tick, check", 28f, 26f) { shape(ShapeKind.RECTANGLE, 2f, 4f, 20f, 20f); tick(6f, 3f, 20f) },
            entry("checkboxes", "crossed", "Checkbox, crossed", "task, no, wrong, cancelled", 24f, 24f) {
                shape(ShapeKind.RECTANGLE, 2f, 2f, 20f, 20f)
                shape(ShapeKind.LINE, 4f, 11.5f, 16f, 1f, RED, thick = 2.4f, turn = 45f)
                shape(ShapeKind.LINE, 4f, 11.5f, 16f, 1f, RED, thick = 2.4f, turn = -45f)
            },
            entry("checkboxes", "list", "Checklist", "task, to do, list, lines", 200f, 100f) {
                for (i in 0..2) {
                    shape(ShapeKind.RECTANGLE, 2f, 6f + i * 34f, 20f, 20f)
                    shape(ShapeKind.LINE, 32f, 26f + i * 34f, 166f, 1f, 0xFF9AA0AC.toInt(), thick = 1f)
                }
            },

            label("definition", "Definition", "label, term, meaning", BLUE, BLUE_SOFT),
            label("example", "Example", "label, sample, case", GREEN, GREEN_SOFT),
            label("formula", "Formula", "label, equation, maths", VIOLET, VIOLET_SOFT),
            label("theorem", "Theorem", "label, proof, maths, law", VIOLET, VIOLET_SOFT),
            label("exam", "Exam", "label, test, learn, important", RED, RED_SOFT),
            label("review", "Review", "label, repeat, again, revise", AMBER, AMBER_SOFT),
            label("summary", "Summary", "label, key points, overview", GREEN, GREEN_SOFT),
            label("homework", "Homework", "label, exercise, to do", AMBER, AMBER_SOFT),
            entry("study", "vocabulary", "Vocabulary table", "table, words, language, terms", 260f, 112f) {
                table(1f, 1f, 258f, 110f, listOf(listOf("Term", "Meaning"), listOf("", ""), listOf("", ""), listOf("", "")))
            },
        )
    }

    val items: List<LibraryItem> by lazy { entries.map { it.item } }

    fun elements(id: String): List<Element>? = entries.firstOrNull { it.item.id == id }?.elements
}
