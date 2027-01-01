package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.ui.BarLayout
import io.github.parthkinkar.openink.ui.BarPlace
import io.github.parthkinkar.openink.ui.LeftBarStandard
import io.github.parthkinkar.openink.ui.RightBarStandard
import io.github.parthkinkar.openink.ui.SelectionBarStandard
import io.github.parthkinkar.openink.ui.ShapeBarStandard
import io.github.parthkinkar.openink.ui.ToolBarStandard
import io.github.parthkinkar.openink.ui.dropBefore
import io.github.parthkinkar.openink.ui.groupStarts
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BarLayoutTest {
    private val l = BarLayout(listOf("a", "b", "c"), listOf("x", "y"))

    @Test fun `a button moves between the bar, the menu and what's hidden`() {
        assertEquals(BarLayout(listOf("a", "y", "b", "c"), listOf("x")), l.moved("y", BarPlace.BAR, before = "b"))
        assertEquals(BarLayout(listOf("a", "b", "c", "x"), listOf("y")), l.moved("x", BarPlace.BAR))
        assertEquals(BarLayout(listOf("b", "c"), listOf("x", "y", "a")), l.moved("a", BarPlace.MENU))
        val hidden = l.moved("b", BarPlace.HIDDEN)
        assertEquals(BarLayout(listOf("a", "c"), listOf("x", "y"), listOf("b")), hidden)
        assertEquals(BarPlace.HIDDEN, hidden.placeOf("b"))
        assertEquals(BarLayout(listOf("a", "c"), listOf("x", "y", "b")), hidden.moved("b", BarPlace.MENU))
    }

    @Test fun `within the bar it changes places`() {
        assertEquals(listOf("c", "a", "b"), l.moved("c", BarPlace.BAR, before = "a").bar)
        assertEquals(listOf("b", "c", "a"), l.moved("a", BarPlace.BAR).bar)
        assertEquals(l, l.moved("b", BarPlace.BAR, before = "b"))
        assertEquals("a place that's gone is the end", listOf("b", "c", "a"), l.moved("a", BarPlace.BAR, before = "?").bar)
    }

    @Test fun `new buttons show up and old ones go away`() {
        val saved = BarLayout(listOf("x", "a", "gone"), listOf("b", "a"), listOf("y"))
        assertEquals(BarLayout(listOf("x", "a", "c"), listOf("b", "new"), listOf("y")), saved.completed(BarLayout(listOf("a", "b", "c"), listOf("x", "y", "new"))))
    }

    @Test fun `it survives a restart`() {
        val arranged = SelectionBarStandard.moved("lock", BarPlace.BAR, before = "copy").moved("colour", BarPlace.MENU).moved("shot", BarPlace.HIDDEN)
        assertEquals(arranged, BarLayout.read(JSONObject(arranged.toJson().toString()))?.completed(SelectionBarStandard))
        assertNull(BarLayout.read(null))
    }

    @Test fun `broken saved values fall back to standard`() {
        assertNull(BarLayout.read(JSONObject("{}")))
        assertNull(BarLayout.read(JSONObject("""{"garbage": true}""")))
        assertNull(BarLayout.read(JSONObject("""{"bar": "oops", "menu": 42}""")))
        val partial = BarLayout.read(JSONObject("""{"bar": ["copy", "unknown_old"], "menu": "broken"}"""))
        assertEquals(
            SelectionBarStandard.completed(SelectionBarStandard).let { std ->
                BarLayout(listOf("copy") + (std.bar - "copy"), std.menu, std.hidden)
            },
            partial?.completed(SelectionBarStandard),
        )
    }

    @Test fun `every button is in one place`() {
        for (s in listOf(SelectionBarStandard, ShapeBarStandard, LeftBarStandard, RightBarStandard, ToolBarStandard)) (s.bar + s.menu + s.hidden).let { assertEquals(it.size, it.toSet().size) }
    }

    @Test fun `the toolbar follows the order and the hidden tools in Settings`() {
        val t = BarLayout(listOf("undo", "a", "redo", "b", "c"), listOf("d"))
        // What isn't a tool stays where it was put.
        assertEquals(BarLayout(listOf("undo", "c", "redo", "a"), listOf("d"), listOf("b")), t.withTools(listOf("d", "c", "b", "a"), setOf("b")))
        // Shown again, and new to the arrangement.
        assertEquals(BarLayout(listOf("undo", "a", "redo", "b", "c", "e"), listOf("d")), t.moved("b", BarPlace.HIDDEN).withTools(listOf("a", "b", "c", "d", "e"), emptySet()))
        assertEquals(t, t.withTools(listOf("a", "b", "c", "d"), emptySet()))
    }

    @Test fun `a line where another group starts, and none once they're mixed`() {
        assertEquals(listOf(false, false, true, true), groupStarts(listOf(1, 1, 2, 3)))
        assertEquals(listOf(false, false, false, false), groupStarts(listOf(1, 2, 1, 2)))
        assertEquals(emptyList<Boolean>(), groupStarts(emptyList()))
    }

    @Test fun `dropped before the first button whose middle is further on`() {
        val spots = listOf("a" to 10f, "b" to 30f)
        assertEquals("a", dropBefore(5f, spots)); assertEquals("b", dropBefore(10f, spots)); assertNull(dropBefore(31f, spots))
    }
}
