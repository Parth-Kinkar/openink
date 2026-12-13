package io.github.parthkinkar.openink.focus

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

class FocusSoundTest {
    private val rate = 48000

    /** RMS (dBFS) and peak of [seconds] of [sound], after two seconds to settle. */
    private fun measure(sound: GeneratedSound, seconds: Int = 4, beat: Int = 10): Pair<Double, Float> {
        val synth = FocusSynth(rate, sound)
        synth.beatHz = beat
        val buf = FloatArray(1024)
        repeat(rate * 2 / 512) { synth.fill(buf, 512) }
        var sum = 0.0; var n = 0; var peak = 0f
        repeat(rate * seconds / 512) {
            synth.fill(buf, 512)
            buf.forEach { v -> sum += v * v; n++; peak = maxOf(peak, abs(v)) }
        }
        return 20 * log10(sqrt(sum / n)) to peak
    }

    @Test
    fun everySoundIsAboutAsLoudAndNeverClips() {
        val levels = GeneratedSound.entries.associateWith { measure(it, if (it == GeneratedSound.WIND || it == GeneratedSound.OCEAN) 60 else 4) }
        levels.forEach { (s, l) -> println("$s: ${"%.1f".format(l.first)} dBFS, peak ${"%.2f".format(l.second)}") }
        levels.forEach { (s, l) ->
            assertTrue("$s level ${l.first}", l.first in -21.0..-14.0)
            // Wind and ocean have rare peaks a little over full scale; the player's soft limit rounds them off.
            assertTrue("$s peak ${l.second}", l.second < if (s == GeneratedSound.WIND || s == GeneratedSound.OCEAN) 1.5f else 1f)
        }
    }

    @Test
    fun binauralEarsDifferByTheBeat() {
        // Count zero crossings per ear over 10 s: the right ear runs beatHz faster.
        val synth = FocusSynth(rate, GeneratedSound.BINAURAL)
        synth.beatHz = 14
        val buf = FloatArray(rate * 2 * 10)
        synth.fill(buf, rate * 10)
        fun crossings(ch: Int): Int {
            var c = 0
            for (i in 1 until rate * 10) if ((buf[2 * (i - 1) + ch] < 0) != (buf[2 * i + ch] < 0)) c++
            return c
        }
        assertEquals(FocusSynth.CARRIER_HZ, crossings(0) / 20.0, 0.5)
        assertEquals(FocusSynth.CARRIER_HZ + 14, crossings(1) / 20.0, 0.5)
    }

    @Test
    fun oceanSwells() {
        // Loudness per second should rise and fall (waves), not stay flat like the noises.
        val synth = FocusSynth(rate, GeneratedSound.OCEAN)
        val buf = FloatArray(rate * 2)
        val perSecond = (0 until 40).map { synth.fill(buf, rate); sqrt(buf.sumOf { (it * it).toDouble() } / buf.size) }.drop(5)
        assertTrue(perSecond.max() / perSecond.min() > 2.0)
    }

    @Test
    fun loopPlaysWhileDecodingThenWraps() {
        val data = java.nio.ShortBuffer.allocate(20)
        for (i in 0 until 10) { data.put(2 * i, (i * 1000).toShort()); data.put(2 * i + 1, (i * 1000).toShort()) }
        val pcm = LoopPcm(data, 10)
        pcm.available = 4
        val out = FloatArray(12)
        // Still decoding: frames 0–3, then silence, and the position waits at what's there.
        var pos = pcm.read(out, 6, 0)
        assertEquals(3000 / 32768f, out[6], 1e-6f)
        assertEquals(0f, out[8], 0f)
        assertEquals(4, pos)
        // Done (8 frames after a crossfade): reading wraps to the start.
        pcm.frames = 8; pcm.complete = true
        pos = pcm.read(out, 6, 6)
        assertEquals(6000 / 32768f, out[0], 1e-6f)
        assertEquals(0f, out[4], 0f) // frame 0
        assertEquals(1000 / 32768f, out[6], 1e-6f)
        assertEquals(4, pos)
    }

    @Test
    fun softLimitKeepsQuietSoundsAndNeverClips() {
        assertEquals(0.5f, FocusMix.soften(0.5f))
        assertEquals(-0.5f, FocusMix.soften(-0.5f))
        assertTrue(FocusMix.soften(3f) <= 1f)
        assertTrue(FocusMix.soften(-3f) >= -1f)
        assertTrue(FocusMix.soften(0.9f) in 0.7f..0.9f)
    }

    @Test
    fun mixTogglesUpToThree() {
        var m = emptyList<MixLayer>()
        for (id in listOf("rain", "brown", "cafe")) m = FocusMix.toggle(m, id).also { assertTrue(it.added) }.mix
        val full = FocusMix.toggle(m, "thunder")
        assertTrue(full.full)
        assertEquals(m, full.mix)
        val off = FocusMix.toggle(m, "brown")
        assertFalse(off.added)
        assertEquals(listOf("rain", "cafe"), off.mix.map { it.id })
        assertEquals(0.3f, FocusMix.setVolume(m, "cafe", 0.3f).first { it.id == "cafe" }.volume)
        assertEquals("Rain + Café", FocusMix.label(off.mix) { GeneratedSound.of(it)?.label ?: NatureSound.of(it)?.label })
        assertEquals(SoundSource.OWN, FocusMix.sourceOf("own:abc"))
        assertEquals(SoundSource.NATURE, FocusMix.sourceOf("rain"))
    }

    @Test
    fun soundSettingsSurviveSaving() {
        val s = FocusSettings(mix = listOf(MixLayer("pink", 0.4f), MixLayer("rain")), beatHz = 6, soundVolume = 0.35f, soundOpen = true)
        val back = FocusSettings.from(JSONObject(s.json().toString()))
        assertEquals(s, back)
        // 2.3.0 files: one "focusSound" becomes a mix of one; the alert "sound" switch is kept.
        val old = FocusSettings.from(JSONObject().put("sound", false).put("focusSound", "BROWN"))
        assertEquals(listOf(MixLayer("brown")), old.mix)
        assertEquals(false, old.alertSound)
        assertEquals(emptyList<MixLayer>(), FocusSettings.from(JSONObject().put("focusSound", "OFF")).mix)
        // Never more than three, no duplicates.
        val many = JSONArray().apply { listOf("a", "a", "b", "c", "d").forEach { put(JSONObject().put("id", it)) } }
        assertEquals(listOf("a", "b", "c"), FocusSettings.from(JSONObject().put("mix", many)).mix.map { it.id })
    }
}
