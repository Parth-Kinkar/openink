package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.storage.PlaceTrails
import io.github.parthkinkar.openink.storage.Stop
import io.github.parthkinkar.openink.storage.Trail
import io.github.parthkinkar.openink.storage.ViewStates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

class PlaceTrailsTest {
    private fun at(page: Int, notebook: String = "n") = Stop(notebook, "id$page", page, ViewStates.ViewState("id$page", 1f, 2f, 1.5f))
    private fun Trail.jump(from: Int, to: Int, passing: Boolean = false, always: Boolean = false) =
        jumped(at(from), passing, always) { abs(it.page!! - to) < Trail.FAR }
    private fun pages(stops: List<Stop>) = stops.map { it.page }

    @Test fun backAndForwardAsInTheIssue() {
        // Page 1, jump to 80, swipe to 81, Back, Forward.
        var t = Trail().jump(1, 80)
        t = t.goneBack(at(81))
        assertEquals(listOf(81), pages(t.forward))
        assertTrue(t.back.isEmpty())
        t = t.goneForward(at(1))
        assertEquals(listOf(1), pages(t.back))
        assertTrue(t.forward.isEmpty())
    }

    @Test fun placesPassedByAreNoStops() {
        val t = Trail().jump(1, 40).jump(40, 60, passing = true).jump(60, 80, passing = true)
        assertEquals(listOf(1), pages(t.back))
        // Stayed at 80, so that's one.
        assertEquals(listOf(1, 80), pages(t.jump(80, 10).back))
    }

    @Test fun backAtTheStartNeedsNoWayBack() {
        assertTrue(Trail().jump(1, 40).jump(40, 2, passing = true).isEmpty)
        assertEquals(listOf(7), pages(Trail().jump(7, 20).jump(20, 50).jump(50, 21, passing = true).back))
    }

    @Test fun shortJumpsLeaveOnlyALinksWayBack() {
        assertTrue(Trail().jump(10, 12).isEmpty)
        assertEquals(listOf(10), pages(Trail().jump(10, 13).back))
        assertEquals(listOf(10), pages(Trail().jump(10, 11, always = true).back))
        // And don't take the way forward away.
        val t = Trail().jump(1, 80).goneBack(at(80))
        assertEquals(t, t.jump(1, 2))
    }

    @Test fun aNewJumpEndsTheWayForward() {
        val t = Trail().jump(1, 80).goneBack(at(80)).jump(1, 30)
        assertEquals(listOf(1), pages(t.back))
        assertTrue(t.forward.isEmpty())
    }

    @Test fun onlySoManyAreKept() {
        var t = Trail()
        for (i in 0..50) t = t.jump(i * 10, i * 10 + 10)
        assertEquals(Trail.MOST, t.back.size)
        assertEquals(500, t.back.last().page)
    }

    @Test fun savedAndReadAgain() {
        val file = File.createTempFile("trails", ".json").apply { delete() }
        val t = Trail(listOf(at(1), at(5, notebook = "other"), at(9)), listOf(at(80)))
        PlaceTrails(file).put("n", t)
        val read = PlaceTrails(file)
        assertEquals(t.only { it.notebookId == "n" }, read.get("n"))
        // A canvas has no pages.
        val canvas = Trail(listOf(Stop("c", null, null, ViewStates.ViewState(null, -5f, 7f, 1f))))
        read.put("c", canvas)
        read.remove(listOf("n"))
        assertEquals(canvas, PlaceTrails(file).get("c"))
        assertTrue(PlaceTrails(file).get("n").isEmpty)
        file.delete()
    }

    @Test fun whatWasSavedComesBeforeALinkJustFollowed() {
        val link = Trail(listOf(at(3, notebook = "other")))
        assertEquals(listOf(1, 3), pages(Trail(listOf(at(1)), listOf(at(9))).then(link).back))
        assertEquals(listOf(9), pages(Trail(listOf(at(1)), listOf(at(9))).then(Trail()).forward))
    }
}
