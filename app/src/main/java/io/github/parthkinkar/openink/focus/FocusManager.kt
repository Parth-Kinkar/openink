package io.github.parthkinkar.openink.focus

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.RingtoneManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import io.github.parthkinkar.openink.MainActivity
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.R
import io.github.parthkinkar.openink.storage.writeAtomically
import io.github.parthkinkar.openink.tasks.TaskReminders
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.ZoneId

/**
 * The focus timer, app-wide. State, settings and the session log live in `files/focus.json`
 * (this tablet only). While a phase runs:
 * - its end time is fixed, so the time left is always worked out from the clock (never drifts);
 * - an ongoing notification shows a countdown that Android itself keeps current;
 * - an alarm (exact when Android allows it) wakes us at the end, even if the app was closed;
 * - while the app is open, a coroutine ends it on time too.
 * Everything runs on the main thread.
 */
class FocusManager(private val app: OpeninkApp, private val scope: CoroutineScope) {
    private val file = File(app.filesDir, "focus.json")

    private val _state = MutableStateFlow(FocusState())
    val state: StateFlow<FocusState> = _state.asStateFlow()
    private val _settings = MutableStateFlow(FocusSettings())
    val settings: StateFlow<FocusSettings> = _settings.asStateFlow()
    private val _log = MutableStateFlow(FocusLog())
    val log: StateFlow<FocusLog> = _log.asStateFlow()

    private var ticker: Job? = null

    // ---- Focus sound state -----------------------------------------------------------------------

    /** Why the focus sound is paused while it should play (another app's audio, unplugged headphones). */
    enum class SoundPause { NONE, OTHER_APP, OTHER_APP_FOR_NOW, UNPLUGGED }

    private val _soundPause = MutableStateFlow(SoundPause.NONE)
    val soundPause: StateFlow<SoundPause> = _soundPause.asStateFlow()
    private val _soundPlaying = MutableStateFlow(false)
    /** The focus sound is playing for a running focus session (not just a preview). */
    val soundPlaying: StateFlow<Boolean> = _soundPlaying.asStateFlow()
    private val player = FocusSoundPlayer(app, ::onSoundEvent)
    private var previewUntil = 0L
    private var previewJob: Job? = null
    private var pollJob: Job? = null
    private var saveJob: Job? = null

    init {
        runCatching { JSONObject(file.readText()) }.getOrNull()?.let { o ->
            _state.value = FocusState.from(o.optJSONObject("state"))
            _settings.value = FocusSettings.from(o.optJSONObject("settings"))
            _log.value = FocusLog.from(o.optJSONObject("log"))
        }
        // Catch up on time that passed while the app wasn't running, then set alarm + notification again.
        tick()
    }

    // ---- Actions (card, notification, tasks) ---------------------------------------------------

    fun start() { clearSoundPause(); change { FocusTimer.start(it, _settings.value, now()) } }
    fun pause() = change { FocusTimer.pause(it, now()) }
    fun resume() { clearSoundPause(); change { FocusTimer.resume(it, now()) } }
    fun addFive() = change { FocusTimer.addFive(it) }
    fun skip() = change { FocusTimer.skip(it, _settings.value, now()) }
    fun reset() { clearSoundPause(); change { FocusTimer.reset(it) } }
    fun pick(phase: FocusPhaseKind) = change { FocusTimer.pick(it, phase) }
    fun linkTask(id: String?) = change { it.copy(taskId = id) }

    /** "Focus on this" on a task: link it and, unless a phase is under way, start a focus. */
    fun focusOn(taskId: String) {
        clearSoundPause()
        change {
            val linked = it.copy(taskId = taskId)
            when (linked.run) {
                FocusRun.IDLE, FocusRun.BREAK_OVER -> FocusTimer.start(linked.copy(run = FocusRun.IDLE, phase = FocusPhaseKind.FOCUS), _settings.value, now())
                else -> linked
            }
        }
    }

