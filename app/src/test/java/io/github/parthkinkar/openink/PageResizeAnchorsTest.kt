package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.storage.PlaceTrails
import io.github.parthkinkar.openink.storage.Stop
import io.github.parthkinkar.openink.storage.Trail
import io.github.parthkinkar.openink.storage.ViewStates
import org.junit.Assert.assertEquals
import org.junit.Test

class PageResizeAnchorsTest {
    @Test fun stopsMapViewportAnchorRatherThanMiddlePageAndPreserveBothDirections() {
        val view = ViewStates.ViewState("page", -2f, 90f, 1.75f, true, true)
        val own = Stop("book", "page-next", 1, view)
        val another = own.copy(notebookId = "other")
        val without = own.copy(view = null)
        val middleOnly = own.copy(pageId = "page", view = view.copy(regionKey = "page-before"))
        val original = Trail(listOf(own, another, middleOnly), listOf(without, own))
        val moved = own.copy(view = view.copy(x = 38f, y = 100f))
        val shifted = original.shiftPage("book", "page", 40f, 10f)
        assertEquals(Trail(listOf(moved, another, middleOnly), listOf(without, moved)), shifted)
        assertEquals(original, shifted.shiftPage("book", "page", -40f, -10f))
    }

    @Test fun localStorageRoundTripsShiftAndUndo() {
        val dir = kotlin.io.path.createTempDirectory("openink-resize-places").toFile()
        try {
            val viewsFile = dir.resolve("views.json")
            val trailsFile = dir.resolve("trails.json")
            val view = ViewStates.ViewState("page", 40f, 70f, 2f, true, true)
            val stop = Stop("book", "page", 0, view)
            val trail = Trail(listOf(stop), listOf(stop.copy(page = 1)))
            ViewStates(viewsFile).put("book", view)
            PlaceTrails(trailsFile).put("book", trail)
            ViewStates(viewsFile).shiftPage("book", "page", -10f, 100f)
            PlaceTrails(trailsFile).shiftPage("book", "page", -10f, 100f)
            assertEquals(view.copy(x = 30f, y = 170f), ViewStates(viewsFile).get("book"))
            val persistedView = view.copy(zoomLocked = false, pagesRailOpen = false)
            val persistedTrail = Trail(listOf(stop.copy(view = persistedView)),
                listOf(stop.copy(page = 1, view = persistedView)))
            assertEquals(persistedTrail.shiftPage("book", "page", -10f, 100f), PlaceTrails(trailsFile).get("book"))
            ViewStates(viewsFile).shiftPage("book", "page", 10f, -100f)
            PlaceTrails(trailsFile).shiftPage("book", "page", 10f, -100f)
            assertEquals(view, ViewStates(viewsFile).get("book"))
            // PlaceTrails historically doesn't persist zoomLocked/pagesRailOpen for a stop.
            val persisted = view.copy(zoomLocked = false, pagesRailOpen = false)
            val expected = Trail(listOf(stop.copy(view = persisted)),
                listOf(stop.copy(page = 1, view = persisted)))
            assertEquals(expected, PlaceTrails(trailsFile).get("book"))
        } finally { dir.deleteRecursively() }
    }
}
