package io.github.parthkinkar.openink.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LayersQaUiTest {
    @Test fun onlyExplicitSeparateTestPackagesShowTemporaryControls() {
        assertFalse(layerQaEnabled("io.github.parthkinkar.openink"))
        assertFalse(layerQaEnabled("io.github.parthkinkar.openink.debug"))
        assertFalse(layerQaEnabled("other.app.releasetest"))
        assertTrue(layerQaEnabled("io.github.parthkinkar.openink.releasetest"))
        assertTrue(layerQaEnabled("io.github.parthkinkar.openink.layers57runtimeqa"))
    }

    @Test fun moreMenuLayerActionIsOptInAndDoesNotReplaceExistingActions() {
        assertNull(MoreActions(aspect = true, onAspect = {}).onMoveToLayerQa)
        var aspect = true
        var screenshot = 0
        var moves = 0
        val actions = MoreActions(
            aspect = true,
            onAspect = { aspect = it },
            onScreenshot = { screenshot++ },
            onMoveToLayerQa = { moves++ },
        )
        actions.onAspect(false)
        actions.onScreenshot?.invoke()
        actions.onMoveToLayerQa?.invoke()
        assertFalse(aspect)
        assertEquals(1, screenshot)
        assertEquals(1, moves)
    }
}
