package io.github.parthkinkar.openink.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import io.github.parthkinkar.openink.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** A newer version published on GitHub. */
data class Release(val version: String, val notes: String, val apkUrl: String, val size: Long, val sha256: String?) {

    fun toJson(): String = JSONObject().put("version", version).put("notes", notes).put("url", apkUrl)
        .put("size", size).put("sha256", sha256.orEmpty()).toString()

    companion object {
        fun parse(json: String): Release? = runCatching {
            val o = JSONObject(json)
            Release(o.getString("version"), o.optString("notes"), o.getString("url"), o.optLong("size"), o.optString("sha256").ifEmpty { null })
        }.getOrNull()

        /** "1.10.0" is newer than "1.9.2": compared number by number. */
        fun isNewer(version: String, than: String): Boolean {
            fun parts(v: String) = v.split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
            val a = parts(version)
            val b = parts(than)
            for (i in 0 until maxOf(a.size, b.size)) {
                val d = a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }
                if (d != 0) return d > 0
            }
            return false
        }
    }
}

sealed interface UpdateStatus {
    data object Idle : UpdateStatus
    data object Checking : UpdateStatus
    data object UpToDate : UpdateStatus
    data class Downloading(val fraction: Float) : UpdateStatus
    /** The new version is downloaded and checked; Android's installer can be opened. */
    data class Ready(val apk: File) : UpdateStatus
    data class Failed(val message: String) : UpdateStatus
}

/**
 * Updates from the project's GitHub releases, for installs from GitHub (Google Play doesn't allow
 * apps to update themselves). Contacts GitHub only when the user taps "Check for updates", or once
 * a day after they switched automatic checks on.
 *
 * Installing is done by Android's own installer, which asks the user and only accepts an APK
 * signed with the same key as the installed app, so notes are kept and a forged file is refused.
 */
class UpdateManager(context: Context, private val settings: SettingsRepository, private val scope: CoroutineScope) {

    private val app = context.applicationContext
    private val dir = File(app.cacheDir, "updates")

    val installedVersion: String = app.packageManager.getPackageInfo(app.packageName, 0).versionName.orEmpty()

    private val _status = MutableStateFlow<UpdateStatus>(UpdateStatus.Idle)
    val status: StateFlow<UpdateStatus> = _status

    private val busy get() = _status.value.let { it is UpdateStatus.Checking || it is UpdateStatus.Downloading }

    /** The release found by the last check, if it's still newer than what's installed. */
    fun available(foundJson: String): Release? = Release.parse(foundJson)?.takeIf { Release.isNewer(it.version, installedVersion) }

    /** "Check automatically": at most once a day, silently. */
    fun autoCheckIfDue() {
        if (!settings.state.value.autoUpdateCheck) return
        if (System.currentTimeMillis() - settings.lastUpdateCheck < DAY_MS) return
        check(silent = true)
    }

    fun check(silent: Boolean = false) {
        if (busy) return
        if (!silent) _status.value = UpdateStatus.Checking
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { latestRelease() } }
            result.onSuccess { release ->
                val newer = release?.takeIf { Release.isNewer(it.version, installedVersion) }
                settings.setFoundUpdate(newer?.toJson())
                if (!silent) _status.value = if (newer == null) UpdateStatus.UpToDate else UpdateStatus.Idle
            }.onFailure {
                if (!silent) _status.value = UpdateStatus.Failed("Couldn't check for updates. Are you online?")
            }
        }
    }

    fun download(release: Release) {
        if (busy) return
        _status.value = UpdateStatus.Downloading(0f)
        scope.launch {
            _status.value = withContext(Dispatchers.IO) {
                runCatching { fetch(release) }.fold(
                    { UpdateStatus.Ready(it) },
                    { UpdateStatus.Failed("Couldn't download the update: ${it.message ?: it.javaClass.simpleName}") },
                )
            }
        }
    }

    /** Whether the user has allowed Openink to install apps (Android asks this per app). */
    fun canInstall(): Boolean = app.packageManager.canRequestPackageInstalls()

    /** Android's switch "Allow from this source" for Openink. */
    fun permissionIntent() = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}"))

    /** Opens Android's installer for a downloaded update. */
    fun installIntent(apk: File) = Intent(Intent.ACTION_VIEW)
        .setDataAndType(FileProvider.getUriForFile(app, "${app.packageName}.files", apk), "application/vnd.android.package-archive")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

    private fun connect(url: String): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 20_000
        c.readTimeout = 60_000
        c.setRequestProperty("User-Agent", "Openink")
        if (c.responseCode !in 200..299) {
            val status = c.responseCode
            c.disconnect()
            throw IOException("GitHub answered $status")
        }
        return c
    }

    /** The newest published release that has an APK, or null. */
    private fun latestRelease(): Release? {
        val c = connect(LATEST_URL)
        val o = JSONObject(c.inputStream.use { it.readBytes().decodeToString() })
        c.disconnect()
        settings.noteUpdateCheck(System.currentTimeMillis())
        val assets = o.getJSONArray("assets")
        val apk = (0 until assets.length()).map { assets.getJSONObject(it) }.firstOrNull { it.optString("name").endsWith(".apk") }
            ?: return null
        return Release(
            version = o.getString("tag_name").removePrefix("v"),
            notes = plainText(o.optString("body")),
            apkUrl = apk.getString("browser_download_url"),
            size = apk.optLong("size"),
            sha256 = apk.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:"),
        )
    }

    private suspend fun fetch(release: Release): File = withContext(Dispatchers.IO) {
        dir.mkdirs()
        val target = File(dir, "openink-${release.version}.apk")
        dir.listFiles()?.filter { it != target }?.forEach { it.delete() }
        if (target.exists() && isGood(target, release)) return@withContext target
        require(release.apkUrl.startsWith("https://")) { "Unsafe download address" }
        val part = File(dir, target.name + ".part")
        val c = connect(release.apkUrl)
        try {
            c.inputStream.use { input ->
                part.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        done += n
                        if (release.size > 0) _status.value = UpdateStatus.Downloading((done.toFloat() / release.size).coerceIn(0f, 1f))
                    }
                }
            }
        } finally {
            c.disconnect()
        }
        if (!isGood(part, release)) {
            part.delete()
            throw IOException("the file was incomplete or damaged")
        }
        if (!part.renameTo(target)) throw IOException("couldn't save the file")
        target
    }

    /** Right size, right checksum (when GitHub gives one), and really an Openink APK. */
    private fun isGood(file: File, release: Release): Boolean {
        if (release.size > 0 && file.length() != release.size) return false
        if (release.sha256 != null) {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                }
            }
            if (!digest.digest().joinToString("") { "%02x".format(it) }.equals(release.sha256, ignoreCase = true)) return false
        }
        return app.packageManager.getPackageArchiveInfo(file.path, 0)?.packageName == app.packageName
    }

    /** Release notes are Markdown; show them as simple text (without the links and checksum). */
    private fun plainText(markdown: String): String = markdown.replace("\r", "").lines()
        .filterNot { it.startsWith("SHA-256") || it.startsWith("[Website]") }
        .joinToString("\n") { line ->
            line.replace(Regex("^#+\\s*"), "").replace(Regex("^- "), "• ")
                .replace("**", "").replace("`", "")
                .replace(Regex("\\[([^\\]]+)]\\([^)]*\\)"), "$1")
        }
        .replace(Regex("\n{3,}"), "\n\n").trim()

    private companion object {
        const val LATEST_URL = "https://api.github.com/repos/Parth-Kinkar/openink/releases/latest"
        const val DAY_MS = 24 * 60 * 60 * 1000L
    }
}
