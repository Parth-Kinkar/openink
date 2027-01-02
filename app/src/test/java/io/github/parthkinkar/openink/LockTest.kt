package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.canvas.InkLayerBlock
import io.github.parthkinkar.openink.canvas.InkLockBlock
import io.github.parthkinkar.openink.model.*
import io.github.parthkinkar.openink.storage.ElementCodec
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

/** Locked objects and ink are still locked when a notebook is opened again. */
class LockTest {
    private val everything: List<Element> = listOf(
        ImageElement("p", 50f, 50f, 40f, 40f, 0f, "a.png"), TextElement("x", 50f, 50f, 40f, 20f, 0f, "words", 12f, 0),
        ShapeElement("s", 50f, 50f, 40f, 40f, 0f, ShapeKind.RECTANGLE, 0, 1f, null), TapeElement("k", 50f, 50f, 40f, 10f, 0f, 0xFFFFD43B.toInt(), TapePattern.SOLID),
        StickyElement("n", 50f, 50f, 40f, 40f, 0f, "hi", 12f, 0, 0), TableElement("t", 100f, 100f, 100f, 60f, 0f, listOf(50f, 50f), listOf(30f, 30f), List(4) { TableCell("$it") }),
        PdfPageElement("f", 50f, 50f, 40f, 40f, 0f, "a.pdf", 0), TaskMarkElement("d", 50f, 50f, 20f, 20f, 0f, "task", 12f), LinkMarkElement("l", 50f, 50f, 20f, 20f, 0f, "nb", null, 15f),
        io.github.parthkinkar.openink.model.RecordingMarkElement("r", 50f, 50f, 80f, 18f, 0f, "rec", "Lecture", 65_000),
    )

    @Test fun lockedThingsAreSavedLocked() {
        val locked = everything.map { it.withLock(true) }
        assertTrue(locked.all { it.locked }); assertEquals(everything, locked.map { it.withLock(false) })
        assertEquals(locked, ElementCodec.decode(ElementCodec.encode(locked))); assertEquals(everything, ElementCodec.decode(ElementCodec.encode(everything)))
        assertFalse("nothing is added for the rest", "locked" in ElementCodec.encode(everything))
    }

    @Test fun lockedInkIsSavedLocked() {
        fun file(vararg locked: Boolean) = ByteArrayOutputStream().also { InkLockBlock.write(DataOutputStream(it), locked.toList()) }.toByteArray()
        fun read(bytes: ByteArray) = InkLockBlock.read(DataInputStream(ByteArrayInputStream(bytes)))
        assertEquals(setOf(1, 3), read(file(false, true, false, true))); assertEquals("no trace of it otherwise", 0, file(false, false).size)
        assertEquals(emptySet<Int>(), read(ByteArray(0)))
        assertEquals("cut off", setOf(1), read(file(false, true, false, true).dropLast(4).toByteArray()))
        val other = DataInputStream(ByteArrayInputStream(byteArrayOf(1, 2, 3, 4, 5)))
        assertEquals(emptySet<Int>(), InkLockBlock.read(other)); assertEquals("what isn't it stays to be read", 1, other.read())
    }

    @Test fun layersAndLocksFollowEachOther() {
        val extra = "b2b9f0a4-1111-4222-8333-444455556666"
        fun file(layers: List<String?>, locked: List<Boolean>) = ByteArrayOutputStream().also {
            val out = DataOutputStream(it); InkLayerBlock.write(out, layers); InkLockBlock.write(out, locked)
        }.toByteArray()
        fun read(bytes: ByteArray) = DataInputStream(ByteArrayInputStream(bytes)).let { InkLayerBlock.read(it, 3) to InkLockBlock.read(it) }
        assertEquals(mapOf(1 to extra) to setOf(0, 1), read(file(listOf(null, extra, null), listOf(true, true, false))))
        assertEquals("only locks", emptyMap<Int, String>() to setOf(2), read(file(List(3) { null }, listOf(false, false, true))))
        assertEquals("only layers", mapOf(1 to extra) to emptySet<Int>(), read(file(listOf(null, extra, null), List(3) { false })))
    }
}
