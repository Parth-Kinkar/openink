package io.github.parthkinkar.openink.ai.cloud

import android.content.Context
import io.github.parthkinkar.openink.ai.TextGenerator
import io.github.parthkinkar.openink.settings.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

data class CloudState(
    /** Providers with a saved key. */
    val keys: Set<CloudProvider> = emptySet(),
    /** Models each key can use, as last fetched (empty until fetched). */
    val models: Map<CloudProvider, List<CloudModel>> = emptyMap(),
)

/**
 * Optional cloud AI with the user's own key (Claude or Gemini). Nothing is sent anywhere unless the
 * user has saved a key and picks that provider in the Summarize panel. Keys stay on this tablet
 * (encrypted, see [ApiKeyStore]).
 */
class CloudAi(context: Context, private val settings: SettingsRepository) {
    private val keys = ApiKeyStore(context)
    private val _state = MutableStateFlow(CloudState(keys = keys.providers()))
    val state: StateFlow<CloudState> = _state.asStateFlow()

    /** Checks [key] by listing its models; saves it only if that works. */
    suspend fun saveKey(provider: CloudProvider, key: String) {
        val trimmed = key.trim()
        val models = fetch(provider, trimmed)
        if (models.isEmpty()) throw CloudAiException("This key works, but it can't use any ${provider.title} model.")
        withContext(Dispatchers.IO) { keys.set(provider, trimmed) }
        _state.update { it.copy(keys = it.keys + provider, models = it.models + (provider to models)) }
        // Keep the chosen model if this key has it; otherwise the default.
        if (models.none { it.id == chosenModel(provider) }) settings.setCloudModel(provider, pickDefault(provider, models))
    }

    suspend fun removeKey(provider: CloudProvider) {
        withContext(Dispatchers.IO) { keys.remove(provider) }
        _state.update { it.copy(keys = it.keys - provider, models = it.models - provider) }
        if (settings.state.value.aiEngine == provider.name) settings.setAiEngine(LOCAL)
    }

    /** Fetches the model list again (the AI models page does this when it opens). */
    suspend fun refreshModels(provider: CloudProvider) {
        val key = withContext(Dispatchers.IO) { keys.get(provider) } ?: return
        val models = runCatching { fetch(provider, key) }.getOrNull() ?: return
        _state.update { it.copy(models = it.models + (provider to models)) }
    }

    fun chosenModel(provider: CloudProvider): String =
        settings.state.value.cloudModel(provider).ifEmpty { provider.defaultModel }

    /** A generator for [provider] with its chosen model; null without a key. */
    suspend fun generator(provider: CloudProvider): TextGenerator? {
        val key = withContext(Dispatchers.IO) { keys.get(provider) } ?: return null
        return CloudGenerator(provider, chosenModel(provider), key)
    }

    private suspend fun fetch(provider: CloudProvider, key: String): List<CloudModel> = when (provider) {
        CloudProvider.CLAUDE -> ClaudeClient(key).models()
        CloudProvider.GEMINI -> GeminiClient(key).models()
    }

    /** The provider's default if the key has it, else a sensible pick from the list. */
    private fun pickDefault(provider: CloudProvider, models: List<CloudModel>): String {
        models.firstOrNull { it.id == provider.defaultModel }?.let { return it.id }
        return when (provider) {
            CloudProvider.CLAUDE -> (models.firstOrNull { "opus" in it.id } ?: models.first()).id
            // Gemini lists oldest first: the newest stable Flash model (not a preview, not Lite).
            CloudProvider.GEMINI -> (models.lastOrNull { "flash" in it.id && "lite" !in it.id && "preview" !in it.id && "exp" !in it.id } ?: models.last()).id
        }
    }

    companion object {
        /** [io.github.parthkinkar.openink.settings.AppSettings.aiEngine] for the on-device model. */
        const val LOCAL = "local"
    }
}

/** A cloud model as a [TextGenerator]. */
class CloudGenerator(val provider: CloudProvider, val model: String, private val key: String) : TextGenerator {
    override val label = "${provider.title} ($model), with your key"
    // Both services take far more than any notebook holds; the limit keeps one request reasonable.
    override val maxNotesChars = 400_000
    override val readsImages = true

    override suspend fun generate(prompt: String, maxOutputTokens: Int, image: ByteArray?, onText: (String) -> Unit): String =
        when (provider) {
            CloudProvider.CLAUDE -> ClaudeClient(key).generate(model, prompt, maxOutputTokens, image, onText)
            CloudProvider.GEMINI -> GeminiClient(key).generate(model, prompt, maxOutputTokens, image, onText)
        }
}
