package io.github.parthkinkar.openink.ui

import io.github.parthkinkar.openink.model.LayerDefinition
import io.github.parthkinkar.openink.model.LayerRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LayerRuntimeSaveTest {
    private val notes = LayerDefinition("notes", "Notes")
    private val old = LayerDefinition("old", "Old")
    private val added = LayerDefinition("new", "New")

    @Test fun noRegistryChangeUsesExistingRegionSaveWithoutLayerIO() {
        var calls = 0
        saveLayersAroundRegions(null, { error("must not read") }, { error("must not write") }) { calls++ }
        assertEquals(1, calls)
    }

    @Test fun combinedAddDeleteKeepsBothDefinitionsUntilRegionsAreSaved() {
        var saved = LayerRegistry(listOf(notes, old))
        val desired = LayerRegistry(listOf(added, notes))
        val events = mutableListOf<String>()
        saveLayersAroundRegions(desired, { saved }, { saved = it; events += "registry" }) {
            assertEquals("old", saved.resolve("old"))
            assertEquals("new", saved.resolve("new"))
            events += "regions"
        }
        assertEquals(listOf("registry", "regions", "registry"), events)
        assertEquals(desired, saved)
    }

    @Test fun interruptedRegionSaveDoesNotDropRemovedLayerDefinitions() {
        var saved = LayerRegistry(listOf(notes, old))
        val desired = LayerRegistry(listOf(notes, added))
        val result = runCatching {
            saveLayersAroundRegions(desired, { saved }, { saved = it }) { error("interrupted") }
        }
        assertTrue(result.isFailure)
        assertEquals(LayerRegistry(listOf(notes, old, added)), saved)
    }

    @Test fun registryOnlyEditStillPersistsNewNamesAndVisibility() {
        var saved = LayerRegistry(listOf(notes, old))
        val desired = LayerRegistry(listOf(notes, old.copy(name = "Renamed", visible = false)))
        saveLayersAroundRegions(desired, { saved }, { saved = it }) { }
        assertEquals(desired, saved)
    }

    @Test fun queuedSaveRetainsUnconfirmedRegistryRevision() {
        val state = LayerSaveRevisions()
        assertNull(state.capture())
        state.changed()
        val first = state.capture()
        assertEquals(first, state.capture()) // first save enqueued but no acknowledgment
        state.changed()
        val newer = state.capture()
        assertTrue(newer!! > first!!)
        state.persisted(first)
        assertEquals(newer, state.capture())
        state.persisted(newer)
        state.persisted(first) // an old acknowledgment cannot roll the revision backwards
        assertNull(state.capture())
    }

    @Test fun failedDefinitionWriteNeverAllowsRegionWithUnknownLayerAndRetryUsesNewestRegistry() {
        val state = LayerSaveRevisions()
        var persisted = LayerRegistry(listOf(notes, old))
        val first = LayerRegistry(listOf(notes, added))
        state.changed()
        val failure = runCatching {
            saveLayersAroundRegions(first, { persisted }, { error("disk unavailable") }) {
                error("regions must not be saved without the new definition")
            }
        }
        assertEquals("disk unavailable", failure.exceptionOrNull()?.message)
        assertEquals(LayerRegistry(listOf(notes, old)), persisted)
        val capture = state.capture()
        assertTrue(capture != null)

        // A newer edit arrives before retry: save the current desired registry, not the old snapshot.
        val newer = added.copy(name = "Renamed")
        state.changed()
        val latest = LayerRegistry(listOf(newer, notes))
        val latestCapture = state.capture()
        saveLayersAroundRegions(latest, { persisted }, { persisted = it }) {
            assertEquals("new", persisted.resolve("new"))
            assertEquals("old", persisted.resolve("old"))
            assertEquals("Renamed", persisted.layers.single { it.id == "new" }.name)
        }
        state.persisted(latestCapture)
        assertEquals(latest, persisted)
        assertNull(state.capture())
    }

    @Test fun failedFinalRegistryWriteRetainsDefinitionsForReconciliation() {
        val state = LayerSaveRevisions()
        var persisted = LayerRegistry(listOf(notes, old))
        val desired = LayerRegistry(listOf(notes))
        state.changed()
        val failure = runCatching {
            saveLayersAroundRegions(desired, { persisted }, { error("final write failed") }) {
                assertEquals("old", persisted.resolve("old"))
            }
        }
        assertTrue(failure.isFailure)
        assertEquals("old", persisted.resolve("old"))
        val retry = state.capture()
        assertTrue(retry != null)
        saveLayersAroundRegions(desired, { persisted }, { persisted = it }) {}
        state.persisted(retry)
        assertEquals(desired, persisted)
        assertNull(state.capture())
    }

    @Test fun newerRegistrySaveIncludesAllInFlightRegionKeysBeforeOldFailureCallback() {
        val inFlight = LayerSaveInFlight()
        val x = LayerSaveFootprint(setOf("page-x"), structure = true, thumbnail = false)
        val y = LayerSaveFootprint(setOf("page-y"), structure = false, thumbnail = true)
        val first = inFlight.queued(x)
        // Ordinary ink without a registry change keeps the existing small snapshot.
        assertEquals(y, inFlight.current(y, registryUnconfirmed = false))
        // A pending layer removal must cover both X and Y, even though the X write
        // may still fail before its callback can mark X dirty on Main.
        val both = inFlight.current(y, registryUnconfirmed = true)
        assertEquals(LayerSaveFootprint(setOf("page-x", "page-y"), true, true), both)
        val next = inFlight.queued(both)
        inFlight.done(first)
        assertEquals(setOf("page-x", "page-y", "page-z"), inFlight.current(
            LayerSaveFootprint(setOf("page-z"), false, false), registryUnconfirmed = true,
        ).regions)
        inFlight.done(next)
        assertEquals(y, inFlight.current(y, registryUnconfirmed = true))
    }
}
