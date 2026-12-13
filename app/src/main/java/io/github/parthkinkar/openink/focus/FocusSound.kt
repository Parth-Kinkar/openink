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
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.parthkinkar.openink.OpeninkApp
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.ShortBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

/*
 * Focus sounds: a mix of up to three layers played while a focus session runs.
 * - [FocusSynth] generates one sound (binaural, noises, wind, ocean): pure, unit-tested.
 * - [LoopPcm] / [LoopDecoder] hold a recorded loop (nature download or the user's own file) decoded
 *   into memory outside the Java heap.
 * - [FocusSoundPlayer] mixes the layers through one AudioTrack on its own thread, with fades, and
 *   handles audio focus and unplugged headphones.
 * - [FocusSoundService] keeps the app alive (media playback foreground service) while a timer with a
 *   sound runs, so the sound doesn't stop when the screen goes off.
 * The rules (when to play) are in [FocusManager]; downloads and own files in [FocusSoundLibrary].
 */

/**
 * Generates one sound: stereo, interleaved floats in −1…1, at a fairly even loudness for every sound
 * (about −16 LUFS) so mixing and switching don't jump in volume.
 */
class FocusSynth(private val sampleRate: Int, val kind: GeneratedSound, seed: Int = 0x2545F491) {
    /** For [GeneratedSound.BINAURAL]: the difference between the ears in Hz. */
    var beatHz = 10

    private var rnd = seed or 1
    private var phaseL = 0.0
    private var phaseR = 0.0
    private val pink = Array(2) { DoubleArray(7) }
    private val brown = DoubleArray(2)

    // Wind and ocean: filters whose settings change every BLOCK frames.
    private val bandL = Biquad(); private val bandR = Biquad()
    private val lowL = Biquad(); private val lowR = Biquad()
    private val rumbleL = Biquad(); private val rumbleR = Biquad()
    private var blockLeft = 0
    private var ampL = 0.0; private var ampR = 0.0
    private var time = 0.0
    private val gust = Wander(0.08, this::white)
    private val wobble = Wander(0.5, this::white)
    private val ocean = Swells(this::white)
    private val envHistory = DoubleArray(64)
    private var envPos = 0

    init {
        rumbleL.lowPass(160.0, 0.7, sampleRate); rumbleR.lowPass(160.0, 0.7, sampleRate)
    }

    /** Uniform −1…1 (xorshift: fast, no locks, fine for noise). */
    private fun white(): Double {
        var x = rnd
        x = x xor (x shl 13); x = x xor (x ushr 17); x = x xor (x shl 5)
        rnd = x
        return x / 2147483648.0
    }

    /** Paul Kellet's pink filter (−3 dB per octave), unscaled (RMS ≈ 1.76). */
    private fun pink(ch: Int): Double {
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
        return p
    }

    /** Leaky integration of white noise (−6 dB per octave), unscaled (RMS ≈ 0.0575). */
    private fun brown(ch: Int): Double {
        brown[ch] = (brown[ch] + 0.02 * white()) / 1.02
        return brown[ch]
    }

