package io.github.iampopovich.eculense.core.obd

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Q4: physical ranges come from the J1979 decoding formulas (all data bytes 0x00 … 0xFF). */
class PidRangesTest {
    private fun range(id: String) = PidRanges.rangeOf(id)!!

    @Test
    fun `ranges follow the decoding formulas`() {
        assertEquals(0.0, range("01.0D").start, 0.0)
        assertEquals(255.0, range("01.0D").endInclusive, 0.0)
        assertEquals(16383.75, range("01.0C").endInclusive, 0.0)
        assertEquals(-40.0, range("01.05").start, 0.0)
        assertEquals(215.0, range("01.05").endInclusive, 0.0)
        assertEquals(-100.0, range("01.07").start, 0.0)
        assertEquals(99.21875, range("01.07").endInclusive, 1e-9)
        assertEquals(655.35, range("01.10").endInclusive, 1e-9)
        assertEquals(65.535, range("01.42").endInclusive, 1e-9)
        assertEquals(3276.75, range("01.5E").endInclusive, 1e-9)
    }

    @Test
    fun `impossible speed and negative speed are dropped, the bounds are kept`() {
        assertFalse(PidRanges.isPlausible("01.0D", 1e308))
        assertFalse(PidRanges.isPlausible("01.0D", -1.0))
        assertTrue(PidRanges.isPlausible("01.0D", 0.0))
        assertTrue(PidRanges.isPlausible("01.0D", 255.0))
        assertTrue(PidRanges.isPlausible("01.0C", 16383.75))
        assertFalse(PidRanges.isPlausible("01.10", 1e9))
        assertTrue(PidRanges.isPlausible("01.07", 99.2))
    }

    @Test
    fun `sensors without a standard definition are not filtered except non-finite values`() {
        assertNull(PidRanges.rangeOf("ZZ.99"))
        assertNull(PidRanges.rangeOf("elm.voltage"))
        assertTrue(PidRanges.isPlausible("ZZ.99", 1e308))
        assertTrue(PidRanges.isPlausible("elm.voltage", -5.0))
        assertFalse(PidRanges.isPlausible("ZZ.99", Double.NaN))
        assertFalse(PidRanges.isPlausible("01.0D", Double.POSITIVE_INFINITY))
    }
}
