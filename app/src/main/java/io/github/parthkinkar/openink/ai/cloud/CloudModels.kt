package io.github.parthkinkar.openink.ai.cloud

/** A cloud AI service the user can bring their own key for. */
enum class CloudProvider(
    val title: String,
    val company: String,
    /** Where the user gets a key. */
    val keyPage: String,
    /** Picked when the user hasn't chosen a model (if the key can use it). */
    val defaultModel: String,
) {
    CLAUDE("Claude", "Anthropic", "console.anthropic.com", "claude-opus-5-5"),
    GEMINI("Gemini", "Google", "aistudio.google.com", "gemini-3.7-flash"),
}

/** A model the user's key can use. */
data class CloudModel(val id: String, val name: String)

/** A cloud request failed; [message] is written for the user. */
class CloudAiException(message: String, cause: Throwable? = null) : Exception(message, cause)