    fun fill(out: FloatArray, frames: Int) {
        when (kind) {
            GeneratedSound.BINAURAL -> {
                // A low carrier in the left ear and carrier + beat in the right: the brain hears the beat.
                val stepL = 2 * PI * CARRIER_HZ / sampleRate
                val stepR = 2 * PI * (CARRIER_HZ + beatHz) / sampleRate
                for (i in 0 until frames) {
                    out[2 * i] = (sin(phaseL) * TONE_LEVEL).toFloat()
                    out[2 * i + 1] = (sin(phaseR) * TONE_LEVEL).toFloat()
                    phaseL += stepL; if (phaseL > 2 * PI) phaseL -= 2 * PI
                    phaseR += stepR; if (phaseR > 2 * PI) phaseR -= 2 * PI
                }
            }
            GeneratedSound.WHITE -> for (i in 0 until frames * 2) out[i] = (white() * WHITE_LEVEL).toFloat()
            GeneratedSound.PINK -> for (i in 0 until frames) for (ch in 0..1) out[2 * i + ch] = (pink(ch) * PINK_LEVEL).toFloat()
            GeneratedSound.BROWN -> for (i in 0 until frames) for (ch in 0..1) out[2 * i + ch] = (brown(ch) * BROWN_LEVEL).toFloat()
            GeneratedSound.WIND -> for (i in 0 until frames) {
                if (blockLeft == 0) windBlock()
                blockLeft--
                out[2 * i] = ((bandL.run(pink(0) * PINK_UNIT) * 0.8 + lowL.run(brown(0) * BROWN_UNIT) * 0.5) * ampL * WIND_LEVEL).toFloat()
                out[2 * i + 1] = ((bandR.run(pink(1) * PINK_UNIT) * 0.8 + lowR.run(brown(1) * BROWN_UNIT) * 0.5) * ampR * WIND_LEVEL).toFloat()
            }
            GeneratedSound.OCEAN -> for (i in 0 until frames) {
                if (blockLeft == 0) oceanBlock()
                blockLeft--
                out[2 * i] = ((lowL.run(pink(0) * PINK_UNIT) * ampL + rumbleL.run(brown(0) * BROWN_UNIT) * 0.35) * OCEAN_LEVEL).toFloat()
                out[2 * i + 1] = ((lowR.run(pink(1) * PINK_UNIT) * ampR + rumbleR.run(brown(1) * BROWN_UNIT) * 0.35) * OCEAN_LEVEL).toFloat()
            }
        }
    }

    /** Wind: gusts move a band of pink noise up and down over a soft low body; one ear hears each gust a little later. */
    private fun windBlock() {
        blockLeft = BLOCK
        time += BLOCK.toDouble() / sampleRate
        fun g(t: Double) = gust.at(t).pow(1.6)
        val gl = g(time); val gr = g(time - 0.21)
        val wob = wobble.at(time) * 120
        bandL.bandPass(250 + 1100 * gl + wob, 1.4, sampleRate); bandR.bandPass(250 + 1100 * gr + wob, 1.4, sampleRate)
        lowL.lowPass(180 + 300 * gl, 0.7, sampleRate); lowR.lowPass(180 + 300 * gr, 0.7, sampleRate)
        ampL = 0.35 + 0.65 * gl; ampR = 0.35 + 0.65 * gr
    }

    /** Ocean: each swell rises and washes out; the wash opens up (brighter) at its crest. */
    private fun oceanBlock() {
        blockLeft = BLOCK
        val dt = BLOCK.toDouble() / sampleRate
        time += dt
        val e = ocean.smoothed(time, dt)
        envHistory[envPos] = e
        val er = envHistory[(envPos - 25 + envHistory.size) % envHistory.size] // other ear ~0.13 s later
        envPos = (envPos + 1) % envHistory.size
        lowL.lowPass(220 + 2600 * e.pow(1.5), 0.6, sampleRate); lowR.lowPass(220 + 2600 * er.pow(1.5), 0.6, sampleRate)
        ampL = 0.18 + 0.82 * e; ampR = 0.18 + 0.82 * er
    }

    /** Slowly wandering value in 0…1: three slow sines with random speeds and phases (never repeats exactly). */
    private class Wander(rateHz: Double, rnd: () -> Double) {
        private val f = DoubleArray(3) { rateHz * (0.6 + 0.4 * (rnd() + 1)) }
        private val p = DoubleArray(3) { PI * (rnd() + 1) }
        fun at(t: Double): Double {
            var s = 0.0
            for (k in 0..2) s += sin(2 * PI * f[k] * t + p[k])
            return (s / 3 + 1) / 2
        }
    }

    /** Waves every 7–12 s: a rise of 2.2–3.5 s, then a wash that fades over 2–3.5 s; smoothed. */
    private class Swells(private val rnd: () -> Double) {
        private class Wave(val start: Double, val rise: Double, val height: Double, val tau: Double)
        private val waves = ArrayDeque<Wave>()
        private var next = 0.0
        private var smooth = 0.0
        private fun between(a: Double, b: Double) = a + (b - a) * (rnd() + 1) / 2

        fun smoothed(t: Double, dt: Double): Double {
            while (t >= next) {
                waves.addLast(Wave(next, between(2.2, 3.5), between(0.6, 1.0), between(2.0, 3.5)))
                if (waves.size > 3) waves.removeFirst()
                next += between(7.0, 12.0)
            }
            var e = 0.0
            for (w in waves) {
                val tt = t - w.start
                val v = when {
                    tt < 0 -> 0.0
                    tt < w.rise -> w.height * sin(PI / 2 * tt / w.rise).pow(2)
                    else -> w.height * exp(-(tt - w.rise) / w.tau)
                }
                if (v > e) e = v
            }
            smooth += (e - smooth) * (1 - exp(-dt / 0.08))
            return smooth
        }
    }

