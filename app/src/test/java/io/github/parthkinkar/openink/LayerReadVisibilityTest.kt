package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.canvas.PendingLayerReads
import io.github.parthkinkar.openink.canvas.readVisibilityKey
import io.github.parthkinkar.openink.canvas.signatureMatchesVisibility
import io.github.parthkinkar.openink.canvas.visibleSignature
import io.github.parthkinkar.openink.model.LayerDefinition
import io.github.parthkinkar.openink.model.LayerRegistry
import io.github.parthkinkar.openink.model.NOTES_LAYER_ID
import io.github.parthkinkar.openink.ui.LayerReadVisibilityRevision
import org.junit.Assert.*
import org.junit.Test

class LayerReadVisibilityTest {
    private val notes = LayerDefinition(NOTES_LAYER_ID, "Notes")
    private val other = LayerDefinition("other", "Draft")
    private val hidden = other.copy(visible = false)

    @Test fun ordinaryAndFullyVisibleUseLegacySignatures() {
        val legacy = "en|100-200"
        assertEquals("", LayerRegistry().readVisibilityKey())
        assertEquals("", LayerRegistry(listOf(other, notes.copy(locked = true))).readVisibilityKey())
        assertEquals(legacy, visibleSignature(legacy, ""))
        assertTrue(signatureMatchesVisibility(legacy, ""))
    }

    @Test fun hideRejectsPreHideInkAndTypedCacheAndShowRejectsPartialIndex() {
        val ink = "en|123-456"
        val typed = "321-456"
        val key = LayerRegistry(listOf(notes, hidden)).readVisibilityKey()
        val another = LayerRegistry(listOf(notes.copy(visible = false), other)).readVisibilityKey()
        assertNotEquals(key, another)
        for (source in listOf(ink, typed)) {
            assertFalse(signatureMatchesVisibility(source, key))
            val signature = visibleSignature(source, key)
            assertTrue(signatureMatchesVisibility(signature, key))
            assertFalse(signatureMatchesVisibility(signature, ""))
            assertFalse(signatureMatchesVisibility(signature, another))
        }
    }

    @Test fun orderRenameAndLocksDoNotInvalidateTextButKnownMembershipDoes() {
        val a = LayerRegistry(listOf(notes, hidden))
        val b = LayerRegistry(listOf(hidden.copy(name = "Changed", locked = true), notes))
        val c = LayerRegistry(listOf(notes, hidden, LayerDefinition("more", "More")))
        assertEquals(a.readVisibilityKey(), b.readVisibilityKey())
        assertNotEquals(a.readVisibilityKey(), c.readVisibilityKey())
    }

    @Test fun onlyChangedVisibilityNotifiesDerivedReaders() {
        val revision = LayerReadVisibilityRevision()
        val initial = LayerRegistry(listOf(notes, hidden))
        revision.reset(initial.readVisibilityKey())
        val sameProjection = LayerRegistry(listOf(hidden.copy(name = "Renamed", locked = true), notes))
        assertFalse(revision.update(sameProjection.readVisibilityKey()))
        assertEquals(initial.readVisibilityKey(), revision.key)
        val switched = LayerRegistry(listOf(notes.copy(visible = false), other))
        assertTrue(revision.update(switched.readVisibilityKey()))
        assertFalse(revision.update(switched.readVisibilityKey()))
        assertTrue(revision.update(LayerRegistry(listOf(notes, other)).readVisibilityKey()))
        assertEquals("", revision.key)
        assertFalse(revision.update(LayerRegistry(listOf(other, notes)).readVisibilityKey()))
    }

    @Test fun olderSaveCannotReopenReadsOrAllowAnOldIndexerToPublish() {
        val id = "read-fence-race"
        val before = PendingLayerReads.version(id)
        assertTrue(PendingLayerReads.publishIfUnchanged(id, before) {})
        val old = PendingLayerReads.begin(id, "keyOne")
        val newer = PendingLayerReads.begin(id, "keyTwo")
        try {
            PendingLayerReads.saved(id, old)
            assertTrue(PendingLayerReads.pending(id))
            assertFalse(PendingLayerReads.publishIfUnchanged(id, before) { fail("stale index must not publish") })
            assertFalse(PendingLayerReads.publishIfUnchanged(id, PendingLayerReads.version(id)) { fail("read fence pending") })
            PendingLayerReads.saved(id, newer)
            assertFalse(PendingLayerReads.pending(id))
            assertFalse(PendingLayerReads.publishIfUnchanged(id, before) { fail("expired snapshot") })
            assertTrue(PendingLayerReads.publishIfUnchanged(id, PendingLayerReads.version(id)) {})
        } finally { PendingLayerReads.saved(id, newer) }
    }

    @Test fun failedThumbnailRecoversOnlyMatchingRegistryNotPartialZipInstall() {
        val id = "read-recovery"
        val token = PendingLayerReads.begin(id, "desired")
        try {
            PendingLayerReads.recoveredRegistry(id, "old")
            assertTrue(PendingLayerReads.pending(id))
            PendingLayerReads.recoveredRegistry(id, "desired")
            assertFalse(PendingLayerReads.pending(id))
        } finally { PendingLayerReads.saved(id, token) }
        val replace = PendingLayerReads.begin(id)
        try {
            PendingLayerReads.recoveredRegistry(id, "")
            assertTrue(PendingLayerReads.pending(id))
        } finally { PendingLayerReads.saved(id, replace) }
    }
}
