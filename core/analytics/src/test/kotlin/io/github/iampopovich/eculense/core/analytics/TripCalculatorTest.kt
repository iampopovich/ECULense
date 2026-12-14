package io.github.iampopovich.eculense.core.analytics

import io.github.iampopovich.eculense.core.analytics.SensorIds.FUEL_RATE
import io.github.iampopovich.eculense.core.analytics.SensorIds.MAF
import io.github.iampopovich.eculense.core.analytics.SensorIds.SPEED
import io.github.iampopovich.eculense.core.model.FuelMethod
import io.github.iampopovich.eculense.core.model.FuelType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Synthetic series: speed/MAF/fuel rate with a step in seconds, expectations computed by hand. */
class TripCalculatorTest {
    private data class P(val id: String, val v: Double, val tMs: Long)

    private fun series(id: String, fromSec: Int, toSec: Int, value: (Int) -> Double, stepSec: Int = 1) =
        (fromSec..toSec step stepSec).map { P(id, value(it), it * 1000L) }

    private fun compute(points: List<P>, fuel: FuelType? = FuelType.PETROL) =
        TripCalculator.compute(points.sortedBy { it.tMs }.map { Triple(it.id, it.v, it.tMs) }, fuel)

    @Test
    fun `constant 36 kmh for 100 s is one kilometre of driving`() {
        val m = compute(series(SPEED, 0, 100, { 36.0 }))!!
        assertEquals(1.0, m.distanceKm, 1e-9)
        assertEquals(100_000L, m.drivingMs)
        assertEquals(0L, m.standingMs)
        assertEquals(0L, m.startedAtMs)
        assertEquals(100_000L, m.endedAtMs)
    }

    @Test
    fun `trapezoids integrate a linear acceleration exactly`() {
        // 0 → 72 km/h in 20 s: average 36 km/h → 200 m
        val m = compute(series(SPEED, 0, 20, { it * 3.6 }))!!
        assertEquals(0.2, m.distanceKm, 1e-9)
    }

    @Test
    fun `gaps longer than 10 s are not integrated and not counted as time`() {
        val points = series(SPEED, 0, 50, { 36.0 }) + series(SPEED, 80, 130, { 36.0 })
        val m = compute(points)!!
        assertEquals(1.0, m.distanceKm, 1e-9)
        assertEquals(100_000L, m.drivingMs)
        assertEquals(0L, m.standingMs)
        assertEquals(130_000L, m.endedAtMs)
    }

    @Test
    fun `speed at or below 2 kmh is standing`() {
        val points = series(SPEED, 0, 30, { if (it <= 30) 0.0 else 0.0 }) + series(SPEED, 31, 90, { 36.0 })
        val m = compute(points)!!
        assertEquals(30_000L, m.standingMs)
        // interval 30→31 s (0 → 36 km/h) — average 18 km/h, that already counts as moving
        assertEquals(60_000L, m.drivingMs)
    }

    @Test
    fun `fuel rate pid wins over maf`() {
        val points = series(SPEED, 0, 100, { 36.0 }) + series(FUEL_RATE, 0, 100, { 3.6 }) + series(MAF, 0, 100, { 50.0 })
        val m = compute(points)!!
        assertEquals(FuelMethod.OBD_FUEL_RATE, m.fuelMethod)
        assertEquals(0.1, m.fuelL, 1e-9)
    }

    @Test
    fun `maf estimate uses stoichiometric petrol and its density`() {
        val points = series(SPEED, 0, 1000, { 0.0 }, stepSec = 5) + series(MAF, 0, 1000, { 10.0 }, stepSec = 5)
        val m = compute(points)!!
        assertEquals(FuelMethod.MAF_ESTIMATE, m.fuelMethod)
        assertEquals(10.0 * 1000 / 14.7 / 745.0, m.fuelL, 1e-9)
        assertEquals(1_000_000L, m.standingMs)
    }

    @Test
    fun `unknown fuel type is treated as petrol`() {
        val points = series(SPEED, 0, 10, { 36.0 }) + series(MAF, 0, 10, { 10.0 })
        assertEquals(FuelMethod.MAF_ESTIMATE, compute(points, fuel = null)!!.fuelMethod)
    }

    @Test
    fun `diesel has no maf estimate`() {
        val points = series(SPEED, 0, 100, { 36.0 }) + series(MAF, 0, 100, { 20.0 })
        val m = compute(points, FuelType.DIESEL)!!
        assertEquals(FuelMethod.NOT_AVAILABLE, m.fuelMethod)
        assertEquals(0.0, m.fuelL, 0.0)
        assertEquals(1.0, m.distanceKm, 1e-9)
    }

    @Test
    fun `no fuel sensors means fuel is not available`() {
        assertEquals(FuelMethod.NOT_AVAILABLE, compute(series(SPEED, 0, 10, { 36.0 }))!!.fuelMethod)
    }

    @Test
    fun `fewer than two speed samples is not a trip`() {
        assertNull(compute(listOf(P(SPEED, 30.0, 0))))
        assertNull(compute(series(MAF, 0, 100, { 5.0 })))
    }

    @Test
    fun `readings outside the PID range are dropped, not clamped`() {
        // 36 km/h for 100 s = 1 km; a damaged 1e308 and a -1 km/h sample in between must add nothing.
        val pts = series(SPEED, 0, 100, { 36.0 }).map {
            when (it.tMs) {
                40_000L -> it.copy(v = 1e308)
                60_000L -> it.copy(v = -1.0)
                else -> it
            }
        } + series(MAF, 0, 100, { if (it == 50) 1e9 else 10.0 })
        val m = compute(pts)!!
        assertEquals(1.0, m.distanceKm, 1e-9)
        assertEquals(100_000L, m.drivingMs)
        // MAF 10 g/s for 100 s; the 1e9 g/s sample (MAF max 655.35) is skipped
        assertEquals(1000.0 / TripCalculator.PETROL_AFR / TripCalculator.PETROL_DENSITY_G_PER_L, m.fuelL, 1e-9)
    }

    @Test
    fun `a recording with only impossible speeds is not a trip`() {
        assertNull(compute(listOf(P(SPEED, 1e308, 0), P(SPEED, -1.0, 1000), P(SPEED, 300.0, 2000))))
    }
}