    /** A two-pole filter (RBJ cookbook) whose settings can change while it runs. */
    private class Biquad {
        private var b0 = 1.0; private var b1 = 0.0; private var b2 = 0.0; private var a1 = 0.0; private var a2 = 0.0
        private var x1 = 0.0; private var x2 = 0.0; private var y1 = 0.0; private var y2 = 0.0

        fun lowPass(f: Double, q: Double, rate: Int) {
            val w0 = 2 * PI * f / rate; val al = sin(w0) / (2 * q); val c = cos(w0); val a0 = 1 + al
            b0 = (1 - c) / 2 / a0; b1 = (1 - c) / a0; b2 = b0; a1 = -2 * c / a0; a2 = (1 - al) / a0
        }

        fun bandPass(f: Double, q: Double, rate: Int) {
            val w0 = 2 * PI * f / rate; val al = sin(w0) / (2 * q); val c = cos(w0); val a0 = 1 + al
            b0 = al / a0; b1 = 0.0; b2 = -al / a0; a1 = -2 * c / a0; a2 = (1 - al) / a0
        }

        fun run(x: Double): Double {
            val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1; x1 = x; y2 = y1; y1 = y
            return y
        }
    }

    companion object {
        const val CARRIER_HZ = 200.0
        const val TONE_LEVEL = 0.18
        const val WHITE_LEVEL = 0.19
        const val PINK_LEVEL = 0.07
        const val BROWN_LEVEL = 2.2
        private const val PINK_UNIT = 1 / 1.757
        private const val BROWN_UNIT = 1 / 0.0575
        const val WIND_LEVEL = 0.47
        const val OCEAN_LEVEL = 0.37
        private const val BLOCK = 256
    }
}

/**
 * A decoded loop: interleaved stereo 16-bit samples at the player's rate, outside the Java heap.
 * It fills while [LoopDecoder] works, so playback starts after the first moment, not the whole file:
 * until [complete], reading stops at what's there (silence past it; decoding is far faster than
 * playback, so in practice it never catches up).
 */
class LoopPcm(internal val data: ShortBuffer, val capacity: Int) {
    @Volatile internal var available = 0
    @Volatile var complete = false
        internal set
    @Volatile var frames = 0
        internal set

    /** Copies [n] frames starting at [pos] into [out] as floats (wrapping once complete); returns the new position. */
    fun read(out: FloatArray, n: Int, pos: Int): Int {
        val done = complete
        val end = if (done) frames else available
        var p = pos
        for (i in 0 until n) {
            if (p >= end) {
                if (done && end > 0) p = 0
                else { out[2 * i] = 0f; out[2 * i + 1] = 0f; continue }
            }
            out[2 * i] = data.get(2 * p) / 32768f
            out[2 * i + 1] = data.get(2 * p + 1) / 32768f
            p++
        }
        return p
    }
}

