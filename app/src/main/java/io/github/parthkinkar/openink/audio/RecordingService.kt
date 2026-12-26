package io.github.parthkinkar.openink.audio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import io.github.parthkinkar.openink.MainActivity
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.R

/**
 * Keeps a recording going when the user leaves Openink or the screen goes off. Android requires a
 * notification for that; it shows how long it has been recording and has a Stop button.
 */
class RecordingService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val recordings = (application as OpeninkApp).recordings
        if (intent?.action == ACTION_STOP) {
            recordings.stop() // calls halt()
            if (instance == null) stopSelf()
            return START_NOT_STICKY
        }
        instance = this
        // startForeground must always happen once started, even if the recording just ended.
        runCatching {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(recordings.live.value), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        }.onFailure { Log.w("Recordings", "Couldn't run in the foreground", it) }
        if (recordings.live.value == null) halt()
        return START_NOT_STICKY
    }

    fun halt() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        if (instance === this) instance = null
        stopSelf()
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    private fun notification(live: RecordingManager.Live?): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            // Not among the silent ones: there Android bundles it with the focus timer and hides Stop
            // two levels deep. It makes no sound itself (that would be on the recording).
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Audio recording", NotificationManager.IMPORTANCE_DEFAULT).apply {
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
            })
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val open = PendingIntent.getActivity(this, 7200, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), flags)
        val stop = PendingIntent.getService(this, 7201, Intent(this, RecordingService::class.java).setAction(ACTION_STOP), flags)
        val title = live?.let { (application as OpeninkApp).library.state.value.notebook(it.notebookId)?.title }
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_mic)
            .setContentTitle("Recording audio")
            .setContentText(title)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .setUsesChronometer(live != null).setWhen(live?.wallTime ?: System.currentTimeMillis()).setShowWhen(live != null)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, "Stop", stop)
            .build()
    }

    companion object {
        private const val CHANNEL = "audio_recording"
        private const val NOTIFICATION_ID = 7201
        private const val ACTION_STOP = "io.github.parthkinkar.openink.RECORDING_STOP"
        var instance: RecordingService? = null
            private set
    }
}
