package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.canvas.NightMode
import io.github.parthkinkar.openink.canvas.StickyFold
import io.github.parthkinkar.openink.focus.FocusPhaseKind
import io.github.parthkinkar.openink.focus.FocusRun
import io.github.parthkinkar.openink.focus.FocusSettings
import io.github.parthkinkar.openink.focus.FocusState
import io.github.parthkinkar.openink.focus.FocusTimer
import io.github.parthkinkar.openink.model.StickyElement
import io.github.parthkinkar.openink.storage.ElementCodec
import io.github.parthkinkar.openink.sync.DeletedWhileOff
import io.github.parthkinkar.openink.sync.SyncState
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2.13.0: foldable notes, night colours of filled objects, the finished focus timer, deletes while sync is off. */
class PolishBatchTest {
    private fun argb(hex: Long) = (0xFF000000 or hex).toInt()
    private fun note(rotation: Float = 0f) = StickyElement(
        "n", 200f, 300f, 180f, 220f, rotation, "Hello", 16f, argb(0x1B1B1F), argb(0xFFE08A), baseHeight = 180f,
    )

    private fun assertSame(a: StickyElement, b: StickyElement) {
        assertEquals(a.cx, b.cx, 0.01f); assertEquals(a.cy, b.cy, 0.01f)
        assertEquals(a.width, b.width, 0.01f); assertEquals(a.height, b.height, 0.01f)
        assertEquals(a.copy(cx = 0f, cy = 0f, width = 0f, height = 0f), b.copy(cx = 0f, cy = 0f, width = 0f, height = 0f))
    }

    // ---- Folding ------------------------------------------------------------------------------

    @Test fun foldingKeepsTheCornerAndOpensToTheSameNote() {
        for (turn in listOf(0f, 30f, 90f, -135f)) {
            val open = note(turn)
            val folded = open.fold()
            assertTrue(folded.folded)
            assertEquals(StickyElement.MARKER_SIZE, folded.width, 0f)
            assertEquals(open.topLeft().first, folded.topLeft().first, 0.01f)
            assertEquals(open.topLeft().second, folded.topLeft().second, 0.01f)
            assertSame(open, folded.opened())
        }
    }

    @Test fun resizingAFoldedNoteScalesTheNoteNotTheMarker() {
        val folded = note().fold()
        val bigger = folded.placed(folded.cx, folded.cy, folded.width * 2, folded.height * 2, 0f)
        assertEquals(StickyElement.MARKER_SIZE, bigger.width, 0f)
        val open = bigger.opened()
        assertEquals(360f, open.width, 0.01f)
        assertEquals(32f, open.fontSize, 0.01f)
    }

    @Test fun foldedNotesAreSavedWithTheirOpenSize() {
        val folded = note(20f).fold()
        val text = ElementCodec.encode(listOf(folded))
        val stored = JSONObject(text).getJSONArray("elements").getJSONObject(0)
        assertEquals(180.0, stored.getDouble("w"), 0.01) // what older versions read: the open note
        val back = ElementCodec.decode(text).single() as StickyElement
        assertTrue(back.folded)
        assertSame(folded.opened(), back.opened())
    }

    @Test fun exportsShowFoldedNotesOpen() {
        val shown = StickyFold.opened(listOf(note().fold())).single() as StickyElement
        assertFalse(shown.folded)
        assertEquals(180f, shown.width, 0.01f)
    }

    @Test fun onlyTheButtonFoldsAnOpenNote() {
        val n = note()
        assertTrue(StickyFold.hits(n, 200f + 82f, 300f - 102f, 0f))
        assertFalse(StickyFold.hits(n, 200f, 300f, 3f))
        assertFalse(StickyFold.hits(n, 200f - 82f, 300f - 102f, 3f))
        val f = n.fold()
        assertTrue(StickyFold.hits(f, f.cx, f.cy, 0f))
    }

    // ---- Night colours ------------------------------------------------------------------------

    private fun lum(c: Int): Double {
        fun l(v: Int) = (v / 255.0).let { if (it <= 0.04045) it / 12.92 else Math.pow((it + 0.055) / 1.055, 2.4) }
        return 0.2126 * l(c shr 16 and 0xFF) + 0.7152 * l(c shr 8 and 0xFF) + 0.0722 * l(c and 0xFF)
    }