/** Decodes any audio file Android can read into a [LoopPcm] (stereo, resampled to [rate]). */
object LoopDecoder {
    /**
     * Reads at most [maxSeconds] of [file]; [onStart] gets the loop as soon as it exists, so it can
     * play while the rest decodes. With [crossfadeSeconds] > 0, the end is blended into the start once
     * it's all there, so the loop has no seam (the user's own files; the nature loops are seamless).
     * False if nothing playable came out.
     */
    fun decode(file: File, rate: Int, maxSeconds: Int, crossfadeSeconds: Double, onStart: (LoopPcm) -> Unit): Boolean {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            ex.setDataSource(file.path)
            val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
                ?: return false
            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track)
            val maxFrames = maxSeconds * rate
            val durUs = if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION) else -1L
            val cap = if (durUs > 0) minOf(maxFrames.toLong(), durUs * rate / 1_000_000 + rate).toInt() else maxFrames
            val out = ByteBuffer.allocateDirect(cap * 4).order(ByteOrder.nativeOrder()).asShortBuffer()
            val pcm = LoopPcm(out, cap)
            codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
            codec.configure(fmt, null, null, 0)
            codec.start()
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var srcRate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var isFloat = false
            val rs = Resampler(rate)
            var written = 0
            var started = false
            var shorts = ShortArray(0)
            var floats = FloatArray(0)
            loop@ while (written < cap) {
                // Feed every free input buffer, then take whatever output is ready (barely waiting).
                while (!inputDone) {
                    val i = codec.dequeueInputBuffer(0)
                    if (i < 0) break
                    val n = ex.readSampleData(codec.getInputBuffer(i)!!, 0)
                    if (n < 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true }
                    else { codec.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance() }
                }
                val o = codec.dequeueOutputBuffer(info, if (inputDone) 5_000 else 1_000)
                when {
                    o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val f = codec.outputFormat
                        srcRate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        isFloat = f.containsKey(MediaFormat.KEY_PCM_ENCODING) && f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                    }
                    o >= 0 -> {
                        val b = codec.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder())
                        b.position(info.offset); b.limit(info.offset + info.size)
                        val bytesPerFrame = channels * if (isFloat) 4 else 2
                        val n = info.size / bytesPerFrame
                        // Bulk copy out of the codec's buffer, then convert in a tight loop.
                        if (isFloat) {
                            if (floats.size < n * channels) floats = FloatArray(n * channels)
                            b.asFloatBuffer().get(floats, 0, n * channels)
                        } else {
                            if (shorts.size < n * channels) shorts = ShortArray(n * channels)
                            b.asShortBuffer().get(shorts, 0, n * channels)
                        }
                        if (srcRate == rate) {
                            val m = minOf(n, cap - written)
                            for (k in 0 until m) {
                                val base = k * channels
                                val l: Short; val r: Short
                                if (isFloat) {
                                    l = (floats[base] * 32767).toInt().coerceIn(-32768, 32767).toShort()
                                    r = if (channels > 1) (floats[base + 1] * 32767).toInt().coerceIn(-32768, 32767).toShort() else l
                                } else {
                                    l = shorts[base]; r = if (channels > 1) shorts[base + 1] else l
                                }
                                out.put(2 * (written + k), l); out.put(2 * (written + k) + 1, r)
                            }
                            written += m
                        } else {
                            for (k in 0 until n) {
                                val base = k * channels
                                val l = if (isFloat) floats[base] else shorts[base] / 32768f
                                val r = if (channels > 1) (if (isFloat) floats[base + 1] else shorts[base + 1] / 32768f) else l
                                written = rs.push(l, r, srcRate, out, written, cap)
                                if (written >= cap) break
                            }
                        }
                        codec.releaseOutputBuffer(o, false)
                        pcm.available = written
                        // Half a second in: start playing it.
                        if (!started && written >= rate / 2) { started = true; onStart(pcm) }
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break@loop
                    }
                }
            }
            if (written < rate) return false // under a second: nothing to loop
            var frames = written
            val xf = (crossfadeSeconds * rate).toInt()
            if (xf > 0 && frames > xf * 4) {
                // The last xf frames fade out over the first xf, which fade in: the end flows into the start.
                frames -= xf
                for (i in 0 until xf) {
                    val t = i.toDouble() / xf * PI / 2
                    val a = sin(t); val bb = cos(t)
                    for (ch in 0..1) {
                        val v = out.get(2 * i + ch) * a + out.get(2 * (frames + i) + ch) * bb
                        out.put(2 * i + ch, v.toInt().coerceIn(-32768, 32767).toShort())
                    }
                }
            }
            pcm.frames = frames
            pcm.complete = true
            if (!started) onStart(pcm)
            return true
        } catch (e: Exception) {
            Log.w("FocusSound", "Couldn't decode ${file.name}", e)
            return false
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            ex.release()
        }
    }

    /** Linear-interpolation resampler, fed one frame at a time. */
    private class Resampler(private val rate: Int) {
        private var prevL = 0f; private var prevR = 0f
        private var t = 0.0
        private var first = true

        fun push(l: Float, r: Float, srcRate: Int, out: ShortBuffer, at: Int, cap: Int): Int {
            var w = at
            if (first) { prevL = l; prevR = r; first = false }
            val step = srcRate.toDouble() / rate
            while (t <= 1.0 && w < cap) {
                val ol = prevL + (l - prevL) * t; val orr = prevR + (r - prevR) * t
                out.put(2 * w, (ol * 32767).toInt().coerceIn(-32768, 32767).toShort())
                out.put(2 * w + 1, (orr * 32767).toInt().coerceIn(-32768, 32767).toShort())
                w++
                t += step
            }
            t -= 1.0
            prevL = l; prevR = r
            return w
        }
    }
}

