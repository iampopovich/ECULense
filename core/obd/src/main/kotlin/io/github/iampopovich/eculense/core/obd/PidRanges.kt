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
 * fake distance. Sensors without a standard definition (adapter voltage `elm.voltage`, unknown ids) are not filtered.
 * OBDb extended signals are rejected outside their declared `min`/`max` already at decode time
 * (`core/obdb/SignalDecoder`), so stored OBDb values need no second filter here.
 *
 * How to calibrate on a real car: nothing to calibrate — the ranges are fixed by the byte encoding; a real reading at
 * a bound (e.g. 255 km/h) stays in.
 */
object PidRanges {
    /** Floating-point slack for values decoded and stored by other tools (e.g. 99.2 % for the 99.21875 % maximum). */
    private const val EPSILON = 1e-6

    private val ranges: Map<String, ClosedFloatingPointRange<Double>> = StandardPids.all.associate { it.sensorId to it.range }

    /** The decoding range of a standard PID sensor id («01.0D»); null = no standard definition, no filter. */
    fun rangeOf(sensorId: String): ClosedFloatingPointRange<Double>? = ranges[sensorId]

    /** False for NaN/±Infinity and for values outside the PID's decoding range; true otherwise. */
    fun isPlausible(sensorId: String, value: Double): Boolean {
        if (!value.isFinite()) return false
        val r = ranges[sensorId] ?: return true
        return value >= r.start - EPSILON && value <= r.endInclusive + EPSILON
    }
}
