package io.github.parthkinkar.openink.ai

/**
 * Something that writes text from a prompt: the on-device model ([io.github.parthkinkar.openink.ai.models.LlmSession])
 * or a cloud model with the user's own key ([io.github.parthkinkar.openink.ai.cloud.CloudGenerator]).
 */
interface TextGenerator {
    /** Shown under the result, e.g. "Qwen3 1.7B, on this tablet". */
    val label: String

    /** How many characters of notes one prompt may hold; longer notes are summarised in parts. */
    val maxNotesChars: Int

    /** Whether [generate] looks at [image]s (of the on-device models, only some do). */
    val readsImages: Boolean

    /**
     * Answers [prompt]; [onText] gets the whole answer so far each time a piece arrives.
     * [image] is a JPEG of the page, sent along when [readsImages].
     */
    suspend fun generate(prompt: String, maxOutputTokens: Int, image: ByteArray? = null, onText: (String) -> Unit): String
}
