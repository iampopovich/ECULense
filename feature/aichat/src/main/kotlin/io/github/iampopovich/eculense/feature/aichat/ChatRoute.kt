package io.github.iampopovich.eculense.feature.aichat

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import io.github.iampopovich.aikit.agent.Agent
import io.github.iampopovich.aikit.ui.AiChatController
import io.github.iampopovich.aikit.ui.AiChatScreen
import io.github.iampopovich.aikit.ui.ChatContextOptions
import io.github.iampopovich.aikit.ui.agentToolLabels
import io.github.iampopovich.eculense.core.navigation.AiSettingsDestination
import io.github.iampopovich.eculense.core.navigation.LocalNavigator
import kotlinx.coroutines.flow.first
import org.koin.compose.koinInject

/** Empty-chat suggestions: inserted into the input field (not sent automatically, since a request costs money). */
private val SUGGESTIONS = listOf(
    R.string.aichat_suggestion_half_year,
    R.string.aichat_suggestion_errors,
    R.string.aichat_suggestion_fuel,
    R.string.aichat_suggestion_service,
)

/** Tool names of :core:aitools → what the assistant looks at. */
internal val TOOL_LABELS: Map<String, Int> = mapOf(
    "carProfile" to R.string.aichat_tool_car_profile,
    "tripStats" to R.string.aichat_tool_trip_stats,
    "listSessions" to R.string.aichat_tool_list_sessions,
    "sessionStats" to R.string.aichat_tool_session_stats,
    "sensorSummary" to R.string.aichat_tool_sensor_summary,
    "findings" to R.string.aichat_tool_findings,
    "dtcHistory" to R.string.aichat_tool_dtc_history,
    "moduleDtcs" to R.string.aichat_tool_module_dtcs,
    "maintenanceDue" to R.string.aichat_tool_maintenance_due,
    "trends" to R.string.aichat_tool_trends,
    "fuelLog" to R.string.aichat_tool_fuel_log,
    "expenses" to R.string.aichat_tool_expenses,
    "engineMap" to R.string.aichat_tool_engine_map,
    "drivingStyle" to R.string.aichat_tool_driving_style,
    "readinessHistory" to R.string.aichat_tool_readiness,
    "healthChecks" to R.string.aichat_tool_health_checks,
)

/** [prefill] = a question from another screen («Ask the AI» on a trouble code): sent once, right after opening. */
@Composable
internal fun ChatRoute(prefill: String?, controller: AiChatController = koinInject(), agent: Agent = koinInject()) {
    val navigator = LocalNavigator.current
    var asked by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(prefill) {
        if (asked || prefill.isNullOrBlank()) return@LaunchedEffect
        // The saved dialog and the data switch must be loaded first, and a running answer finished.
        controller.state.first { it.loaded && !it.streaming }
        asked = true
        controller.send(prefill)
    }
    val labels = TOOL_LABELS.mapValues { stringResource(it.value) }
    AiChatScreen(
        controller = controller,
        onOpenSettings = { navigator.navigate(AiSettingsDestination) },
        modifier = Modifier.consumeSpaceBelow(),
        title = stringResource(R.string.aichat_hub_title),
        context = ChatContextOptions.Toggle(
            label = stringResource(R.string.aichat_use_car_data),
            consentItems = listOf(
                stringResource(R.string.aichat_consent_item_profile),
                stringResource(R.string.aichat_consent_item_trips),
                stringResource(R.string.aichat_consent_item_sensors),
                stringResource(R.string.aichat_consent_item_findings),
                stringResource(R.string.aichat_consent_item_maintenance),
                stringResource(R.string.aichat_consent_item_notes),
                stringResource(R.string.aichat_consent_not_sent),
            ),
            hintWithData = stringResource(R.string.aichat_empty_with_data),
        ),
        suggestions = SUGGESTIONS.map { stringResource(it) },
        toolLabel = agentToolLabels(agent) { labels[it] ?: it },
    )
}

/** The chat adds the whole keyboard height, but the bottom bar of the app already takes a part of it. */
@Composable
private fun Modifier.consumeSpaceBelow(): Modifier {
    val windowHeight = LocalWindowInfo.current.containerSize.height
    var below by remember { mutableIntStateOf(0) }
    return onGloballyPositioned { below = (windowHeight - it.boundsInWindow().bottom.toInt()).coerceAtLeast(0) }
        .consumeWindowInsets(WindowInsets(bottom = below))
}