    fun updateSettings(f: (FocusSettings) -> FocusSettings) {
        _settings.value = f(_settings.value)
        save()
        // The screen-on and task flags only matter to the UI; lengths apply from the next phase.
    }

    // ---- Focus sound (card's Sound section) ----------------------------------------------------

    /** Picks a sound; while it wouldn't play right now (no focus running), plays a 5-second preview. */
    fun pickSound(sound: FocusSound) {
        clearSoundPause()
        _settings.value = _settings.value.copy(sound = sound)
        save()
        previewIfQuiet()
        syncSound()
        showOngoing(_state.value)
    }

    fun pickBeat(hz: Int) {
        clearSoundPause()
        _settings.value = _settings.value.copy(beatHz = hz)
        save()
        previewIfQuiet()
        syncSound()
    }

    /** Live while the slider moves; saved shortly after it stops. */
    fun setSoundVolume(v: Float) {
        _settings.value = _settings.value.copy(soundVolume = v.coerceIn(0f, 1f))
        player.setVolume(_settings.value.soundVolume)
        previewIfQuiet()
        syncSound()
        saveJob?.cancel()
        saveJob = scope.launch { delay(600); save() }
    }

    /** Opening the Sound section also resumes a sound that was paused by unplugged headphones etc. */
    fun setSoundOpen(open: Boolean) {
        _settings.value = _settings.value.copy(soundOpen = open)
        save()
        if (open && _soundPause.value != SoundPause.NONE) {
            clearSoundPause()
            syncSound()
            showOngoing(_state.value)
        }
    }

    /** The foreground service runs while a timer with a sound runs (breaks too, so the next focus can start its sound). */
    fun soundServiceWanted() = _settings.value.sound != FocusSound.OFF && _state.value.run == FocusRun.RUNNING

    /** The notification the sound service shows: the timer's own. */
    fun serviceNotification(): android.app.Notification {
        val nm = app.getSystemService(NotificationManager::class.java)
        channels(nm)
        return buildOngoing(_state.value) ?: NotificationCompat.Builder(app, CH_TIMER)
            .setSmallIcon(R.drawable.ic_stat_timer).setContentTitle("Focus timer").setSilent(true).build()
    }

    private fun soundWanted() = _settings.value.sound != FocusSound.OFF &&
        _state.value.run == FocusRun.RUNNING && _state.value.phase == FocusPhaseKind.FOCUS

    private fun clearSoundPause() {
        _soundPause.value = SoundPause.NONE
        pollJob?.cancel()
    }

    private fun previewIfQuiet() {
        if (soundWanted() || _settings.value.sound == FocusSound.OFF) return
        previewUntil = now() + PREVIEW_MS
        previewJob?.cancel()
        previewJob = scope.launch { delay(PREVIEW_MS + 50); syncSound() }
    }

    /** Plays or stops the sound (and the service) to match the timer, the choice and interruptions. */
    private fun syncSound() {
        val s = _settings.value
        val real = soundWanted() && _soundPause.value == SoundPause.NONE
        val preview = !real && s.sound != FocusSound.OFF && now() < previewUntil
        var audible = false
        if (real || preview) {
            if (player.play(s.soundSpec, s.soundVolume)) audible = true
            else if (real) { _soundPause.value = SoundPause.OTHER_APP; pollForQuiet() }
        } else if (_soundPause.value == SoundPause.OTHER_APP_FOR_NOW) player.fadeOut() else player.stop()
        _soundPlaying.value = audible && real
        val service = FocusSoundService.instance
        if (soundServiceWanted()) {
            if (service == null) runCatching {
                ContextCompat.startForegroundService(app, Intent(app, FocusSoundService::class.java))
            }.onFailure { Log.w(TAG, "Couldn't start the focus sound service", it) }
        } else service?.halt()
    }

