package io.github.parthkinkar.openink

import org.junit.Assert.assertEquals
import org.junit.Test

class PencilTapRuleTest {
    @Test fun oneTapReportedTwiceCountsOnce() {
        val rule = PencilTapRule()
        assertEquals(listOf(true, false, false, true, false, true), listOf(10L, 40L, 300L, 900L, 950L, 1500L).map(rule::isNew))
    }
}
