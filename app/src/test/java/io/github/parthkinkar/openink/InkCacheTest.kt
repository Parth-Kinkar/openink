package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.canvas.InkCache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InkCacheTest {
    private class S

    @Test fun groupsCoverEveryStroke() {
        assertEquals(0, InkCache.groupCount(0))
        assertEquals(1, InkCache.groupCount(1))
        assertEquals(1, InkCache.groupCount(InkCache.GROUP))
        assertEquals(2, InkCache.groupCount(InkCache.GROUP + 1))
    }

    @Test fun recordingIsUsedOnlyForExactlyItsStrokes() {
        val all = List(5) { S() }
        val first = all.subList(0, 3).toList()
        assertTrue(InkCache.holds(first, all, 0, 3))
        assertFalse("a stroke was added", InkCache.holds(first, all, 0, 4))
        assertFalse("one was erased", InkCache.holds(first, all - all[1], 0, 3))
        assertFalse("one was replaced (moved, recoloured)", InkCache.holds(first, listOf(all[0], S(), all[2]), 0, 3))
        assertFalse("the order changed", InkCache.holds(first, all.reversed(), 0, 3))
    }
}
