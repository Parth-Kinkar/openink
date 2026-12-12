package io.github.parthkinkar.openink.tasks

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Todoist's Sync API (v1) over plain HTTPS: one endpoint that reads changes since a sync token
 * and runs batches of commands. Uses the user's personal API token; nothing else is sent.
 */
object TodoistApi {
    private const val URL_SYNC = "https://api.todoist.com/api/v1/sync"

    /** Todoist's page where the personal API token is shown. */
    const val TOKEN_PAGE = "https://app.todoist.com/app/settings/integrations"

    /** At most this many commands per request (Todoist's limit). */
    const val MAX_COMMANDS = 100

    /** The token was refused (wrong, or revoked in Todoist). */
    class AuthException : IOException("Todoist didn't accept the API token")

    /** Too many requests; try again later. */
    class RateLimitException : IOException("Todoist asked to wait a moment")

    /** Reads what changed since [syncToken] (`*` = everything). */
    fun read(token: String, syncToken: String, resources: List<String>): JSONObject =
        post(token, "sync_token=" + enc(syncToken) + "&resource_types=" + enc(JSONArray(resources).toString()))

    /** Runs [commands] (at most [MAX_COMMANDS]); the answer holds `sync_status` and `temp_id_mapping`. */
    fun write(token: String, commands: JSONArray): JSONObject = post(token, "commands=" + enc(commands.toString()))

    private fun post(token: String, body: String): JSONObject {
        val conn = URL(URL_SYNC).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 20_000
            conn.readTimeout = 40_000
            conn.doOutput = true
            conn.setRequestProperty("Authorization", "Bearer $token")
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=utf-8")
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            when {
                code == 401 || code == 403 -> throw AuthException()
                code == 429 -> throw RateLimitException()
                code !in 200..299 -> {
                    val msg = runCatching { conn.errorStream?.bufferedReader()?.use { it.readText() } }.getOrNull()
                    val detail = runCatching { JSONObject(msg ?: "").optString("error") }.getOrNull().orEmpty()
                    throw IOException("Todoist answered $code" + if (detail.isNotBlank()) ": $detail" else "")
                }
            }
            return JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
        } finally {
            conn.disconnect()
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
}
