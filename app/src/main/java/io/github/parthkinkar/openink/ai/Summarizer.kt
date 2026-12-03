package io.github.parthkinkar.openink.ai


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
 * Summaries, written by the on-device model or a cloud model. The on-device model's memory holds
 * about 4,000 tokens (prompt and answer together), so long notes are summarised in parts first, and
 * the parts' points are then summarised together in the chosen style. Cloud models take the whole
 * note at once.
 */
object Summarizer {
    private const val PART_TOKENS = 350
    private const val FINAL_TOKENS = 700

    sealed interface Progress {
        /** Reading part [part] of [parts] of a long note. */
        data class Reading(val part: Int, val parts: Int) : Progress
        /** The final summary, as far as it's written. */
        data class Writing(val text: String) : Progress
    }

    /** [image]: a picture of the page, for models that read pictures (only used when the notes fit in one go). */
    suspend fun summarize(
        model: TextGenerator, notes: String, style: SummaryStyle, image: ByteArray? = null, onProgress: (Progress) -> Unit,
    ): String {
        val partChars = model.maxNotesChars
        var text = notes.trim()
        val whole = text.length <= partChars
        // Long notes: each part becomes a few points, until everything fits in one part.
        var round = 0
        while (text.length > partChars && round < 3) {
            val parts = split(text, partChars)
            val points = parts.mapIndexed { i, part ->
                onProgress(Progress.Reading(i + 1, parts.size))
                model.generate(prompt(part, PART_INSTRUCTION, false), PART_TOKENS) {}.let(::clean)
            }
            text = points.joinToString("\n")
            round++
        }
        onProgress(Progress.Writing(""))
        val picture = image.takeIf { whole && model.readsImages }
        val result = model.generate(prompt(text.take(partChars), style.instruction, picture != null), FINAL_TOKENS, picture) {
            onProgress(Progress.Writing(clean(it)))
        }
        return clean(result)
    }

    private const val PART_INSTRUCTION =
        "This is one part of longer notes. List its main points as short lines, each starting with \"- \". Keep names, numbers and definitions."

    private fun prompt(notes: String, instruction: String, picture: Boolean) =
        "You summarise a student's notes. The text was read from handwriting, typed text boxes and PDF pages, " +
            "so it can contain recognition mistakes and broken words: skip anything that makes no sense. " +
            (if (picture) "A picture of the page is attached: use it to read the handwriting and drawings correctly. " else "") +
            "Use only what the notes say, and write in the language of the notes.\n" +
            instruction + "\nWrite plain text: no Markdown, no headings with #, no **bold**.\n\n" +
            "Notes:\n\"\"\"\n" + notes + "\n\"\"\""

    /** Splits at line ends into parts of at most [partChars] characters. */
    private fun split(text: String, partChars: Int): List<String> {
        val parts = ArrayList<String>()
        val current = StringBuilder()
        for (line in text.lines()) {
            var rest = line
            while (rest.length > partChars) { // a single huge line (e.g. a PDF page without breaks)
                if (current.isNotEmpty()) { parts += current.toString(); current.clear() }
                parts += rest.take(partChars)
                rest = rest.drop(partChars)
            }
            if (current.length + rest.length + 1 > partChars && current.isNotEmpty()) {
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
