package io.github.parthkinkar.openink.ui

import java.time.LocalDate
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NewYearTest {
    @Test fun `only in January 2027`() {
        assertTrue(isNewYearTime(LocalDate.of(2027, 1, 1)))
        assertTrue(isNewYearTime(LocalDate.of(2027, 1, 31)))
        assertFalse(isNewYearTime(LocalDate.of(2026, 12, 31)))
        assertFalse(isNewYearTime(LocalDate.of(2027, 2, 1)))
        assertFalse(isNewYearTime(LocalDate.of(2028, 1, 1)))
    }
}