/** One layer to play: a generated sound or a file to loop, at its own volume (0–1). */
data class PlayLayer(val id: String, val volume: Float, val generated: GeneratedSound?, val file: File?, val crossfade: Boolean = false)

/**
 * Mixes up to three layers with smooth fades (in, out, adding and removing layers), on its own
 * thread. Holds audio focus while it plays and reports when another app takes it or headphones are
 * unplugged ([Event]); it has already faded out by then. Call from the main thread.
 */
class FocusSoundPlayer(private val context: Context, private val onEvent: (Event) -> Unit) {
    enum class Event { LOST, LOST_FOR_NOW, REGAINED, UNPLUGGED }

    private class Spec(val layers: List<PlayLayer>, val beatHz: Int)

    @Volatile private var spec = Spec(emptyList(), 10)
    @Volatile private var volume = 0.6f
    @Volatile private var on = false
    private val lock = Any()
    private var thread: Thread? = null
    private val main = Handler(Looper.getMainLooper())
    private val audio = context.getSystemService(AudioManager::class.java)
    private var hasFocus = false
    private var noisyRegistered = false

    // Decoded loops by file path; decoding runs on its own thread so the audio never waits.
    private val loops = ConcurrentHashMap<String, LoopPcm>()
    private val failed = ConcurrentHashMap.newKeySet<String>()
    private val loading = ConcurrentHashMap.newKeySet<String>()
    // One thread per sound being decoded (up to the 3 in a mix + one leaving), so a new sound never waits for another.
    private val decoder = Executors.newFixedThreadPool(4) { r -> Thread(r, "FocusSoundDecode") }
    @Volatile private var rate = 48000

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

