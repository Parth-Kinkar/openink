package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.canvas.PendingLayerReads
import io.github.parthkinkar.openink.canvas.VersionedNotebookResults
import org.junit.Assert.*
import org.junit.Test

class VersionedNotebookResultsTest {
    @Test fun hideGuardsCachedSnippetImmediatelyWithoutHidingOtherNotebooks() {
        val affected = "cached-snippet"
        val other = "cached-other"
        val old = VersionedNotebookResults(PendingLayerReads.versions.value, mapOf(affected to "secret", other to "visible"))
        assertEquals(mapOf(affected to "secret", other to "visible"), old.current(PendingLayerReads.versions.value))
        val token = PendingLayerReads.begin(affected, "hidden")
        try {
            assertEquals(mapOf(other to "visible"), old.current(PendingLayerReads.versions.value))
        } finally {
            PendingLayerReads.saved(affected, token)
        }
        assertEquals(mapOf(other to "visible"), old.current(PendingLayerReads.versions.value))
        val rebuilt = VersionedNotebookResults(PendingLayerReads.versions.value, mapOf(affected to "visible only"))
        assertEquals(mapOf(affected to "visible only"), rebuilt.current(PendingLayerReads.versions.value))
    }

    @Test fun newerSameIdReplacementCannotPublishOldSearchSnippets() {
        val id = "replace-snippet"
        val editorSave = PendingLayerReads.begin(id, "hidden")
        assertFalse(PendingLayerReads.replacing(id))
        PendingLayerReads.saved(id, editorSave)
        val old = VersionedNotebookResults(PendingLayerReads.versions.value, mapOf(id to "old PDF text"))
        val replacement = PendingLayerReads.begin(id)
        try {
            assertTrue(PendingLayerReads.replacing(id))
            assertTrue(old.current(PendingLayerReads.versions.value).isEmpty())
        } finally {
            PendingLayerReads.saved(id, replacement)
        }
        assertFalse(PendingLayerReads.replacing(id))
        assertTrue(old.current(PendingLayerReads.versions.value).isEmpty())
    }
}