    private fun onSoundEvent(e: FocusSoundPlayer.Event) {
        if (!soundWanted()) {
            // Only a preview was playing: just end it.
            if (e != FocusSoundPlayer.Event.REGAINED) previewUntil = 0
            if (e == FocusSoundPlayer.Event.REGAINED && _soundPause.value == SoundPause.OTHER_APP_FOR_NOW) clearSoundPause()
            syncSound()
            return
        }
        when (e) {
            FocusSoundPlayer.Event.LOST -> { _soundPause.value = SoundPause.OTHER_APP; pollForQuiet() }
            FocusSoundPlayer.Event.LOST_FOR_NOW -> _soundPause.value = SoundPause.OTHER_APP_FOR_NOW
            FocusSoundPlayer.Event.REGAINED -> if (_soundPause.value == SoundPause.OTHER_APP_FOR_NOW) clearSoundPause()
            FocusSoundPlayer.Event.UNPLUGGED -> { pollJob?.cancel(); _soundPause.value = SoundPause.UNPLUGGED }
        }
        syncSound()
        showOngoing(_state.value)
    }

    /** Another app took the audio for good: come back once nothing has played for a few seconds. */
    private fun pollForQuiet() {
        pollJob?.cancel()
        val audio = app.getSystemService(AudioManager::class.java)
        pollJob = scope.launch {
            var quiet = 0
            while (_soundPause.value == SoundPause.OTHER_APP) {
                delay(2000)
                quiet = if (audio.isMusicActive) 0 else quiet + 1
                if (quiet >= 2) {
                    _soundPause.value = SoundPause.NONE
                    syncSound()
                    showOngoing(_state.value)
                    quiet = 0
                }
            }
        }
    }

    /** Posts the notification again (after notifications were allowed, or on return to the app). */
    fun repost() { if (_state.value.run == FocusRun.RUNNING) tick() else refresh() }

    /** Sessions and minutes today. */
    fun today(): Pair<Int, Int> = _log.value.days[dayOf(now())] ?: (0 to 0)

    /** Lets time pass: ends phases whose time has come. Called by the alarm, the ticker and on start. */
    fun tick() {
        val step = FocusTimer.advance(_state.value, _settings.value, now())
        if (step.finished.isNotEmpty()) {
            var log = _log.value
            step.finished.forEach { log = log.add(dayOf(it.at), it) }
            _log.value = log
        }
        _state.value = step.state
        save()
        // Alert only for an end that just happened (not one caught up on hours later).
        if (step.ended != null && now() - step.state.endedAt < ALERT_LATE_MS) alert(step.state)
        else refresh()
    }

    private fun change(f: (FocusState) -> FocusState) {
        // Time may have passed since the last tick (e.g. the alarm is a little late).
        val caught = FocusTimer.advance(_state.value, _settings.value, now())
        if (caught.finished.isNotEmpty()) caught.finished.forEach { _log.value = _log.value.add(dayOf(it.at), it) }
        _state.value = f(caught.state)
        save()
        refresh()
    }

    private fun save() = runCatching {
        val o = JSONObject().put("state", _state.value.json()).put("settings", _settings.value.json()).put("log", _log.value.json())
        writeAtomically(file) { it.write(o.toString().toByteArray()) }
    }.onFailure { Log.w(TAG, "Couldn't save the focus timer", it) }

    // ---- Alarm, ticker, notification -----------------------------------------------------------