    /** Starts (or changes) the mix at master [vol] (0–1). False if Android didn't give us audio focus. */
    fun play(layers: List<PlayLayer>, beatHz: Int, vol: Float): Boolean {
        if (!hasFocus) {
            if (audio.requestAudioFocus(focusRequest) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return false
            hasFocus = true
        }
        if (!noisyRegistered) {
            ContextCompat.registerReceiver(context, noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED)
            noisyRegistered = true
        }
        rate = nativeRate()
        layers.mapNotNull { l -> l.file?.let { it to l.crossfade } }.forEach { (f, xf) -> load(f, xf) }
        spec = Spec(layers, beatHz)
        // Loops no longer in the mix are let go (memory freed) once their fade-out is over.
        main.removeCallbacks(evict)
        main.postDelayed(evict, ((LAYER_FADE_S + 0.5f) * 1000).toLong())
        volume = vol
        synchronized(lock) {
            on = true
            if (thread == null) thread = Thread(::run, "FocusSound").also { it.start() }
        }
        return true
    }

    fun setVolume(vol: Float) { volume = vol }

    private val evict = Runnable {
        val keep = spec.layers.mapNotNull { it.file?.path }.toSet()
        loops.keys.retainAll(keep)
    }

    /** Fades out and gives audio focus back. */
    fun stop() {
        fadeOut()
        releaseFocus()
        // Nothing to play for a while: free the decoded loops once faded out.
        main.removeCallbacks(freeAll)
        main.postDelayed(freeAll, ((FADE_S + 1f) * 1000).toLong())
    }

    private val freeAll = Runnable { if (!on) loops.clear() }

    /** Fades out but keeps audio focus (so Android tells us when we may play again). */
    fun fadeOut() { on = false }

    /** Forgets a decoded file (deleted or replaced). */
    fun forget(file: File) { loops.remove(file.path); failed.remove(file.path) }

    private fun load(file: File, crossfade: Boolean) {
        val key = file.path
        if (loops.containsKey(key) || key in failed || !loading.add(key)) return
        val r = rate
        decoder.execute {
            val t0 = android.os.SystemClock.elapsedRealtime()
            // The loop joins the mix after its first half second; the rest decodes while it plays.
            val ok = LoopDecoder.decode(file, r, if (crossfade) OWN_MAX_SECONDS else NATURE_MAX_SECONDS, if (crossfade) 3.0 else 0.0) { pcm ->
                loops[key] = pcm
                Log.d(TAG, "${file.name}: playing after ${android.os.SystemClock.elapsedRealtime() - t0} ms")
            }
            if (!ok) { loops.remove(key); failed.add(key) }
            else Log.d(TAG, "${file.name}: decoded in ${android.os.SystemClock.elapsedRealtime() - t0} ms")
            loading.remove(key)
        }
    }

    private fun releaseFocus() {
        if (hasFocus) { audio.abandonAudioFocusRequest(focusRequest); hasFocus = false }
        if (noisyRegistered) { runCatching { context.unregisterReceiver(noisy) }; noisyRegistered = false }
    }

    private fun nativeRate() = AudioTrack.getNativeOutputSampleRate(AudioManager.STREAM_MUSIC).takeIf { it in 8000..192000 } ?: 48000

    /** A layer on the mixing thread: its source, position and current gain. */
    private class Voice(val synth: FocusSynth?, val path: String?) {
        var pos = 0
        var gain = 0f
    }

    private fun run() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        val rate = nativeRate()
        val format = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(rate)
            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build()
        val min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT)
        val track = runCatching {
            AudioTrack.Builder().setAudioAttributes(ATTRS).setAudioFormat(format)
                .setBufferSizeInBytes(maxOf(min * 2, rate / 5 * 8)).setTransferMode(AudioTrack.MODE_STREAM).build()
        }.onFailure { Log.w(TAG, "No audio output", it) }.getOrNull()
        if (track == null) { synchronized(lock) { thread = null; on = false }; return }
        val voices = HashMap<String, Voice>()
        val frames = 512
        val buf = FloatArray(frames * 2)
        val tmp = FloatArray(frames * 2)
        val master = 1f / (rate * FADE_S)
        val layerStep = 1f / (rate * LAYER_FADE_S)
        var gain = 0f
        try {
            track.play()
            while (true) {
                val s = spec
                // New layers start silent and fade in; generated ones at once, files once decoded.
                for (l in s.layers) if (l.id !in voices) {
                    when {
                        l.generated != null -> voices[l.id] = Voice(FocusSynth(rate, l.generated), null)
                        l.file != null && loops.containsKey(l.file.path) -> voices[l.id] = Voice(null, l.file.path)
                    }
                }
                java.util.Arrays.fill(buf, 0f)
                val it = voices.entries.iterator()
                while (it.hasNext()) {
                    val (id, v) = it.next()
                    val layer = s.layers.firstOrNull { it.id == id }
                    val target = if (layer != null) layer.volume * layer.volume else 0f
                    if (layer == null && v.gain <= 0f) { it.remove(); continue }
                    if (v.synth != null) {
                        v.synth.beatHz = s.beatHz
                        v.synth.fill(tmp, frames)
                    } else {
                        val pcm = loops[v.path!!]
                        if (pcm == null) { it.remove(); continue }
                        v.pos = pcm.read(tmp, frames, v.pos)
                    }
                    var g = v.gain
                    for (i in 0 until frames) {
                        g = when {
                            g < target -> minOf(target, g + layerStep)
                            g > target -> maxOf(target, g - layerStep)
                            else -> g
                        }
                        buf[2 * i] += tmp[2 * i] * g
                        buf[2 * i + 1] += tmp[2 * i + 1] * g
                    }
                    v.gain = g
                }
                val target = if (on) volume * volume else 0f
                for (i in 0 until frames) {
                    gain = when {
                        gain < target -> minOf(target, gain + master)
                        gain > target -> maxOf(target, gain - master)
                        else -> gain
                    }
                    buf[2 * i] = FocusMix.soften(buf[2 * i] * gain)
                    buf[2 * i + 1] = FocusMix.soften(buf[2 * i + 1] * gain)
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
        private const val LAYER_FADE_S = 0.8f
        /** The user's own files: only this much is decoded and looped (memory: ~11.5 MB a minute). */
        const val OWN_MAX_SECONDS = 300
        private const val NATURE_MAX_SECONDS = 300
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
