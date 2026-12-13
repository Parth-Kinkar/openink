package io.github.parthkinkar.openink.focus

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.parthkinkar.openink.OpeninkApp
import kotlin.math.PI
import kotlin.math.sin

/*
 * Focus sounds: generated on the tablet while a focus session runs (no files, works offline).
 * [FocusSynth] computes the samples (pure, unit-tested), [FocusSoundPlayer] plays them through an
 * AudioTrack on its own thread and handles audio focus and unplugged headphones, and
 * [FocusSoundService] keeps the app alive (media playback foreground service) while a timer with a
 * sound runs, so the sound doesn't stop when the screen goes off. The rules (when to play) are in
 * [FocusManager].
 */

enum class FocusSound(val label: String) {
    OFF("Off"),
    BINAURAL("Binaural beats"),
    WHITE("White noise"),
    PINK("Pink noise"),
    BROWN("Brown noise"),
}

/** What to play: a sound and, for binaural beats, the beat (difference between the ears) in Hz. */
data class FocusSoundSpec(val sound: FocusSound, val beatHz: Int)

/**
 * Sample generator: stereo, interleaved floats in −1…1, at a fairly even loudness for every sound
 * (about −18 dBFS RMS) so switching sounds doesn't jump in volume.
 */
class FocusSynth(private val sampleRate: Int, seed: Int = 0x2545F491) {
    var spec = FocusSoundSpec(FocusSound.OFF, 10)
        set(value) {
            if (value.sound != field.sound) reset()
            field = value
        }

    private var rnd = seed or 1
    private var phaseL = 0.0
    private var phaseR = 0.0
    private val pink = Array(2) { DoubleArray(7) }
    private val brown = DoubleArray(2)

    private fun reset() {
        pink.forEach { it.fill(0.0) }
        brown.fill(0.0)
    }

    /** Uniform −1…1 (xorshift: fast, no locks, fine for noise). */
    private fun white(): Double {
        var x = rnd
        x = x xor (x shl 13); x = x xor (x ushr 17); x = x xor (x shl 5)
        rnd = x
        return x / 2147483648.0
    }

    fun fill(out: FloatArray, frames: Int) {
        val s = spec
        when (s.sound) {
            FocusSound.OFF -> out.fill(0f, 0, frames * 2)
            FocusSound.BINAURAL -> {
                // A low carrier in the left ear and carrier + beat in the right: the brain hears the beat.
                val stepL = 2 * PI * CARRIER_HZ / sampleRate
                val stepR = 2 * PI * (CARRIER_HZ + s.beatHz) / sampleRate
                for (i in 0 until frames) {
                    out[2 * i] = (sin(phaseL) * TONE_LEVEL).toFloat()
                    out[2 * i + 1] = (sin(phaseR) * TONE_LEVEL).toFloat()
                    phaseL += stepL; if (phaseL > 2 * PI) phaseL -= 2 * PI
                    phaseR += stepR; if (phaseR > 2 * PI) phaseR -= 2 * PI
                }
            }
            FocusSound.WHITE -> for (i in 0 until frames * 2) out[i] = (white() * WHITE_LEVEL).toFloat()
            FocusSound.PINK -> for (i in 0 until frames) for (ch in 0..1) {
                // Paul Kellet's pink filter (−3 dB per octave).
                val w = white()
                val b = pink[ch]
                b[0] = 0.99886 * b[0] + w * 0.0555179
                b[1] = 0.99332 * b[1] + w * 0.0750759
                b[2] = 0.96900 * b[2] + w * 0.1538520
                b[3] = 0.86650 * b[3] + w * 0.3104856
                b[4] = 0.55000 * b[4] + w * 0.5329522
                b[5] = -0.7616 * b[5] - w * 0.0168980
                val p = b[0] + b[1] + b[2] + b[3] + b[4] + b[5] + b[6] + w * 0.5362
                b[6] = w * 0.115926
                out[2 * i + ch] = (p * PINK_LEVEL).toFloat()
            }
            FocusSound.BROWN -> for (i in 0 until frames) for (ch in 0..1) {
                // Leaky integration of white noise (−6 dB per octave).
                brown[ch] = (brown[ch] + 0.02 * white()) / 1.02
                out[2 * i + ch] = (brown[ch] * BROWN_LEVEL).toFloat()
            }
        }
    }

    companion object {
        const val CARRIER_HZ = 200.0
        const val TONE_LEVEL = 0.18
        const val WHITE_LEVEL = 0.19
        const val PINK_LEVEL = 0.07
        const val BROWN_LEVEL = 2.2
    }
}

/**
 * Plays a [FocusSoundSpec] with smooth fades (in, out, and between sounds), on its own thread.
 * Holds audio focus while it plays and reports when another app takes it or headphones are
 * unplugged ([Event]); it has already faded out by then. Call from the main thread.
 */
class FocusSoundPlayer(private val context: Context, private val onEvent: (Event) -> Unit) {
    enum class Event { LOST, LOST_FOR_NOW, REGAINED, UNPLUGGED }

