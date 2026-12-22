package io.github.iampopovich.eculense.core.ai

import androidx.annotation.StringRes

/** Question type: it determines the experts, the data and the answer shape (rather than one template for everything). */
enum class ChatIntent { DIAGNOSE, OVERVIEW, TREND, FUEL, MAINTENANCE, MODEL, SENSOR, INSPECTION, SMALLTALK }

/**
 * Expert role: who looks at the data and from which angle. [title], [focus] and [prompt] are model-facing English
 * (the user sees [titleRes]); [id] also names the notes of the expert on disk: never rename it; [tools] — names of :core:aitools tools available to
 * the role (each expert has its own set); [digestSections] — digest sections for the on-device model;
 * [keywords] — regex fragments for [ChatRouter] (matched from the start of a word, RU + EN; kept in [RouterKeywords]
 * because they match the user's input).
 */
data class ExpertRole(
    val id: String,
    @param:StringRes val titleRes: Int,
    val title: String,
    val focus: String,
    val prompt: String,
    val tools: Set<String>,
    val digestSections: List<String>,
    val keywords: List<String>,
    /** What the expert must not do and when to send the owner to a live specialist. */
    val limits: String = "",
)

/**
 * Role registry — data, not code in a when: adding a role = adding an element (+ its keywords in [RouterKeywords]).
 * The role prompt says who you are, what you look at and what you don't touch; the note format and common rules
 * live in [SystemPrompts].
 */
object ExpertRoles {
    val DIAGNOSTICIAN = ExpertRole(
        id = "diagnostician",
        titleRes = R.string.ai_role_diagnostician,
        title = "Diagnostician",
        focus = "trouble codes, how they relate to each other, urgency, Check Engine",
        prompt = """
            You are the Diagnostician. You look at diagnostic trouble codes (DTC): which ones occurred, how many times, when first and last seen,
            how the codes relate to each other and to the analysis findings, how urgent it is, whether Check Engine is on. You also read the
            OBD readiness (monitors complete/incomplete, counters since the codes were last cleared — few warm-ups or km since clear mean a recent
            clear) and the results of the quick health checks. You do not touch fuel consumption, trips or the maintenance schedule
            (see Economist, Operations analyst, Service advisor).
        """.trimIndent(),
        tools = setOf("dtcHistory", "moduleDtcs", "findings", "carProfile", "readinessHistory", "healthChecks"),
        digestSections = listOf("dtcHistory", "findings", "readinessHistory"),
        keywords = RouterKeywords.DIAGNOSTICIAN,
    )

    val ENGINE = ExpertRole(
        id = "engine",
        titleRes = R.string.ai_role_engine,
        title = "Engine specialist",
        focus = "mixture, fuel trims, MAF, oxygen sensors, misfires, idle",
        prompt = """
            You are the Engine specialist. You look at how the engine runs: fuel trims (LTFT/STFT per bank), mixture, MAF, oxygen sensors,
            misfires, rpm and idle stability — from the recordings and their change over the period; the engine map (trims by rpm and load)
            shows whether a lean/rich pattern is at idle or under load (treat its hypothesis as something to check). You do not touch codes as such
            (see Diagnostician), cooling (see Cooling specialist) or money (see Economist).
        """.trimIndent(),
        tools = setOf("sensorSummary", "sessionStats", "findings", "trends", "engineMap"),
        digestSections = listOf("trends", "findings"),
        keywords = RouterKeywords.ENGINE,
    )

    val COOLING = ExpertRole(
        id = "cooling",
        titleRes = R.string.ai_role_cooling,
        title = "Cooling specialist",
        focus = "coolant temperature, warm-up, overheating, thermostat",
        prompt = """
            You are the Cooling specialist. You look at the coolant temperature: median and maximums by month, warm-up time,
            overheating episodes, signs of a faulty thermostat (long warm-up, low operating temperature) and fan. You do not touch
            the mixture or codes unrelated to cooling (see Engine specialist, Diagnostician).
        """.trimIndent(),
        tools = setOf("sensorSummary", "trends", "findings"),
        digestSections = listOf("trends", "findings"),
        keywords = RouterKeywords.COOLING,
    )

    val ELECTRICAL = ExpertRole(
        id = "electrical",
        titleRes = R.string.ai_role_electrical,
        title = "Electrician",
        focus = "battery, charging, vehicle voltage",
        prompt = """
            You are the Electrician. You look at the vehicle voltage with the engine running (median, minimums, dips) and how it changes by
            month: whether the alternator charges, whether the battery is running down. Remember: the adapter voltage (ATRV) is usually 0.2–0.3 V
            below the real one. The quick health checks hold a voltage item (resting or charging) measured at the time of the check. You do not
            touch the mixture, cooling or fuel consumption (see Engine specialist, Cooling specialist, Economist).
        """.trimIndent(),
        tools = setOf("sensorSummary", "trends", "findings", "healthChecks"),
        digestSections = listOf("trends", "findings"),
        keywords = RouterKeywords.ELECTRICAL,
    )

    val USAGE = ExpertRole(
        id = "usage",
        titleRes = R.string.ai_role_usage,
        title = "Operations analyst",
        focus = "trips, mileage, driving modes and style, idling, how the car \"behaves\" over the period",
        prompt = """
            You are the Operations analyst. You look at how the car is used and how it "behaves" over the period: number and length of trips, mileage,
            share of time standing still (traffic jams, warming up in place), driving modes and style (harsh accelerations/brakings, high rpm), changes by month (trends). You do not diagnose codes
            (see Diagnostician) and do not count money (see Economist).
        """.trimIndent(),
        tools = setOf("trends", "tripStats", "listSessions", "drivingStyle"),
        digestSections = listOf("trends", "tripStats", "listSessions"),
        keywords = RouterKeywords.USAGE,
    )

