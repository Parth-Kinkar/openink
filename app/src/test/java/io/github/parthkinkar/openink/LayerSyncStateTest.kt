package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.sync.SyncState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Only generated PDF bookkeeping; the native editable data remains unchanged across versions. */
class LayerSyncStateTest {
    @Test fun preservesKnownHiddenIdsAcrossSyncRestartAndReadsOlderRecordsAsUnknown() {
        val state = SyncState("test@example.com").apply {
            notebooks["n"] = SyncState.Synced("native-zip", "generated-pdf", 123, "123",
                pdfHiddenLayers = setOf("private-layer", "draft"))
        }
        val restored = SyncState.parse(state.toJson()).notebooks.getValue("n")
        assertEquals(setOf("private-layer", "draft"), restored.pdfHiddenLayers)
        assertEquals("native-zip", restored.zipId)
        assertEquals("generated-pdf", restored.pdfId)
        assertEquals(123L, restored.localModifiedAt)
        val legacy = state.toJson().apply {
            getJSONObject("notebooks").getJSONObject("n").remove("pdfHiddenLayers")
        }
        assertTrue(SyncState.parse(legacy).notebooks.getValue("n").pdfHiddenLayers.isEmpty())
    }
}
