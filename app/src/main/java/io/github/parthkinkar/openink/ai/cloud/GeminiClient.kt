package io.github.parthkinkar.openink.ai.cloud

import android.util.Base64
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Gemini through Google's Gemini API (REST over HTTPS), with the user's API key. */
class GeminiClient(private val apiKey: String) {

    /** The text models this key can use. Also checks that the key works. */
    suspend fun models(): List<CloudModel> = withContext(Dispatchers.IO) {
        val out = ArrayList<CloudModel>()
        var pageToken = ""
        do {
            val url = "$BASE/models?pageSize=100" + if (pageToken.isNotEmpty()) "&pageToken=$pageToken" else ""
            val json = JSONObject(request(url, null) { it.readText() })
            val models = json.optJSONArray("models") ?: JSONArray()
            for (i in 0 until models.length()) {
                val m = models.getJSONObject(i)
                val methods = m.optJSONArray("supportedGenerationMethods")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
                val id = m.getString("name").removePrefix("models/")
                // Text models only (not embedding, image or speech models).
                if ("generateContent" in methods && id.startsWith("gemini") && listOf("embedding", "image", "tts", "audio", "live").none { it in id }) {
                    out += CloudModel(id, m.optString("displayName", id))
                }
            }
            pageToken = json.optString("nextPageToken")
        } while (pageToken.isNotEmpty())
        out
    }

    /** Streams an answer to [prompt] (with [image], a JPEG, before it when given). */
    suspend fun generate(model: String, prompt: String, maxOutputTokens: Int, image: ByteArray?, onText: (String) -> Unit): String =
        withContext(Dispatchers.IO) {
            val parts = JSONArray()
            if (image != null) parts.put(
                JSONObject().put("inline_data", JSONObject().put("mime_type", "image/jpeg").put("data", Base64.encodeToString(image, Base64.NO_WRAP))),
            )
            parts.put(JSONObject().put("text", prompt))
            val body = JSONObject()
                .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
                .put("generationConfig", JSONObject().put("maxOutputTokens", maxOutputTokens).put("temperature", 0.3))
            val out = StringBuilder()
            var blocked: String? = null
            request<Unit>("$BASE/models/$model:streamGenerateContent?alt=sse", body.toString()) { reader ->
                // Server-sent events: "data: {json}" lines.
                reader.lineSequence().forEach { line ->
                    coroutineContext.ensureActive()
                    if (!line.startsWith("data:")) return@forEach
                    val chunk = JSONObject(line.removePrefix("data:").trim())
                    chunk.optJSONObject("promptFeedback")?.optString("blockReason")?.takeIf { it.isNotEmpty() }?.let { blocked = it }
                    val candidates = chunk.optJSONArray("candidates") ?: return@forEach
                    for (c in 0 until candidates.length()) {
                        val textParts = candidates.getJSONObject(c).optJSONObject("content")?.optJSONArray("parts") ?: continue
                        for (p in 0 until textParts.length()) {
                            val part = textParts.getJSONObject(p)
                            // Thought summaries are left out; only the answer is shown.
                            if (part.optBoolean("thought")) continue
                            val text = part.optString("text")
                            if (text.isNotEmpty()) {
                                out.append(text)
                                onText(out.toString())
                            }
                        }
                    }
                }
            }
            if (blocked != null && out.isBlank()) throw CloudAiException("Gemini declined to answer this ($blocked).")
            out.toString().trim()
        }

    /**
     * One HTTPS request; [read] gets the response body. Stopping (cancelling) closes the connection.
     * When Google says it's busy (500, 503), the request is tried again up to [RETRIES] times, a
     * little later each time.
     */
    private suspend fun <T> request(url: String, body: String?, read: suspend (java.io.BufferedReader) -> T): T {
        var attempt = 0
        while (true) {
            try {
                return requestOnce(url, body, read)
            } catch (e: BusyException) {
                if (++attempt > RETRIES) throw CloudAiException(e.message.orEmpty(), e)
                kotlinx.coroutines.delay(2000L * attempt)
            }
        }
    }

    private class BusyException(message: String) : Exception(message)

    private suspend fun <T> requestOnce(url: String, body: String?, read: suspend (java.io.BufferedReader) -> T): T {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 120_000
            setRequestProperty("x-goog-api-key", apiKey)
            if (body != null) {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        val stop = coroutineContext[Job]?.invokeOnCompletion { runCatching { connection.disconnect() } }
        try {
            if (body != null) connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            if (code !in 200..299) {
                val error = runCatching { connection.errorStream?.bufferedReader()?.readText() }.getOrNull().orEmpty()
                val detail = runCatching { JSONObject(error).getJSONObject("error").optString("message") }.getOrNull().orEmpty()
                // The URL holds no key (it's in a header), so it can be logged.
                Log.w(TAG, "Gemini $code for ${url.substringBefore('?')}: ${error.take(1000)}")
                val google = if (detail.isNotBlank()) " Google says: \"${detail.take(300)}\"" else ""
                if (code == 500 || code == 503) {
                    throw BusyException("Gemini is busy or unavailable right now (error $code), also after trying again. Try later, or pick another model in Settings → AI models.$google")
                }
                throw CloudAiException(
                    when (code) {
                        400 -> if ("API key" in detail) "Google didn't accept this API key. Check it in Settings → AI models." else "Gemini couldn't use this request (error 400).$google"
                        401, 403 -> "Google didn't accept this API key, or it can't use this model.$google"
                        404 -> "This Gemini model isn't available to your key. Pick another one in Settings → AI models.$google"
                        429 -> "Too many requests or no quota left for this model on your Google account. Wait a minute, or pick another model.$google"
                        else -> "Gemini couldn't answer (error $code).$google"
                    },
                )
            }
            return connection.inputStream.bufferedReader(Charsets.UTF_8).use { read(it) }
        } catch (e: IOException) {
            coroutineContext.ensureActive()
            throw CloudAiException("Couldn't reach Google. Check the internet connection.", e)
        } finally {
            stop?.dispose()
            connection.disconnect()
        }
    }

    private companion object {
        const val BASE = "https://generativelanguage.googleapis.com/v1beta"
        const val TAG = "OpeninkCloud"
        const val RETRIES = 2
    }
}
