package io.github.iampopovich.eculense.core.obd

/**
 * Physical range of a stored reading, derived from the service 01 decoding formulas in [StandardPids] (SAE J1979 /
 * ISO 15031-5 Annex B «PIDs for service 01»; the same formulas are listed in the public Wikipedia table «OBD-II PIDs»).
 * Every formula there is monotonic in its data bytes, so decoding all-0x00 and all-0xFF bytes gives the smallest and
 * largest value the ECU can ever report: vehicle speed 0x0D = A → 0…255 km/h, engine speed 0x0C = (256A+B)/4 →
 * 0…16383.75 rpm, coolant 0x05 = A−40 → −40…215 °C, MAF 0x10 = (256A+B)/100 → 0…655.35 g/s.
 *
 * A stored value outside this range cannot come from a real reply (damaged import, broken converter): analytics and
 * charts DROP it ([isPlausible] = false) instead of clamping, because clamping 1e308 km/h to 255 would still add
 * fake distance. Sensors without a standard definition (adapter voltage `elm.voltage`, unknown ids) are not filtered,
 * except speeds without an encoding bound, which are capped at [MAX_SPEED_KMH].
 * OBDb extended signals are rejected outside their declared `min`/`max` already at decode time
 * (`core/obdb/SignalDecoder`), so stored OBDb values need no second filter here.
 *
 * How to calibrate on a real car: nothing to calibrate — the ranges are fixed by the byte encoding; a real reading at
 * a bound (e.g. 255 km/h) stays in.
 */
object PidRanges {
    /** Floating-point slack for values decoded and stored by other tools (e.g. 99.2 % for the 99.21875 % maximum). */
    private const val EPSILON = 1e-6

    /**
     * Natural upper bound for a speed whose range is NOT fixed by an encoding (GPS speed, OBDb/extended speed signals,
     * computed speeds): ~496 km/h is the current production-car top speed record (BYD Yangwang U9 Xtreme, 2025), so
     * 500 km/h is used as the cap; anything above is dropped. Standard PID 0x0D keeps its 0..255 km/h SAE J1979
     * encoding range instead. One constant, no setting (a physical limit, not a per-car norm; nothing to calibrate).
     */
    const val MAX_SPEED_KMH = 500.0
    private const val KM_PER_MILE = 1.609344
    private val SPEED_UNITS_KMH = setOf("km/h", "kmh", "kph", "km/hr")
    private val SPEED_ID_WORDS = listOf("speed", "spd", "vss")

    private val ranges: Map<String, ClosedFloatingPointRange<Double>> = StandardPids.all.associate { it.sensorId to it.range }

    /** The decoding range of a standard PID sensor id («01.0D»); null = no standard definition, no filter. */
    fun rangeOf(sensorId: String): ClosedFloatingPointRange<Double>? = ranges[sensorId]

    /**
     * False for NaN/±Infinity, for values outside a standard PID's decoding range and for a non-standard speed above
     * [MAX_SPEED_KMH] (recognised by a speed [unit] km/h or mph, or by «speed»/«spd»/«vss» in the id when the unit is
     * not rpm); true otherwise.
     */
    fun isPlausible(sensorId: String, value: Double, unit: String? = null): Boolean {
        if (!value.isFinite()) return false
        val r = ranges[sensorId]
        if (r != null) return value >= r.start - EPSILON && value <= r.endInclusive + EPSILON
        val kmh = speedKmh(sensorId, value, unit) ?: return true
        return kmh <= MAX_SPEED_KMH + EPSILON
    }

    /** [value] in km/h when the reading is a speed, else null. */
    private fun speedKmh(sensorId: String, value: Double, unit: String?): Double? {
        val u = unit?.trim()?.lowercase().orEmpty()
        if (u in SPEED_UNITS_KMH) return value
        if (u == "mph") return value * KM_PER_MILE
        if (u == "rpm" || u.isNotEmpty() && u != "-") return null
        val id = sensorId.lowercase()
        if ("rpm" in id || "engine" in id) return null
        return if (SPEED_ID_WORDS.any { it in id }) value else null
    }
}
