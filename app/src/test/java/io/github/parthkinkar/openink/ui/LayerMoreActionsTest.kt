package io.github.parthkinkar.openink.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class LayerMoreActionsTest {
    @Test fun moreMenuLayerActionIsOptInAndDoesNotReplaceExistingActions() {
        assertNull(MoreActions(aspect = true, onAspect = {}).onMoveToLayer)
        var aspect = true
        var screenshot = 0
        var moves = 0
        val actions = MoreActions(
            aspect = true,
            onAspect = { aspect = it },
            onScreenshot = { screenshot++ },
            onMoveToLayer = { moves++ },
        )
        actions.onAspect(false)
        actions.onScreenshot?.invoke()
        actions.onMoveToLayer?.invoke()
        assertFalse(aspect)
        assertEquals(1, screenshot)
        assertEquals(1, moves)
    }
}
