package io.github.iampopovich.eculense.core.aitools

import ai.koog.agents.core.tools.ToolRegistry
import io.github.iampopovich.eculense.core.ai.PromptHygiene
import io.github.iampopovich.eculense.core.ai.VehicleToolbox
import io.github.iampopovich.eculense.core.data.AccelCalibrations
import io.github.iampopovich.eculense.core.data.AnalyticsRepository
import io.github.iampopovich.eculense.core.data.StylePrefs
import io.github.iampopovich.eculense.core.data.CarRepository
import io.github.iampopovich.eculense.core.data.DtcRepository
import io.github.iampopovich.eculense.core.data.HealthRepository
import io.github.iampopovich.eculense.core.data.ExpenseRepository
import io.github.iampopovich.eculense.core.data.FuelPrefs
import io.github.iampopovich.eculense.core.data.FuelRepository
import io.github.iampopovich.eculense.core.data.MaintenanceRepository
import io.github.iampopovich.eculense.core.data.ModuleScanRepository
import io.github.iampopovich.eculense.core.data.SessionRepository
import io.github.iampopovich.eculense.core.data.TripEventRepository
import io.github.iampopovich.eculense.core.data.TripRepository
import io.github.iampopovich.eculense.core.dtcdb.DtcDescriptions
import org.koin.dsl.module

/** Tool set for one dialogue turn; all read-only. */
internal class VehicleDataToolbox(private val ctx: ToolContext) : VehicleToolbox {
    constructor(
        analytics: AnalyticsRepository,
        cars: CarRepository,
        trips: TripRepository,
        dtc: DtcDescriptions?,
        maintenance: MaintenanceRepository? = null,
        events: TripEventRepository? = null,
        fuel: FuelRepository? = null,
        fuelPrefs: FuelPrefs? = null,
        expenses: ExpenseRepository? = null,
        sessions: SessionRepository? = null,
        stylePrefs: StylePrefs? = null,
        calibrations: AccelCalibrations? = null,
        dtcHistory: DtcRepository? = null,
        health: HealthRepository? = null,
        moduleScans: ModuleScanRepository? = null,
    ) : this(
        ToolContext(
            analytics, cars, trips, describeDtc = { codes, make -> dtc?.describeAll(codes, make).orEmpty() }, maintenance = maintenance, events = events,
            fuel = fuel, fuelPrefs = fuelPrefs, expenses = expenses, sessions = sessions,
            stylePrefs = stylePrefs, calibrations = calibrations, dtc = dtcHistory, health = health, moduleScans = moduleScans,
        ),
    )

    override fun registry(): ToolRegistry = ToolRegistry {
        tool(CarProfileTool(ctx))
        tool(TripStatsTool(ctx))
        tool(ListSessionsTool(ctx))
        tool(SessionStatsTool(ctx))
        tool(SensorSummaryTool(ctx))
        tool(FindingsTool(ctx))
        tool(DtcHistoryTool(ctx))
        tool(MaintenanceDueTool(ctx))
        tool(TrendsTool(ctx))
        tool(FuelLogTool(ctx))
        tool(ExpensesTool(ctx))
        tool(EngineMapTool(ctx))
        tool(DrivingStyleTool(ctx))
        tool(ReadinessHistoryTool(ctx))
        tool(HealthChecksTool(ctx))
        tool(ModuleDtcsTool(ctx))
    }

    /** The on-device model does not call tools: the same information as plain text (no JSON — it used to just paraphrase it). */
    override suspend fun digest(): String? = digest(DEFAULT_SECTIONS, DEFAULT_DAYS)

    /**
     * Digest of only the [sections] sections (tool names, in this order); [days] — period for trends and trips.
     * A section that couldn't be built is skipped.
     */
    override suspend fun digest(sections: List<String>, days: Int): String? {
        val parts = sections.distinct().mapNotNull { name ->
            runCatching {
                when (name) {
                    "carProfile" -> DigestText.section(name, CarProfileTool(ctx).json(NoArgs()))
                    TrendsTool.NAME -> DigestText.trends(TrendsTool(ctx).json(TrendsArgs(days)))
                    "tripStats" -> DigestText.section(name, TripStatsTool(ctx).json(PeriodArgs(days = days)))
                    "dtcHistory" -> DigestText.section(name, DtcHistoryTool(ctx).json(LimitArgs(15)))
                    "findings" -> DigestText.section(name, FindingsTool(ctx).json(LimitArgs(8)))
                    "maintenanceDue" -> DigestText.section(name, MaintenanceDueTool(ctx).json(NoArgs()))
                    FuelLogTool.NAME -> DigestText.section(name, FuelLogTool(ctx).json(DaysArgs(days)))
                    ExpensesTool.NAME -> DigestText.section(name, ExpensesTool(ctx).json(DaysArgs(days)))
                    "listSessions" -> DigestText.section(name, ListSessionsTool(ctx).json(ListSessionsArgs(limit = 1)))
                    ReadinessHistoryTool.NAME -> DigestText.section(name, ReadinessHistoryTool(ctx).json(LimitArgs(3)))
                    HealthChecksTool.NAME -> DigestText.section(name, HealthChecksTool(ctx).json(LimitArgs(1)))
                    ModuleDtcsTool.NAME -> DigestText.section(name, ModuleDtcsTool(ctx).json(NoArgs()))
                    else -> null
                }
            }.getOrNull()
        }
        return fitDigest(parts)
    }

    companion object {
        /** Digest without question routing: profile, six-month trends, DTCs, findings, maintenance, latest recording. */
        val DEFAULT_SECTIONS = listOf("carProfile", TrendsTool.NAME, "dtcHistory", "findings", "maintenanceDue", "listSessions")
        const val DEFAULT_DAYS = 180

        /**
         * Token budget of the digest (estimated as chars / 4, [PromptHygiene.estimateTokens]). The on-device model runs
         * with a 4 096-token context (LocalLlmRuntime, contextLength); the rest of the system prompt (rules, roles,
         * answer form) is ~900 tokens, the question and a short answer need ~800, which leaves ~2 400 for the data.
         * Each tool section is already capped by [Compact.MAX_BYTES]; this caps the sum when many sections are asked.
         */
        const val DIGEST_MAX_TOKENS = 2_400

        /** Sections in the given (priority) order while the estimate stays within [maxTokens]; the rest is dropped. */
        internal fun fitDigest(parts: List<String>, maxTokens: Int = DIGEST_MAX_TOKENS): String? {
            val kept = mutableListOf<String>()
            for (p in parts) {
                if (PromptHygiene.estimateTokens((kept + p).joinToString("\n")) > maxTokens) break
                kept += p
            }
            return kept.takeIf { it.isNotEmpty() }?.joinToString("\n")
        }
    }
}

/** Wiring: one line in AppModules. Without this module the chat works, but without vehicle data. */
val aiToolsModule = module {
    single<VehicleToolbox> {
        VehicleDataToolbox(
            get(), get(), get(), getOrNull(), getOrNull(), getOrNull(), getOrNull(), getOrNull(), getOrNull(), getOrNull(), getOrNull(), getOrNull(),
            dtcHistory = getOrNull(), health = getOrNull(), moduleScans = getOrNull(),
        )
    }
}
