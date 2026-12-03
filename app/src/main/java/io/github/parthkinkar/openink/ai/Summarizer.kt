package io.github.parthkinkar.openink.ai

import io.github.parthkinkar.openink.ai.models.LlmSession

/** How a summary is written (chosen in the Summarize panel). */
enum class SummaryStyle(val label: String, val instruction: String) {
    KEY_POINTS(
        "Key points",
        "Write 3 to 8 key points, one per line, each line starting with \"- \".",
    ),
    SHORT(
        "Short",
        "Write one short paragraph of 3 to 5 sentences.",
    ),
    STUDY(
        "Study notes",
        "Write study notes in two parts. First the line \"Key terms\", then 3 to 8 lines, each a term from the notes, " +
            "a colon and its meaning in a few words (the format looks like \"- Inflation: a general rise in prices\"; that example " +
            "is not from the notes). Then the line \"Test yourself\", then 3 to 5 questions about the notes, one per line, each " +
            "starting with \"- \". Write only the questions, not their answers.",
    ),
}

/**
 * Summaries with an on-device model. The model's memory holds about 4,000 tokens (prompt and
 * answer together), so long notes are summarised in parts first, and the parts' points are then
 * summarised together in the chosen style.
 */
object Summarizer {
    /** About 2,000 tokens of notes per part (roughly 4 characters per token). */
    private const val PART_CHARS = 7000
    private const val PART_TOKENS = 350
    private const val FINAL_TOKENS = 700

    sealed interface Progress {
        /** Reading part [part] of [parts] of a long note. */
        data class Reading(val part: Int, val parts: Int) : Progress
        /** The final summary, as far as it's written. */
        data class Writing(val text: String) : Progress
    }

    suspend fun summarize(session: LlmSession, notes: String, style: SummaryStyle, onProgress: (Progress) -> Unit): String {
        var text = notes.trim()
        // Long notes: each part becomes a few points, until everything fits in one part.
        var round = 0
        while (text.length > PART_CHARS && round < 3) {
            val parts = split(text)
            val points = parts.mapIndexed { i, part ->
                onProgress(Progress.Reading(i + 1, parts.size))
                session.generate(prompt(part, PART_INSTRUCTION), PART_TOKENS) {}.let(::clean)
            }
            text = points.joinToString("\n")
            round++
        }
        onProgress(Progress.Writing(""))
        val result = session.generate(prompt(text.take(PART_CHARS), style.instruction), FINAL_TOKENS) { onProgress(Progress.Writing(clean(it))) }
        return clean(result)
    }

    private const val PART_INSTRUCTION =
        "This is one part of longer notes. List its main points as short lines, each starting with \"- \". Keep names, numbers and definitions."

    private fun prompt(notes: String, instruction: String) =
        "You summarise a student's notes. The text was read from handwriting, typed text boxes and PDF pages, " +
            "so it can contain recognition mistakes and broken words: skip anything that makes no sense. " +
            "Use only what the notes say, and write in the language of the notes.\n" +
            instruction + "\nWrite plain text: no Markdown, no headings with #, no **bold**.\n\n" +
            "Notes:\n\"\"\"\n" + notes + "\n\"\"\""

    /** Splits at line ends into parts of at most [PART_CHARS] characters. */
    private fun split(text: String): List<String> {
        val parts = ArrayList<String>()
        val current = StringBuilder()
        for (line in text.lines()) {
            var rest = line
            while (rest.length > PART_CHARS) { // a single huge line (e.g. a PDF page without breaks)
                if (current.isNotEmpty()) { parts += current.toString(); current.clear() }
                parts += rest.take(PART_CHARS)
                rest = rest.drop(PART_CHARS)
            }
            if (current.length + rest.length + 1 > PART_CHARS && current.isNotEmpty()) {
                parts += current.toString()
                current.clear()
            }
            current.append(rest).append('\n')
        }
        if (current.isNotBlank()) parts += current.toString()
        return parts
    }

    /** Removes Markdown the model may still use: bold, headings, "*" bullets. */
    fun clean(text: String): String = text.lines().joinToString("\n") { line ->
        line.replace("**", "").replace("__", "")
            .replace(Regex("^\\s*#+\\s*"), "")
            .replace(Regex("^(\\s*)[*•]\\s+"), "$1- ")
    }.trim()
}
