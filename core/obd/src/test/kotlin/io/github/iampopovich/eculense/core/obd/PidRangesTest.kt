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
    fun `speed without an encoding bound is capped at 500 kmh, PID 0D keeps 0 to 255`() {
        assertEquals(500.0, PidRanges.MAX_SPEED_KMH, 0.0)
        // GPS / OBDb / computed speeds: recognised by the unit or by the id
        assertTrue(PidRanges.isPlausible("gps.speed", 496.0, "km/h"))
        assertTrue(PidRanges.isPlausible("gps.speed", 500.0, "km/h"))
        assertFalse(PidRanges.isPlausible("gps.speed", 500.1, "km/h"))
        assertFalse(PidRanges.isPlausible("obdb.VSS_EXT", 1e308, "km/h"))
        assertFalse(PidRanges.isPlausible("calc.speed", 600.0))
        assertFalse(PidRanges.isPlausible("obdb.WHEEL_SPD", 320.0, "mph")) // 515 km/h
        assertTrue(PidRanges.isPlausible("obdb.WHEEL_SPD", 300.0, "mph"))
        // not speeds: no cap
        assertTrue(PidRanges.isPlausible("obdb.ENGINE_RPM", 9000.0, "rpm"))
        assertTrue(PidRanges.isPlausible("obdb.FUEL_PRESSURE", 3000.0, "kPa"))
        // the standard PID stays on its SAE J1979 encoding range, unit or not
        assertFalse(PidRanges.isPlausible("01.0D", 300.0, "km/h"))
        assertTrue(PidRanges.isPlausible("01.0D", 255.0, "km/h"))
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
