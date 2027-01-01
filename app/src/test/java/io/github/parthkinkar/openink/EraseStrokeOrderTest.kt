package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.canvas.EraseStrokeOrder
import io.github.parthkinkar.openink.model.LayerHistory
import org.junit.Assert.*
import org.junit.Test

class EraseStrokeOrderTest {
    @Test fun wholeEraseUndoKeepsPaintOrderSoResizeUndoCanMatchItsSnapshot() {
        val resized = listOf("bottom", "middle", "top")
        val now = resized.toMutableList()
        val order = EraseStrokeOrder<String>()
        val gone = listOf("bottom","top")
        for (stroke in gone) { order.note("page",now); now.remove(stroke) }
        assertEquals(listOf("middle"), now)
        LayerHistory.restore(now,gone,order.positions("page",gone)::get)
        assertEquals(resized,now)
    }

    @Test fun partialEraseUndoAndRedoKeepOnlyFinalPiecesInTheirOwnOrder() {
        val before = listOf("a","b","c","d")
        val live = before.toMutableList()
        val order = EraseStrokeOrder<String>()
        order.note("page",live)
        live.remove("b"); live.addAll(1,listOf("b1","b2"))
        // A later sample removes b1 and cuts b2 again. Intermediate pieces are not history originals.
        order.note("page",live)
        live.remove("b1"); live.remove("b2"); live.addAll(1,listOf("b3","b4"))
        val gone = listOf("b")
        val added = listOf("b3","b4")
        val after = live.toList()
        val goneAt = order.positions("page",gone)
        val addedAt = EraseStrokeOrder.after(live,added)
        live.removeAll(added.toSet())
        LayerHistory.restore(live,gone,goneAt::get)
        assertEquals(before,live)
        live.removeAll(gone.toSet())
        LayerHistory.restore(live,added,addedAt::get)
        assertEquals(after,live)
        assertEquals(mapOf("b3" to 1,"b4" to 2),addedAt)
    }

    @Test fun regionOrdersIndependentAndRollbackClearsEarlierCapture() {
        val order = EraseStrokeOrder<String>()
        order.note("one",listOf("a","b"))
        order.note("two",listOf("b","a"))
        assertEquals(mapOf("a" to 0),order.positions("one",listOf("a")))
        assertEquals(mapOf("a" to 1),order.positions("two",listOf("a")))
        order.clear()
        order.note("one",listOf("b","a"))
        assertEquals(mapOf("a" to 1),order.positions("one",listOf("a")))
        assertEquals(emptyMap<String,Int>(),order.positions("two",listOf("a")))
    }
}
