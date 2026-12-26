package app.stronger.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class FormatTest {
    @Test fun roundingKeepsTheZerosOfWholeNumbers() {
        assertEquals(listOf("100", "1200", "0", "130", "10000"), listOf(100.4, 1199.6, 0.4, 129.6, 9999.7).map(::formatCompact))
        assertEquals("12.4k", formatCompact(12_400.0))
        assertEquals(listOf("100", "62.5", "0.25", "100"), listOf(100.0, 62.5, 0.25, 99.999).map { it.clean() })
    }
}
