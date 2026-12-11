package io.github.parthkinkar.openink.sync

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Drive said the access token is no longer valid (expired or access withdrawn). */
class DriveAuthException(message: String) : IOException(message)

/** Any other Drive error, with its HTTP status. */
class DriveException(val status: Int, message: String) : IOException("Drive error $status: $message")

/**
 * The few Google Drive REST v3 calls sync needs, over plain HTTPS (no Google client library).
 * Blocking: call from a background thread. [token] returns a current access token.
 */
class DriveApi(private val token: () -> String) {

    data class DFile(
        val id: String,
        val name: String,
        val mimeType: String,
        val parents: List<String>,
        val props: Map<String, String>,
        val md5: String?,
        /** Bytes (0 for folders). */
        val size: Long = 0,
    )

    /** Called with each chunk of file content sent or received (uploads and downloads of files). */
    @Volatile var onBytes: ((Long) -> Unit)? = null

    private fun copyCounting(input: java.io.InputStream, output: java.io.OutputStream) {
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            output.write(buffer, 0, n)
            onBytes?.invoke(n.toLong())
        }
    }

    // ---- Queries ---------------------------------------------------------------------------

    /** Files matching the Drive query [q] (trashed files excluded), following all pages. */
    fun list(q: String): List<DFile> {
        val out = mutableListOf<DFile>()
        var pageToken: String? = null
        do {
            val url = "$API/files?q=${enc("($q) and trashed = false")}&spaces=drive&pageSize=1000" +
                "&fields=${enc("nextPageToken,files($FIELDS)")}" + (pageToken?.let { "&pageToken=${enc(it)}" } ?: "")
            val json = JSONObject(call("GET", url).text())
            json.optJSONArray("files")?.let { arr -> for (i in 0 until arr.length()) out += parse(arr.getJSONObject(i)) }
            pageToken = json.optString("nextPageToken").ifEmpty { null }
        } while (pageToken != null)
        return out
    }

    /** One file by id; null if it's gone or in the bin. */
    fun get(id: String): DFile? {
        val c = open("GET", "$API/files/$id?fields=${enc("$FIELDS,trashed")}")
        if (c.responseCode == 404) { c.disconnect(); return null }
        check(c)
        val o = JSONObject(c.inputStream.use { it.readBytes().decodeToString() })
        c.disconnect()
        return if (o.optBoolean("trashed")) null else parse(o)
    }

    /** Files in [folderId]. */
    fun children(folderId: String) = list("'$folderId' in parents")

    /** The signed-in account's e-mail address. */
    fun userEmail(): String =
        JSONObject(call("GET", "$API/about?fields=${enc("user(emailAddress)")}").text())
            .getJSONObject("user").getString("emailAddress")

    // ---- Changes ---------------------------------------------------------------------------

    fun createFolder(name: String, parent: String?, props: Map<String, String> = emptyMap()): DFile {
        val meta = JSONObject().put("name", name).put("mimeType", FOLDER)
            .apply { if (parent != null) put("parents", JSONArray(listOf(parent))) }
            .put("appProperties", JSONObject(props))
        return parse(JSONObject(call("POST", "$API/files?fields=${enc(FIELDS)}", json = meta).text()))
    }

    /**
     * Uploads [file] as a new file in [parent], or as new content of [existingId]. Uses Drive's
     * resumable upload (two requests), which works for files of any size.
     */
    fun upload(file: File, name: String, mime: String, parent: String, props: Map<String, String>, existingId: String?): DFile =
        sendFrom(startUpload(name, mime, parent, props, existingId), file, mime, 0)

    /**
     * Opens a resumable upload session and returns its address. Drive keeps a session for about a
     * week, so an upload cut off part-way (the run was stopped) can carry on from where it got to.
     */
    fun startUpload(name: String, mime: String, parent: String, props: Map<String, String>, existingId: String?): String {
        val meta = JSONObject().put("name", name).put("appProperties", JSONObject(props))
        if (existingId == null) meta.put("parents", JSONArray(listOf(parent))).put("mimeType", mime)
        val start = if (existingId == null) "$UPLOAD/files?uploadType=resumable" else "$UPLOAD/files/$existingId?uploadType=resumable"
        val session = call(if (existingId == null) "POST" else "PATCH", start, json = meta, headers = mapOf("X-Upload-Content-Type" to mime))
        return session.header("Location") ?: throw DriveException(session.status, "No upload location")
    }

    /** Where an upload session stands. */
    sealed interface UploadStatus {
        /** Drive has the first [received] bytes. */
        data class Partial(val received: Long) : UploadStatus
        /** Drive already has the whole file. */
        data class Done(val file: DFile) : UploadStatus
        /** The session expired or was never valid: start again. */
        data object Gone : UploadStatus
    }

    /** Asks Drive how much of a [size]-byte upload at [location] arrived. */
    fun uploadStatus(location: String, size: Long): UploadStatus {
        val c = open("PUT", "$location&fields=${enc(FIELDS)}")
        c.instanceFollowRedirects = false
        c.doOutput = true
        c.setRequestProperty("Content-Range", "bytes */$size")
        c.setFixedLengthStreamingMode(0)
        c.outputStream.close()
        val status = c.responseCode
        return when {
            status in 200..299 -> UploadStatus.Done(parse(JSONObject(c.inputStream.use { it.readBytes().decodeToString() }))).also { c.disconnect() }
            status == 308 -> {
                // "Range: bytes=0-N" = bytes 0…N arrived; no header = nothing yet.
                val range = c.getHeaderField("Range")
                c.disconnect()
                UploadStatus.Partial(range?.substringAfterLast('-')?.toLongOrNull()?.plus(1) ?: 0)
            }
            status == 404 || status == 410 -> { c.disconnect(); UploadStatus.Gone }
            else -> { check(c); UploadStatus.Gone }
        }
    }

    /** Sends [file] to upload session [location], starting at byte [offset] (what Drive already has). */
    fun sendFrom(location: String, file: File, mime: String, offset: Long): DFile {
        val size = file.length()
        val c = open("PUT", "$location&fields=${enc(FIELDS)}")
        c.instanceFollowRedirects = false
        c.doOutput = true
        c.setRequestProperty("Content-Type", mime)
        if (offset > 0) c.setRequestProperty("Content-Range", "bytes $offset-${size - 1}/$size")
        c.setFixedLengthStreamingMode(size - offset)
        c.outputStream.use { out ->
            file.inputStream().use { input ->
                var skip = offset
                while (skip > 0) { val n = input.skip(skip); if (n <= 0) throw IOException("File shorter than expected"); skip -= n }
                copyCounting(input, out)
            }
        }
        check(c)
        val text = c.inputStream.use { it.readBytes().decodeToString() }
        c.disconnect()
        return parse(JSONObject(text))
    }

    /** Renames and/or moves a file or folder. */
    fun update(id: String, name: String? = null, addParent: String? = null, removeParent: String? = null) {
        val params = buildList {
            add("fields=id")
            if (addParent != null) add("addParents=$addParent")
            if (removeParent != null) add("removeParents=$removeParent")
        }.joinToString("&")
        val meta = JSONObject().apply { if (name != null) put("name", name) }
        call("PATCH", "$API/files/$id?$params", json = meta)
    }

    /** Moves to Drive's bin (recoverable for 30 days), never deletes outright. */
    fun trash(id: String) {
        call("PATCH", "$API/files/$id?fields=id", json = JSONObject().put("trashed", true))
    }

    fun download(id: String, to: File) {
        val c = open("GET", "$API/files/$id?alt=media")
        check(c)
        c.inputStream.use { input -> to.outputStream().use { copyCounting(input, it) } }
        c.disconnect()
    }

    fun downloadText(id: String): String {
        val c = open("GET", "$API/files/$id?alt=media")
        check(c)
        return c.inputStream.use { it.readBytes().decodeToString() }.also { c.disconnect() }
    }

    // ---- HTTP ------------------------------------------------------------------------------

    private class Response(val status: Int, private val body: String, private val headers: Map<String, List<String>>) {
        fun text() = body
        fun header(name: String) = headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value?.firstOrNull()
    }

    private fun open(method: String, url: String): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 20_000
        c.readTimeout = 60_000
        if (method == "PATCH") {
            // HttpURLConnection has no PATCH; Google's servers accept this override.
            c.requestMethod = "POST"
            c.setRequestProperty("X-HTTP-Method-Override", "PATCH")
        } else {
            c.requestMethod = method
        }
        c.setRequestProperty("Authorization", "Bearer ${token()}")
        return c
    }

    private fun call(
        method: String, url: String, json: JSONObject? = null, body: File? = null,
        contentType: String? = null, headers: Map<String, String> = emptyMap(),
    ): Response {
        val c = open(method, url)
        headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
        when {
            json != null -> {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                c.outputStream.use { it.write(json.toString().toByteArray()) }
            }
            body != null -> {
                c.doOutput = true
                c.setRequestProperty("Content-Type", contentType ?: "application/octet-stream")
                c.setFixedLengthStreamingMode(body.length())
                c.outputStream.use { out -> body.inputStream().use { copyCounting(it, out) } }
            }
            method == "POST" -> {
                c.doOutput = true
                c.setFixedLengthStreamingMode(0)
            }
        }
        check(c)
        val text = c.inputStream.use { it.readBytes().decodeToString() }
        return Response(c.responseCode, text, c.headerFields.filterKeys { it != null }).also { c.disconnect() }
    }

    private fun check(c: HttpURLConnection) {
        val status = c.responseCode
        if (status in 200..299) return
        val error = runCatching { c.errorStream?.use { it.readBytes().decodeToString() } }.getOrNull().orEmpty()
        c.disconnect()
        if (status == 401) throw DriveAuthException(error)
        throw DriveException(status, error.take(300))
    }

    private fun parse(o: JSONObject) = DFile(
        id = o.getString("id"),
        name = o.optString("name"),
        mimeType = o.optString("mimeType"),
        parents = o.optJSONArray("parents")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty(),
        props = o.optJSONObject("appProperties")?.let { p -> p.keys().asSequence().associateWith { p.getString(it) } }.orEmpty(),
        md5 = o.optString("md5Checksum").ifEmpty { null },
        size = o.optLong("size", 0),
    )

    companion object {
        const val FOLDER = "application/vnd.google-apps.folder"
        private const val API = "https://www.googleapis.com/drive/v3"
        private const val UPLOAD = "https://www.googleapis.com/upload/drive/v3"
        private const val FIELDS = "id,name,mimeType,parents,appProperties,md5Checksum,size"
        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

        /** Quotes a value for a Drive query. */
        fun q(value: String) = "'" + value.replace("\\", "\\\\").replace("'", "\\'") + "'"
    }
}
