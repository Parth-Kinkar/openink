package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.audio.InkMark
import io.github.parthkinkar.openink.audio.InkMarkBlock
import io.github.parthkinkar.openink.audio.InkPlayback
import io.github.parthkinkar.openink.audio.Recording
import io.github.parthkinkar.openink.audio.RecordingIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

class RecordingTest {
    private fun bytes(marks: List<InkMark?>) = ByteArrayOutputStream().also { InkMarkBlock.write(DataOutputStream(it), marks) }.toByteArray()
    private fun read(b: ByteArray) = InkMarkBlock.read(DataInputStream(ByteArrayInputStream(b)))

    @Test fun marksSurviveSaving() {
        val marks = listOf(null, InkMark("a", 5), InkMark("b", 4_000_000_000), null, InkMark("a", 9))
        assertEquals(mapOf(1 to marks[1], 2 to marks[2], 4 to marks[4]), read(bytes(marks)))
    }

    @Test fun pagesWithoutMarksStayAsTheyWere() {
        assertEquals(0, bytes(listOf(null, null)).size)
        assertTrue(read(ByteArray(0)).isEmpty())
    }

    @Test fun damagedMarksNeverThrow() {
        val good = bytes(listOf(InkMark("abc", 1), InkMark("d", 2)))
        for (n in good.indices) read(good.copyOf(n))
        val r = java.util.Random(1)
        repeat(3000) {
            val b = good.clone()
            repeat(3) { b[r.nextInt(b.size)] = r.nextInt().toByte() }
            read(b)
        }
    }

    @Test fun listSurvivesSavingAndRefusesOddIds() {
        val list = listOf(Recording("x-1", "Lecture \"3\"", 10, 20), Recording("y", "B", 1, 2))
        assertEquals(list, RecordingIndex.parse(RecordingIndex.write(list)))
        assertTrue(RecordingIndex.parse(RecordingIndex.write(listOf(Recording("../../a", "n", 1, 1)))).isEmpty())
        assertTrue(RecordingIndex.parse("{}").isEmpty())
    }

    @Test fun namesCountOn() {
        assertEquals("Recording 1", RecordingIndex.nextName(emptyList()))
        assertEquals("Recording 8", RecordingIndex.nextName(listOf(Recording("a", "Recording 7", 0, 0), Recording("b", "Physics", 0, 0), Recording("c", "Recording 2", 0, 0))))
    }

    @Test fun laterWritingIsPaleThenFull() {
        assertEquals(InkPlayback.PALE, InkPlayback.alpha(1000, 999))
        assertEquals(1f, InkPlayback.alpha(1000, 1000 + InkPlayback.FADE_MS))
        val steps = (0..InkPlayback.FADE_MS step 10).map { InkPlayback.alpha(1000, 1000 + it) }
        assertEquals(steps.sorted(), steps)
    }

    /** Every change in how strongly something is drawn must ask for a redraw, in both directions. */
    @Test fun redrawsWheneverSomethingChanges() {
        val r = java.util.Random(2)
        repeat(3000) {
            val times = LongArray(1 + r.nextInt(6)) { r.nextInt(5000).toLong() }.apply { sort() }
            val a = r.nextInt(6000).toLong()
            val b = (a + r.nextInt(1200) - 600).coerceAtLeast(0)
            if (times.any { InkPlayback.alpha(it, a) != InkPlayback.alpha(it, b) }) assertTrue(InkPlayback.changes(times, a, b))
        }
        assertFalse(InkPlayback.changes(longArrayOf(100, 9000), 2000, 3000))
    }

    @Test fun countsStrokesSoFar() {
        val t = longArrayOf(10, 20, 20, 30)
        assertEquals(listOf(0, 1, 3, 4), listOf(9L, 10L, 25L, 99L).map { InkPlayback.countUpTo(t, it) })
    }

    @Test fun aTapStartsAtTheWordsFirstStroke() {
        fun p(ms: Long, x: Float, y: Float = 0f) = InkPlayback.Piece(ms, x, y, x + 6, y + 10)
        val pieces = listOf(p(1000, 0f), p(1300, 8f), p(3000, 40f), p(3200, 48f), p(3500, 56f), p(9000, 64f), p(9100, 0f, 60f))
        assertEquals(3000, InkPlayback.wordStart(pieces, 4)) // not into the word before
        assertEquals(1000, InkPlayback.wordStart(pieces, 1))
        assertEquals(9000, InkPlayback.wordStart(pieces, 5)) // added much later
        assertEquals(9100, InkPlayback.wordStart(pieces, 6)) // another line
        assertEquals(0, InkPlayback.startFor(1000))
        assertEquals(6000, InkPlayback.startFor(9000))
    }

    @Test fun clocks() {
        assertEquals(listOf("0:00", "4:05", "1:02:09"), listOf(-5L, 245_900L, 3_729_000L).map(InkPlayback::clock))
    }
}
