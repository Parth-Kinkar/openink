package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.audio.Recording
import io.github.parthkinkar.openink.canvas.Stretch
import io.github.parthkinkar.openink.canvas.ObjectEraser
import io.github.parthkinkar.openink.canvas.PageResizeContent
import io.github.parthkinkar.openink.canvas.RecordingMarks
import io.github.parthkinkar.openink.model.RecordingMarkElement
import io.github.parthkinkar.openink.model.TargetType
import io.github.parthkinkar.openink.storage.ElementCodec
import io.github.parthkinkar.openink.storage.LibraryClean
import io.github.parthkinkar.openink.storage.ResizeObjectIntegrity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Recordings placed on a page. */
class RecordingMarksTest {
    private val pill = RecordingMarkElement("p", 100f, 50f, 80f, 18f, 0f, "rec-1", "Another \"example\"", 134_000, layerId = "notes")
    private fun rec(id: String, name: String) = Recording(id, name, 0, 134_000)

    @Test fun survivesSavingAndMayBeOnAResizedPage() {
        val turned = pill.copy(rotation = 30f, locked = true)
        val text = ElementCodec.encode(listOf(pill, turned.copy(id = "q")))
        val back = ElementCodec.decode(text)
        assertEquals(listOf(pill, turned.copy(id = "q")), back)
        assertTrue(ResizeObjectIntegrity.verified(text, back))
        assertEquals(pill.copy(cx = 130f, cy = 40f), PageResizeContent.translate(pill, 30f, -10f))
    }

    @Test fun greyOnlyWithoutItsRecording() {
        val copy = pill.copy(id = "elsewhere")
        RecordingMarks.learn(listOf(pill), listOf(rec("rec-1", "Renamed")))
        RecordingMarks.learn(listOf(copy), emptyList())
        assertFalse(RecordingMarks.isGone(pill))
        assertTrue(RecordingMarks.isGone(copy))
        assertEquals("Renamed", RecordingMarks.nameOf(pill))
        RecordingMarks.learn(listOf(pill), emptyList())
        assertTrue(RecordingMarks.isGone(pill))
        RecordingMarks.forget("rec-1")
        assertFalse(RecordingMarks.isKnown("rec-1"))
        assertEquals(pill.name, RecordingMarks.nameOf(pill))
    }

    @Test fun growsToTheRightOfItsMicrophone() {
        val (x, y) = RecordingMarks.moved(100f, 50f, 90f, 10f)
        assertEquals(100f, x, 0.01f)
        assertEquals(60f, y, 0.01f)
    }

    @Test fun keepsItsShapeWhenStretched() {
        val e = Stretch.element(pill, 2f, 1f, 200f, 50f) as RecordingMarkElement
        assertEquals(pill.width / pill.height, e.width / e.height, 0.01f)
    }

    @Test fun theEraserTakesItAnywhereOnIt() {
        assertEquals(TargetType.LINKS, TargetType.of(pill))
        assertTrue(TargetType.erasable(pill))
        assertTrue(ObjectEraser.touches(pill, 130f, 30f, 130f, 70f, 1f))
        assertFalse(ObjectEraser.touches(pill, 150f, 30f, 150f, 70f, 1f))
    }

    @Test fun staysOutOfTheStickerLibrary() = assertEquals(emptyList<Any>(), LibraryClean.elements(listOf(pill)))
}
