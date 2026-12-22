package io.github.iampopovich.eculense.feature.aisettings

import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.Composable
import io.github.iampopovich.aikit.agent.Agent
import io.github.iampopovich.aikit.core.AiKit
import io.github.iampopovich.aikit.ui.AiArtifactsScreen
import io.github.iampopovich.aikit.ui.AiMemoryScreen
import io.github.iampopovich.aikit.ui.AiSkillsScreen
import io.github.iampopovich.aikit.ui.agentMemorySections
import io.github.iampopovich.eculense.core.navigation.AiArtifactsDestination
import io.github.iampopovich.eculense.core.navigation.AiMemoryDestination
import io.github.iampopovich.eculense.core.navigation.AiSettingsDestination
import io.github.iampopovich.eculense.core.navigation.AiSkillsDestination
import io.github.iampopovich.eculense.core.navigation.BuildCapabilities
import io.github.iampopovich.eculense.core.navigation.Hub
import io.github.iampopovich.eculense.core.navigation.HubEntry
import io.github.iampopovich.eculense.core.navigation.LocalModelDestination
import io.github.iampopovich.eculense.core.navigation.RouteHandler
import org.koin.compose.koinInject
import org.koin.core.annotation.KoinExperimentalAPI
import org.koin.core.qualifier.named
import org.koin.dsl.module
import org.koin.dsl.navigation3.navigation

/** AI settings — an item in the «Настройки» hub (and the target of the settings button in the chat). */
@OptIn(KoinExperimentalAPI::class)
val aiSettingsModule = module {
    // «На устройстве» — only if the :core:ailocal module is included (its screen and OnDeviceLlm); the cloud build
    // (BuildCapabilities.onDeviceModels = false) shows a hint about the «Локально» build instead of the item.
    navigation<AiSettingsDestination> {
        AiSettingsRoute(
            kit = get(),
            onDevice = getOrNull(),
            onDeviceRoute = getAll<RouteHandler>().any { it.routeClass == LocalModelDestination::class },
            onDeviceInOtherBuild = getOrNull<BuildCapabilities>()?.onDeviceModels == false,
        )
    }
    navigation<AiMemoryDestination> { MemoryRoute() }
    navigation<AiSkillsDestination> { AiSkillsScreen(koinInject(), onBack = rememberBack()) }
    navigation<AiArtifactsDestination> { AiArtifactsScreen(koinInject(), onBack = rememberBack()) }
    single(named("aisettings-hub")) {
        HubEntry(Hub.SETTINGS, AiSettingsDestination, R.string.aisettings_hub_title, R.string.aisettings_hub_subtitle, R.drawable.ic_ai_settings, order = 20)
    }
}

@Composable
private fun MemoryRoute(kit: AiKit = koinInject(), agent: Agent = koinInject()) {
    AiMemoryScreen(kit, onBack = rememberBack(), sections = agentMemorySections(agent))
}

/** The screens of the kit draw a back arrow: it does the same as the system Back. */
@Composable
private fun rememberBack(): () -> Unit {
    val dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    return { dispatcher?.onBackPressed() }
}
