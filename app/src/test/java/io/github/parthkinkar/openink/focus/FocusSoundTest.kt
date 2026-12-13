package io.github.parthkinkar.openink.focus

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

class FocusSoundTest {
    private val rate = 48000

    /** RMS (dBFS) and peak of a few seconds of [sound], after a second to settle. */
    private fun measure(sound: FocusSound, beat: Int = 10): Pair<Double, Float> {
        val synth = FocusSynth(rate)
        synth.spec = FocusSoundSpec(sound, beat)
        val buf = FloatArray(1024)
        repeat(rate / 512) { synth.fill(buf, 512) }
        var sum = 0.0; var n = 0; var peak = 0f
        repeat(rate * 4 / 512) {
            synth.fill(buf, 512)
            buf.forEach { v -> sum += v * v; n++; peak = maxOf(peak, abs(v)) }
        }
        return 20 * log10(sqrt(sum / n)) to peak
    }

    @Test
    fun everySoundIsAboutAsLoudAndNeverClips() {
        val levels = FocusSound.entries.filter { it != FocusSound.OFF }.associateWith { measure(it) }
        levels.forEach { (s, l) -> println("$s: ${"%.1f".format(l.first)} dBFS, peak ${"%.2f".format(l.second)}") }
        levels.forEach { (s, l) ->
            assertTrue("$s level ${l.first}", l.first in -21.0..-15.0)
            assertTrue("$s peak ${l.second}", l.second < 1f)
        }
    }

    @Test
    fun offIsSilent() {
        val synth = FocusSynth(rate)
        val buf = FloatArray(200) { 1f }
        synth.fill(buf, 100)
        assertTrue(buf.all { it == 0f })
    }

    @Test
    fun binauralEarsDifferByTheBeat() {
        // Count zero crossings per ear over 10 s: the right ear runs beatHz faster.
        val synth = FocusSynth(rate)
        synth.spec = FocusSoundSpec(FocusSound.BINAURAL, 14)
        val buf = FloatArray(rate * 2 * 10)
        synth.fill(buf, rate * 10)
        fun crossings(ch: Int): Int {
            var c = 0
            for (i in 1 until rate * 10) if ((buf[2 * (i - 1) + ch] < 0) != (buf[2 * i + ch] < 0)) c++
            return c
        }
        val l = crossings(0) / 20.0
        val r = crossings(1) / 20.0
        assertEquals(FocusSynth.CARRIER_HZ, l, 0.5)
        assertEquals(FocusSynth.CARRIER_HZ + 14, r, 0.5)
    }

    @Test
    fun soundSettingsSurviveSaving() {
        val s = FocusSettings(sound = FocusSound.PINK, beatHz = 6, soundVolume = 0.35f, soundOpen = true)
        val back = FocusSettings.from(JSONObject(s.json().toString()))
        assertEquals(s, back)
        // Older files without the new keys keep the defaults (and the alert "sound" switch).
        val old = FocusSettings.from(JSONObject().put("sound", false))
        assertEquals(FocusSound.OFF, old.sound)
        assertEquals(false, old.alertSound)
    }
}
