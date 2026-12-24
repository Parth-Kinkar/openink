package io.github.parthkinkar.openink.ai.models

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Downloads one catalogue model in the background (WorkManager keeps it going when the app is left
 * or the screen is off, with a progress notification). The file grows as `<name>.part`: pausing
 * cancels the work and keeps the part, and the next start asks the server only for the rest (HTTP
 * Range). When complete, size and SHA-256 are checked before the file gets its real name.
 */
class ModelDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    private val models get() = (applicationContext as OpeninkApp).models

    override suspend fun doWork(): Result {
        val model = models.catalogModel(inputData.getString(KEY_MODEL).orEmpty()) ?: return Result.failure()
        val target = models.fileOf(model)
        if (target.exists()) return Result.success()
        val part = File(target.path + ".part")
        try {
            setForeground(foregroundInfo(model, part.length(), model.sizeBytes, checking = false))
        } catch (e: Exception) {
            // Android may refuse a foreground start from the background; the download still runs.
            Log.w(TAG, "No foreground notification", e)
        }
        return try {
            download(model, part)
            setProgress(workDataOf(KEY_DONE to model.sizeBytes, KEY_TOTAL to model.sizeBytes, KEY_CHECKING to true))
            notifyProgress(model, model.sizeBytes, model.sizeBytes, checking = true)
            val error = verify(model, part)
            if (error != null) {
                part.delete()
                return Result.failure(workDataOf(KEY_ERROR to error))
            }
            if (!part.renameTo(target)) return Result.failure(workDataOf(KEY_ERROR to "Couldn't save the file"))
            models.downloadFinished(model)
            Result.success()
        } catch (e: CancellationException) {
            throw e // paused or cancelled: the part file stays for later
        } catch (e: NoSpaceException) {
            Result.failure(workDataOf(KEY_ERROR to e.message))
        } catch (e: IOException) {
            // Connection lost: WorkManager tries again once there's a network (Wi-Fi only by default).
            Log.w(TAG, "Download of ${model.id} interrupted", e)
            if (runAttemptCount >= MAX_ATTEMPTS) Result.failure(workDataOf(KEY_ERROR to "Download failed: ${e.message ?: "connection lost"}"))
            else Result.retry()
        }
    }

    private class NoSpaceException(message: String) : IOException(message)

    private suspend fun download(model: CatalogModel, part: File) = withContext(Dispatchers.IO) {
        var have = part.length()
        if (have > model.sizeBytes) { part.delete(); have = 0 }
        if (have == model.sizeBytes) return@withContext
        val free = part.parentFile!!.apply { mkdirs() }.usableSpace
        if (free < model.sizeBytes - have + FitRules.STORAGE_RESERVE / 2) {
            throw NoSpaceException("Not enough storage: free up ${formatBytes(model.sizeBytes - have + FitRules.STORAGE_RESERVE / 2 - free)} and try again")
        }
        val conn = (URL(model.url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            if (have > 0) setRequestProperty("Range", "bytes=$have-")
        }
        try {
            val code = conn.responseCode
            val append = when (code) {
                HttpURLConnection.HTTP_PARTIAL -> true
                HttpURLConnection.HTTP_OK -> false // the server ignored the range: start again
                416 -> return@withContext // nothing left to fetch
                else -> throw IOException("server answered $code")
            }
            if (!append) have = 0
            var lastReport = 0L
            conn.inputStream.use { input ->
                FileOutputStream(part, append).use { out ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        have += n
                        val now = System.currentTimeMillis()
                        if (now - lastReport > 700) {
                            lastReport = now
                            setProgress(workDataOf(KEY_DONE to have, KEY_TOTAL to model.sizeBytes))
                            notifyProgress(model, have, model.sizeBytes, checking = false)
                        }
                    }
                }
            }
            if (have < model.sizeBytes) throw IOException("connection closed early")
        } finally {
            conn.disconnect()
        }
    }

    /** Null when the file is exactly the one in our list. */
    private suspend fun verify(model: CatalogModel, part: File): String? = withContext(Dispatchers.IO) {
        if (part.length() != model.sizeBytes) return@withContext "The file has the wrong size; download it again"
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(part).use { input ->
            val buffer = ByteArray(1024 * 1024)
            while (true) {
                coroutineContext.ensureActive()
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        val hex = digest.digest().joinToString("") { "%02x".format(it) }
        if (hex != model.sha256) "The file check failed (it changed or broke on the way); download it again" else null
    }

    // ---- Notification ------------------------------------------------------------------------

    private fun foregroundInfo(model: CatalogModel, done: Long, total: Long, checking: Boolean): ForegroundInfo {
        val notification = notification(model, done, total, checking)
        return if (Build.VERSION.SDK_INT >= 29) {
            ForegroundInfo(model.id.hashCode(), notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else ForegroundInfo(model.id.hashCode(), notification)
    }

    private suspend fun notifyProgress(model: CatalogModel, done: Long, total: Long, checking: Boolean) {
        runCatching { setForeground(foregroundInfo(model, done, total, checking)) }
    }

    private fun notification(model: CatalogModel, done: Long, total: Long, checking: Boolean): android.app.Notification {
        ensureChannel(applicationContext)
        val pause = WorkManager.getInstance(applicationContext).createCancelPendingIntent(id)
        val percent = if (total > 0) (done * 100 / total).toInt() else 0
        return NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(if (checking) "Checking ${model.name}…" else "Downloading ${model.name}")
            .setContentText(if (checking) "Making sure the file is complete" else "${formatBytes(done)} of ${formatBytes(total)}")
            .setProgress(100, percent, checking)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .apply { if (!checking) addAction(0, "Pause", pause) }
            .build()
    }

    companion object {
        const val TAG = "OpeninkModels"
        const val WORK_TAG = "model-download"
        const val KEY_MODEL = "model"
        const val KEY_DONE = "done"
        const val KEY_TOTAL = "total"
        const val KEY_CHECKING = "checking"
        const val KEY_ERROR = "error"
        private const val CHANNEL = "model-downloads"
        private const val MAX_ATTEMPTS = 20

        fun ensureChannel(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(NotificationChannel(CHANNEL, "AI model downloads", NotificationManager.IMPORTANCE_LOW))
            }
        }
    }
}

/** "2.6 GB", "190 MB", "12 kB" (decimal units, like the Files app). */
fun formatBytes(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> "%.1f GB".format(bytes / 1e9)
    bytes >= 1_000_000 -> "${(bytes / 1e6).toInt()} MB"
    else -> "${(bytes / 1e3).toInt().coerceAtLeast(0)} kB"
}
