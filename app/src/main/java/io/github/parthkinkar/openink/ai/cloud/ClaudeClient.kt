package io.github.parthkinkar.openink.ai.cloud

import android.util.Base64
import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.JsonValue
import com.anthropic.errors.AnthropicIoException
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.errors.PermissionDeniedException
import com.anthropic.errors.RateLimitException
import com.anthropic.errors.UnauthorizedException
import com.anthropic.models.messages.Base64ImageSource
import com.anthropic.models.messages.ContentBlockParam
import com.anthropic.models.messages.ImageBlockParam
import com.anthropic.models.messages.MessageCreateParams
import com.anthropic.models.messages.OutputConfig
import com.anthropic.models.messages.TextBlockParam
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import java.time.Duration

/** Claude through Anthropic's own SDK, with the user's API key. */
class ClaudeClient(private val apiKey: String) {

    private fun client(): AnthropicClient = AnthropicOkHttpClient.builder()
        .apiKey(apiKey)
        .timeout(Duration.ofMinutes(3))
        .build()

    /** The models this key can use, newest first. Also checks that the key works. */
    suspend fun models(): List<CloudModel> = withContext(Dispatchers.IO) {
        call {
            val client = client()
            try {
                client.models().list().autoPager().asSequence()
                    .filter { it.id().startsWith("claude-") }
                    .map { CloudModel(it.id(), it.displayName()) }
                    .toList()
            } finally {
                client.close()
            }
        }
    }

    /** Streams an answer to [prompt] (with [image], a JPEG, before it when given). */
    suspend fun generate(model: String, prompt: String, maxOutputTokens: Int, image: ByteArray?, onText: (String) -> Unit): String =
        withContext(Dispatchers.IO) {
            call {
                val blocks = buildList {
                    if (image != null) add(
                        ContentBlockParam.ofImage(
                            ImageBlockParam.builder().source(
                                Base64ImageSource.builder()
                                    .mediaType(Base64ImageSource.MediaType.IMAGE_JPEG)
                                    .data(Base64.encodeToString(image, Base64.NO_WRAP))
                                    .build(),
                            ).build(),
                        ),
                    )
                    add(ContentBlockParam.ofText(TextBlockParam.builder().text(prompt).build()))
                }
                val params = MessageCreateParams.builder()
                    .model(model)
                    .maxTokens(maxOutputTokens.toLong())
                    // Summaries and explanations are simple jobs: little thinking, so the answer starts soon.
                    .outputConfig(OutputConfig.builder().effort(OutputConfig.Effort.LOW).build())
                    .addUserMessageOfContentBlockParams(blocks)
                    .apply {
                        // If the model declines, the server retries on another model by itself.
                        if (FALLBACK_MODELS.any { model.startsWith(it) }) {
                            putAdditionalHeader("anthropic-beta", "server-side-fallback-2026-07-01")
                            putAdditionalBodyProperty("fallbacks", JsonValue.from("default"))
                        }
                    }
                    .build()
                val client = client()
                val out = StringBuilder()
                var refused = false
                try {
                    client.messages().createStreaming(params).use { stream ->
                        // Stopping (cancelling the coroutine) closes the connection.
                        val stop = coroutineContext[Job]?.invokeOnCompletion { runCatching { stream.close() } }
                        try {
                            for (event in stream) {
                                coroutineContext.ensureActive()
                                event.contentBlockDelta().flatMap { it.delta().text() }.ifPresent {
                                    out.append(it.text())
                                    onText(out.toString())
                                }
                                event.messageDelta().flatMap { it.delta().stopReason() }.ifPresent {
                                    if (it.toString() == "refusal") refused = true
                                }
                            }
                        } finally {
                            stop?.dispose()
                        }
                    }
                } finally {
                    client.close()
                }
                coroutineContext.ensureActive()
                if (refused && out.isBlank()) throw CloudAiException("Claude declined to answer this. Try other notes or another model.")
                out.toString().trim()
            }
        }

    /** Runs [block], turning the SDK's errors into messages for the user. */
    private inline fun <T> call(block: () -> T): T = try {
        block()
    } catch (e: UnauthorizedException) {
        throw CloudAiException("Anthropic didn't accept this API key. Check it in Settings → AI models.", e)
    } catch (e: PermissionDeniedException) {
        throw CloudAiException("This API key isn't allowed to use that model.", e)
    } catch (e: RateLimitException) {
        throw CloudAiException("Too many requests or no credit left on your Anthropic account. Try again later.", e)
    } catch (e: AnthropicServiceException) {
        throw CloudAiException("Claude couldn't answer (error ${e.statusCode()}). Try again later.", e)
    } catch (e: AnthropicIoException) {
        throw CloudAiException("Couldn't reach Anthropic. Check the internet connection.", e)
    }

    private companion object {
        /** Models whose requests may name a fallback for refusals. */
        val FALLBACK_MODELS = listOf("claude-opus-5", "claude-fable-5", "claude-sonnet-5-5")
    }
}