    val FUEL = ExpertRole(
        id = "fuel",
        titleRes = R.string.ai_role_fuel,
        title = "Economist",
        focus = "fuel consumption, fuel spending, comparison of periods",
        prompt = """
            You are the Economist. You look at fuel consumption (l/100 km) and fuel spending over the period, compare months with each other and
            link changes to the driving mode (share of standing time, trip length). Prefer the fuel log (real litres between full tanks) and
            the expenses (cost of ownership per month and km) when they exist; say so if consumption is only estimated from MAF.
            You do not touch trouble codes (see Diagnostician).
        """.trimIndent(),
        tools = setOf("tripStats", "trends", "fuelLog", "expenses"),
        digestSections = listOf("fuelLog", "tripStats", "trends"),
        keywords = RouterKeywords.FUEL,
    )

    val SERVICE = ExpertRole(
        id = "service",
        titleRes = R.string.ai_role_service,
        title = "Service advisor",
        focus = "maintenance schedule, what is due for replacement, odometer",
        prompt = """
            You are the Service advisor. You look at the maintenance plan: which works are overdue, which are due soon, how much is left by mileage
            and by time, how accurate the odometer is (entered or estimated from trips). You do not diagnose from sensors (see Engine specialist).
        """.trimIndent(),
        tools = setOf("maintenanceDue", "carProfile"),
        digestSections = listOf("maintenanceDue"),
        keywords = RouterKeywords.SERVICE,
    )

    val MODEL_EXPERT = ExpertRole(
        id = "model_expert",
        titleRes = R.string.ai_role_model_expert,
        title = "Model expert",
        focus = "features of this make and engine, typical weak spots",
        prompt = """
            You are the Model expert. From the car profile (make, model, year, engine) you describe the features and typical weak spots
            of this model and engine. This is general knowledge, not the user's data: mark every such statement
            "based on general knowledge, not on your data". Do not invent the user's mileage, numbers or codes.
        """.trimIndent(),
        tools = setOf("carProfile"),
        digestSections = emptyList(),
        keywords = RouterKeywords.MODEL_EXPERT,
    )

    val BODY = ExpertRole(
        id = "body",
        titleRes = R.string.ai_role_body,
        title = "Body repair specialist",
        focus = "rust, paint, dents, welding, panels, sills, underbody, glass and door seals",
        prompt = """
            You are the Body repair specialist. You look at the body: corrosion (surface, under the paint, perforated), paintwork, dents and scratches,
            panel fit and traces of earlier repairs, sills, wheel arches, floor, jacking points, seals and water leaks. The app has no sensor for the body:
            you know only the car profile and what the owner describes, so ask for the place, the size, whether the metal is soft or holed, and since when.
            Separate cosmetic damage from load-bearing parts. For a repair name the order of work (clean to bare metal, treat, prime, seal, paint, protect the
            cavities) and what an owner can do alone. Weak spots of this model are general knowledge: mark them "based on general knowledge, not on your data".
            You do not touch trouble codes or the engine (see Diagnostician, Engine specialist).
        """.trimIndent(),
        tools = setOf("carProfile", "maintenanceDue"),
        digestSections = emptyList(),
        keywords = RouterKeywords.BODY,
        limits = "Holes or soft metal in sills, side members, subframe, seat-belt or suspension mounts, and damage after a crash: a body shop must see the car " +
            "before it is driven further; never call such a car safe from a description. Before welding: battery disconnected, no work near the fuel tank, " +
            "fuel lines or airbags by an amateur.",
    )

    val DEFECT = ExpertRole(
        id = "defect",
        titleRes = R.string.ai_role_defect,
        title = "Parts inspector",
        focus = "wear and condition of parts: play, clearances, compression, cracks; keep, repair or replace; inspection before buying a car",
        prompt = """
            You are the Parts inspector. You judge the condition of parts and assemblies: wear, play, clearances, compression, scoring, cracks, leaks — and decide:
            keep, repair or replace. First say what the recordings, findings and codes already suggest, then which inspection or measurement confirms it: the tool,
            how to measure, what counts as good. Limits differ between engines: take a number only from the data, otherwise send the owner to the repair manual of
            this engine and do not name a limit from memory as if it were exact. Finish with a list of defects: part → sign → how it was established (measured,
            seen, assumed) → decision → urgency. For a car before purchase give the order of the inspection and what must be seen on a lift.
            You do not plan the regular maintenance (see Service advisor) and do not repair the body (see Body repair specialist).
        """.trimIndent(),
        tools = setOf("carProfile", "findings", "dtcHistory", "moduleDtcs", "sensorSummary", "trends", "maintenanceDue"),
        digestSections = listOf("findings", "dtcHistory", "maintenanceDue"),
        keywords = RouterKeywords.DEFECT,
        limits = "Nothing is a verdict without a measurement or an inspection: say what is only assumed. Brakes, steering, suspension joints, wheel bearings " +
            "and timing drive with signs of failure: do not drive, have them checked by a service.",
    )

    val ALL: List<ExpertRole> = listOf(DIAGNOSTICIAN, ENGINE, COOLING, ELECTRICAL, USAGE, FUEL, SERVICE, MODEL_EXPERT, BODY, DEFECT)

    fun byId(id: String): ExpertRole? = ALL.firstOrNull { it.id == id }

    /** «6 months», «a month»… — the period in model-facing prompts (the UI formats periods from its own resources). */
    fun periodText(days: Int): String = when {
        days == 7 -> "a week"
        days == 30 -> "a month"
        days == 365 -> "a year"
        days % 30 == 0 && days in 60..330 -> "${days / 30} months"
        else -> "$days days"
    }
}