    private fun contrast(a: Int, b: Int) = (maxOf(lum(a), lum(b)) + 0.05) / (minOf(lum(a), lum(b)) + 0.05)

    @Test fun aYellowNoteStaysYellowButDarker() {
        val shown = NightMode.fill(argb(0xFFE08A))
        val r = shown shr 16 and 0xFF; val g = shown shr 8 and 0xFF; val b = shown and 0xFF
        assertTrue("r $r g $g b $b", r > g && g > b && r in 150..200)
        assertEquals(0xE0 / 255.0, g / r.toDouble(), 0.02)
    }

    @Test fun textStaysReadableOnEveryPaletteColour() {
        for (fill in listOf(0xE6E6E6L, 0xFFB3A7L, 0xFFD3A8L, 0xFFE08AL, 0xBDEBB8L, 0xB5EFE4L, 0xADD8FFL, 0xD9C8FFL, 0xFFBCDCL, 0xFFFFFFL)) {
            val f = argb(fill)
            val c = contrast(NightMode.onFill(argb(0x1B1B1F), f), NightMode.fill(f))
            assertTrue("fill %06X: %.1f".format(fill, c), c > 5.0)
        }
    }

    @Test fun darkFillsStayAndWhiteTurnsIntoPaper() {
        assertEquals(argb(0x3B5BDB), NightMode.fill(argb(0x3B5BDB)))
        assertTrue(lum(NightMode.fill(argb(0xFFFFFF))) < 0.02)
        assertTrue(lum(NightMode.fill(argb(0x101010))) > 0.3) // black would vanish on the night page
    }

    // ---- Focus timer --------------------------------------------------------------------------

    @Test fun aFinishedPhaseClearsAfterAnHour() {
        val s = FocusSettings()
        val done = FocusState(run = FocusRun.FOCUS_DONE, done = 2, endedAt = 1000)
        assertEquals(done, FocusTimer.expire(done, s, 1000 + FocusTimer.WAIT_MS - 1))
        val idle = FocusTimer.expire(done, s, 1000 + FocusTimer.WAIT_MS)
        assertEquals(FocusRun.IDLE, idle.run)
        assertEquals(FocusPhaseKind.FOCUS, idle.phase)
        assertEquals(2, idle.done) // the sessions still count
        val running = FocusState(run = FocusRun.RUNNING, endAt = 5)
        assertEquals(running, FocusTimer.expire(running, s, Long.MAX_VALUE))
    }

    // ---- Deletes while Drive sync is off --------------------------------------------------------

    @Test fun deletesSurviveDisconnectAndReconnect() {
        val st = SyncState("a@example.com").apply {
            pendingDeletes += "n1"
            deletedItems += "f1"
            syncedItems = setOf("f1", "f2", "f3")
            notebooks["n2"] = SyncState.Synced("z", null, 1, "1")
            notebooks["n3"] = SyncState.Synced("z", null, 1, "1")
        }
        // n2 and f2 are gone from the library too; n3 and f3 are still there.
        val kept = DeletedWhileOff.parse(DeletedWhileOff.from(st, setOf("n3"), setOf("f3")).toJson())
        assertFalse("Disconnect forgets the address", kept.toJson().toString().contains("example"))
        assertEquals(setOf("n1", "n2"), kept.notebooks)
        assertEquals(setOf("f1", "f2"), kept.items)

        val later = kept.copy(notebooks = kept.notebooks + "n3", items = kept.items + "f3")
        val again = SyncState("a@example.com").also { later.addTo(it, liveNotebooks = setOf("n1"), liveItems = emptySet()) }
        assertEquals(setOf("n2", "n3"), again.pendingDeletes.toSet())
        assertEquals(setOf("f1", "f2", "f3"), again.deletedItems.toSet())
        assertTrue(again.tombstones.containsAll(listOf("f1", "f2", "f3")))

        val other = SyncState("b@example.com").also { later.addTo(it, emptySet(), emptySet()) }
        assertTrue(other.pendingDeletes.isEmpty() && other.deletedItems.isEmpty())
    }
}