    /** Sets the alarm, the in-app ticker and the notification to match the state. */
    private fun refresh() {
        val st = _state.value
        val am = app.getSystemService(AlarmManager::class.java)
        val pi = receiverIntent(FocusReceiver.ACTION_END, 1)
        ticker?.cancel()
        if (st.run == FocusRun.RUNNING) {
            val exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
            if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, st.endAt, pi)
            else am.setWindow(AlarmManager.RTC_WAKEUP, st.endAt, 60_000L, pi)
            ticker = scope.launch {
                delay((st.endAt - now()).coerceAtLeast(0) + 50)
                tick()
            }
        } else am.cancel(pi)
        syncSound()
        showOngoing(st)
    }

    private fun channels(nm: NotificationManager) {
        if (nm.getNotificationChannel(CH_TIMER) == null) {
            nm.createNotificationChannel(NotificationChannel(CH_TIMER, "Focus timer", NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
            })
        }
        if (nm.getNotificationChannel(CH_ALERT) == null) {
            // Silent channel: the sound and vibration follow Settings → Focus, played by us.
            nm.createNotificationChannel(NotificationChannel(CH_ALERT, "Focus timer: phase ends", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null)
                enableVibration(false)
            })
        }
    }

    private fun showOngoing(st: FocusState) {
        val nm = app.getSystemService(NotificationManager::class.java)
        if (st.run != FocusRun.RUNNING && st.run != FocusRun.PAUSED) {
            // Finished/over cards keep their alert notification; idle clears it.
            nm.cancel(SOUND_NOTIFICATION_ID)
            if (st.run == FocusRun.IDLE) nm.cancel(NOTIFICATION_ID)
            return
        }
        if (!TaskReminders.allowed(app)) return
        channels(nm)
        // While the sound service runs, the timer shows under the service's id (one notification, never two).
        val id = if (soundServiceWanted()) SOUND_NOTIFICATION_ID else NOTIFICATION_ID
        nm.cancel(if (id == NOTIFICATION_ID) SOUND_NOTIFICATION_ID else NOTIFICATION_ID)
        buildOngoing(st)?.let { nm.notify(id, it) }
    }

    /** The ongoing timer notification (running or paused), else null. */
    private fun buildOngoing(st: FocusState): android.app.Notification? {
        if (st.run != FocusRun.RUNNING && st.run != FocusRun.PAUSED) return null
        val s = _settings.value
        val phase = label(st.phase)
        val sub = buildList {
            add(sessionLine(st, s))
            taskTitle(st)?.let { add(it) }
            if (st.run == FocusRun.RUNNING && st.phase == FocusPhaseKind.FOCUS && s.sound != FocusSound.OFF) {
                add(if (_soundPause.value != SoundPause.NONE) "${s.sound.label} paused" else s.sound.label)
            }
        }.joinToString(" · ")
        val b = NotificationCompat.Builder(app, CH_TIMER)
            .setSmallIcon(R.drawable.ic_stat_timer)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setContentIntent(openApp())
            .setContentText(sub)
        if (st.run == FocusRun.RUNNING) {
            b.setContentTitle(phase)
                .setUsesChronometer(true).setChronometerCountDown(true).setWhen(st.endAt).setShowWhen(true)
                .addAction(0, "Pause", receiverIntent(FocusReceiver.ACTION_PAUSE, 2))
                .addAction(0, "Skip", receiverIntent(FocusReceiver.ACTION_SKIP, 3))
        } else {
            b.setContentTitle("Paused · $phase · ${clock(st.leftMs)} left")
                .setShowWhen(false)
                .addAction(0, "Resume", receiverIntent(FocusReceiver.ACTION_RESUME, 4))
                .addAction(0, "Stop", receiverIntent(FocusReceiver.ACTION_STOP, 5))
        }
        return b.build()
    }

    /** A phase ended: the end notification (+ sound / vibration as set), then the ongoing one if the next started. */
    private fun alert(st: FocusState) {
        refresh()
        val s = _settings.value
        val nm = app.getSystemService(NotificationManager::class.java)
        val allowed = TaskReminders.allowed(app)
        if (allowed && (st.run == FocusRun.FOCUS_DONE || st.run == FocusRun.BREAK_OVER)) {
            channels(nm)
            val (title, text, action) = if (st.run == FocusRun.FOCUS_DONE) {
                Triple("Focus done: time for a ${s.minutes(st.nextBreak)}-min break", sessionLine(st, s), "Start break")
            } else Triple("Break over", "Up next: ${s.focusMinutes}-min focus", "Start focus")
            nm.notify(
                NOTIFICATION_ID,
                NotificationCompat.Builder(app, CH_ALERT)
                    .setSmallIcon(R.drawable.ic_stat_timer)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setContentIntent(openApp())
                    .setAutoCancel(true)
                    .setCategory(NotificationCompat.CATEGORY_ALARM)
                    .addAction(0, action, receiverIntent(FocusReceiver.ACTION_START, 6))
                    .addAction(0, if (st.run == FocusRun.FOCUS_DONE) "Skip break" else "Done", receiverIntent(FocusReceiver.ACTION_SKIP, 3))
                    .build(),
            )
        }
        val audio = app.getSystemService(AudioManager::class.java)
        if (s.alertSound && audio.ringerMode == AudioManager.RINGER_MODE_NORMAL) runCatching {
            RingtoneManager.getRingtone(app, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION))?.apply {
                audioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
                play()
            }
        }
        if (s.alertVibrate && audio.ringerMode != AudioManager.RINGER_MODE_SILENT) runCatching {
            app.getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 300, 150, 300), -1))
        }
    }

    private fun sessionLine(st: FocusState, s: FocusSettings): String {
        val every = s.longBreakEvery
        return when {
            st.run == FocusRun.FOCUS_DONE -> "Session ${st.done.coerceAtMost(every)} of $every done"
            st.phase == FocusPhaseKind.FOCUS -> "Session ${(st.done + 1).coerceAtMost(every)} of $every"
            else -> "After ${st.done.coerceAtMost(every)} of $every sessions"
        }
    }

    private fun taskTitle(st: FocusState): String? =
        if (_settings.value.linkTasks) st.taskId?.let { app.tasks.state.value.task(it)?.title } else null

    private fun openApp() = PendingIntent.getActivity(
        app, 7100, Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun receiverIntent(action: String, code: Int) = PendingIntent.getBroadcast(
        app, 7100 + code, Intent(app, FocusReceiver::class.java).setAction(action),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        private const val TAG = "FocusManager"
        private const val CH_TIMER = "focus_timer"
        private const val CH_ALERT = "focus_alerts"
        const val NOTIFICATION_ID = 7100
        /** The timer's notification while the focus sound service runs (it owns this id). */
        const val SOUND_NOTIFICATION_ID = 7101
        private const val PREVIEW_MS = 5000L
        private const val ALERT_LATE_MS = 5 * 60_000L

        fun now() = System.currentTimeMillis()
        fun dayOf(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate().toString()

        fun label(p: FocusPhaseKind) = when (p) {
            FocusPhaseKind.FOCUS -> "Focus"
            FocusPhaseKind.SHORT_BREAK -> "Short break"
            FocusPhaseKind.LONG_BREAK -> "Long break"
        }

        fun clock(ms: Long): String {
            val s = ((ms + 999) / 1000).toInt()
            return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60) else "%02d:%02d".format(s / 60, s % 60)
        }
    }
}

/** The end-of-phase alarm and the notification's buttons. */
class FocusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val focus = (context.applicationContext as OpeninkApp).focus
        ContextCompat.getMainExecutor(context).execute {
            when (intent.action) {
                ACTION_END -> focus.tick()
                ACTION_PAUSE -> focus.pause()
                ACTION_RESUME -> focus.resume()
                ACTION_SKIP -> focus.skip()
                ACTION_START -> focus.start()
                ACTION_STOP -> focus.reset()
            }
        }
    }

    companion object {
        const val ACTION_END = "io.github.parthkinkar.openink.FOCUS_END"
        const val ACTION_PAUSE = "io.github.parthkinkar.openink.FOCUS_PAUSE"
        const val ACTION_RESUME = "io.github.parthkinkar.openink.FOCUS_RESUME"
        const val ACTION_SKIP = "io.github.parthkinkar.openink.FOCUS_SKIP"
        const val ACTION_START = "io.github.parthkinkar.openink.FOCUS_START"
        const val ACTION_STOP = "io.github.parthkinkar.openink.FOCUS_STOP"
    }
}