    @Volatile private var spec: FocusSoundSpec? = null
    @Volatile private var volume = 0.6f
    @Volatile private var on = false
    private val lock = Any()
    private var thread: Thread? = null
    private val main = Handler(Looper.getMainLooper())
    private val audio = context.getSystemService(AudioManager::class.java)
    private var hasFocus = false
    private var noisyRegistered = false

    private val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(ATTRS)
        .setOnAudioFocusChangeListener({ change ->
            when (change) {
                AudioManager.AUDIOFOCUS_LOSS -> { fadeOut(); releaseFocus(); onEvent(Event.LOST) }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> { fadeOut(); onEvent(Event.LOST_FOR_NOW) }
                AudioManager.AUDIOFOCUS_GAIN -> onEvent(Event.REGAINED)
                // LOSS_TRANSIENT_CAN_DUCK: Android lowers our volume itself (e.g. a navigation prompt).
            }
        }, main)
        .build()

    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY && on) {
                fadeOut(); releaseFocus(); onEvent(Event.UNPLUGGED)
            }
        }
    }

    val playing get() = on

    /** Starts (or switches to) [s] at [vol] (0–1). False if Android didn't give us audio focus. */
    fun play(s: FocusSoundSpec, vol: Float): Boolean {
        if (!hasFocus) {
            if (audio.requestAudioFocus(focusRequest) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return false
            hasFocus = true
        }
        if (!noisyRegistered) {
            ContextCompat.registerReceiver(context, noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED)
            noisyRegistered = true
        }
        spec = s
        volume = vol
        synchronized(lock) {
            on = true
            if (thread == null) thread = Thread(::run, "FocusSound").also { it.start() }
        }
        return true
    }

    fun setVolume(vol: Float) { volume = vol }

    /** Fades out and gives audio focus back. */
    fun stop() {
        fadeOut()
        releaseFocus()
    }

    /** Fades out but keeps audio focus (so Android tells us when we may play again). */
    fun fadeOut() { on = false }

    private fun releaseFocus() {
        if (hasFocus) { audio.abandonAudioFocusRequest(focusRequest); hasFocus = false }
        if (noisyRegistered) { runCatching { context.unregisterReceiver(noisy) }; noisyRegistered = false }
    }

    private fun run() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        val rate = AudioTrack.getNativeOutputSampleRate(AudioManager.STREAM_MUSIC).takeIf { it in 8000..192000 } ?: 48000
        val format = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(rate)
            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build()
        val min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT)
        val track = runCatching {
            AudioTrack.Builder().setAudioAttributes(ATTRS).setAudioFormat(format)
                .setBufferSizeInBytes(maxOf(min * 2, rate / 5 * 8)).setTransferMode(AudioTrack.MODE_STREAM).build()
        }.onFailure { Log.w(TAG, "No audio output", it) }.getOrNull()
        if (track == null) { synchronized(lock) { thread = null; on = false }; return }
        val synth = FocusSynth(rate)
        val frames = 512
        val buf = FloatArray(frames * 2)
        val slow = 1f / (rate * FADE_S)
        val fast = 1f / (rate * SWITCH_S)
        var gain = 0f
        try {
            track.play()
            while (true) {
                val want = spec
                var target = if (on) volume * volume else 0f
                var step = slow
                if (want != null && want != synth.spec) {
                    // Switching sounds: quick dip to silence, then change.
                    if (gain <= 0.0005f || synth.spec.sound == FocusSound.OFF) synth.spec = want
                    else { target = 0f; step = fast }
                }
                synth.fill(buf, frames)
                for (i in 0 until frames) {
                    gain = when {
                        gain < target -> minOf(target, gain + step)
                        gain > target -> maxOf(target, gain - step)
                        else -> gain
                    }
                    buf[2 * i] *= gain
                    buf[2 * i + 1] *= gain
                }
                track.write(buf, 0, buf.size, AudioTrack.WRITE_BLOCKING)
                if (!on && gain <= 0f) {
                    synchronized(lock) { if (!on) { thread = null; return } }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Focus sound stopped", e)
            synchronized(lock) { thread = null; on = false }
        } finally {
            runCatching { track.stop() }
            track.release()
        }
    }

    companion object {
        private const val TAG = "FocusSound"
        private const val FADE_S = 1.5f
        private const val SWITCH_S = 0.12f
        private val ATTRS = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
    }
}

/**
 * Keeps Openink running while a timer with a focus sound runs (so the sound goes on with the
 * screen off). Its notification is the timer's, shown under its own id
 * ([FocusManager.SOUND_NOTIFICATION_ID]) while it runs, so there's still just one.
 */
class FocusSoundService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val focus = (application as OpeninkApp).focus
        // startForeground must always happen once started, even if no longer wanted.
        runCatching {
            ServiceCompat.startForeground(this, FocusManager.SOUND_NOTIFICATION_ID, focus.serviceNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        }.onFailure { Log.w("FocusSound", "Couldn't run in the foreground", it) }
        instance = this
        if (!focus.soundServiceWanted()) halt()
        return START_NOT_STICKY
    }

    /** Leaves the foreground and stops; its notification goes (the timer's own takes over). */
    fun halt() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        if (instance === this) instance = null
        stopSelf()
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    companion object {
        var instance: FocusSoundService? = null
            private set
    }
}
