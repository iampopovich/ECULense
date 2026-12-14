package io.github.iampopovich.eculense.feature.stats

import io.github.iampopovich.eculense.core.analytics.SensorIds
import io.github.iampopovich.eculense.core.model.SensorReading
import io.github.iampopovich.eculense.core.model.Trip
import io.github.iampopovich.eculense.core.model.TripSource
import org.junit.Assert.assertEquals
import org.junit.Test

class TripDetailSeriesTest {
    private val start = 1_000_000L
    private val trip = Trip(carId = 1, startedAtMs = start, endedAtMs = start + 600_000, distanceKm = 5.0, fuelL = 0.4,
        fuelPricePerL = null, drivingMs = 500_000, standingMs = 100_000, source = TripSource.LIVE)

    /** One polling cycle reads rpm, then speed 150 ms later, then coolant 300 ms later (as a real adapter does). */
    private fun readings() = (0 until 400).flatMap { i ->
        val t = start + i * 1500L
        listOf(
            SensorReading(SensorIds.RPM, 800.0 + i, "rpm", t),
            SensorReading(SensorIds.SPEED, i % 90.0, "km/h", t + 150),
            SensorReading(SensorIds.COOLANT, 90.0, "°C", t + 300),
        )
    }

    @Test
    fun everyChartStartsAtZeroSoAxisLabelsAreWholeSteps() {
        // Vico labels the bottom axis at minX + n*step: a series starting at 0.15 s showed "600.15", "1200.15".
        val (series, _, _) = TripDetailViewModel.analyse(readings(), trip)
        assertEquals(3, series.size)
        series.forEach { assertEquals("${it.sensorId} starts at 0", 0.0, it.x.first(), 0.0) }
    }

    @Test
    fun xIsSecondsFromTheSeriesOwnFirstSample() {
        val (series, _, _) = TripDetailViewModel.analyse(readings(), trip)
        val speed = series.first { it.sensorId == SensorIds.SPEED }
        assertEquals(1.5, speed.x[1] - speed.x[0], 1e-9)
    }

    @Test
    fun outOfRangeReadingsAreNeitherChartedNorMaxSpeed() {
        val damaged = readings() + listOf(
            SensorReading(SensorIds.SPEED, 1e308, "km/h", start + 1000),
            SensorReading(SensorIds.SPEED, -1.0, "km/h", start + 2000),
            SensorReading(SensorIds.RPM, 70_000.0, "rpm", start + 3000),
        )
        val (series, _, max) = TripDetailViewModel.analyse(damaged, trip)
        assertEquals(89.0, max!!, 0.0)
        series.first { it.sensorId == SensorIds.SPEED }.y.forEach { assert(it in 0.0..255.0) { "speed $it" } }
        series.first { it.sensorId == SensorIds.RPM }.y.forEach { assert(it <= 16383.75) { "rpm $it" } }
    }
}
