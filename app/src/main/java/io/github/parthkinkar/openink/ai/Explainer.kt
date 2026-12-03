package io.github.parthkinkar.openink.ai

/**
 * Explains selected text from the notes, with the rest of its page as context. Written by the
 * on-device model or a cloud model.
 */
object Explainer {
    private const val ANSWER_TOKENS = 600

    /**
     * [selected]: the text to explain. [page]: the text of its page (or canvas), for context; it's
     * cut down around the selection to fit the model. [image]: a picture of the page, for models
     * that read pictures.
     */
    suspend fun explain(model: TextGenerator, selected: String, page: String, image: ByteArray?, onText: (String) -> Unit): String {
        val picture = image.takeIf { model.readsImages }
        val room = (model.maxNotesChars - selected.length).coerceAtLeast(0)
        val context = around(page.trim(), selected, room)
        val prompt = buildString {
            append("You help a student understand their own notes. The text was read from handwriting, typed text boxes and PDF pages, ")
            append("so it can contain recognition mistakes: read past obvious ones. ")
            if (picture != null) append("A picture of the page is attached: use it to read the handwriting, formulas and drawings correctly. ")
            append("Explain the selected text in simple words: what it means, and how it fits with the rest of the page. ")
            append("If it's a term, define it; if it's a formula or a step, say what each part means and give a short example. ")
            append("You may use general knowledge, but don't invent things about the notes. ")
            append("Write 1 to 3 short paragraphs, in the language of the notes. Plain text: no Markdown, no headings with #, no **bold**.\n\n")
            if (context.isNotBlank() && context != selected.trim()) {
                append("The page it's on (for context):\n\"\"\"\n").append(context).append("\n\"\"\"\n\n")
            }
            append("Selected text to explain:\n\"\"\"\n").append(selected.trim()).append("\n\"\"\"")
        }
        val result = model.generate(prompt, ANSWER_TOKENS, picture) { onText(Summarizer.clean(it)) }
        return Summarizer.clean(result)
    }

    /** At most [room] characters of [page], centred on where [selected] appears in it. */
    private fun around(page: String, selected: String, room: Int): String {
        if (page.length <= room) return page
        if (room == 0) return ""
        val at = page.indexOf(selected.trim().take(40)).takeIf { it >= 0 } ?: 0
        val start = (at + selected.length / 2 - room / 2).coerceIn(0, page.length - room)
        return (if (start > 0) "…" else "") + page.substring(start, start + room) + (if (start + room < page.length) "…" else "")
    }
}
