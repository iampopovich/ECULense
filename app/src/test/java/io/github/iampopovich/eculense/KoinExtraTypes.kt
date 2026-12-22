package io.github.iampopovich.eculense

import kotlin.reflect.KClass

/**
 * Constructor parameter types that are not Koin definitions (see [KoinGraphTest]): Android framework objects,
 * DataStores created inline, lambdas, primitives, files, navigation keys/classes passed as values, and value lists
 * built inside the definition.
 */
object KoinExtraTypes {
    val all: List<KClass<*>> = listOf(
        android.content.Context::class,
        android.app.Application::class,
        Class.forName("androidx.datastore.core.DataStore").kotlin,
        androidx.navigation3.runtime.NavKey::class,
        KClass::class,
        Function0::class,
        Function1::class,
        Function2::class,
        Function3::class,
        Function4::class,
        Function5::class,
        Long::class,
        Int::class,
        Boolean::class,
        Double::class,
        String::class,
        Map::class,
        java.io.File::class,
        io.github.iampopovich.eculense.core.backup.DbSource::class,
        // R-E: ExtendedSensors gets the active-car flow and the debug-only simulated signalsets (getAll, empty in release).
        kotlinx.coroutines.flow.Flow::class,
        io.github.iampopovich.eculense.core.obdb.SimulatedSignalset::class,
        // android-ai-kit builds these itself; Koin holds only the finished kit, agent and chat controller.
        io.github.iampopovich.aikit.core.AiKitConfig::class,
        io.github.iampopovich.aikit.core.LlmSettingsStore::class,
        io.github.iampopovich.aikit.core.ConnectionChecker::class,
        io.github.iampopovich.aikit.core.ChatPrefs::class,
        io.github.iampopovich.aikit.core.ChatHistoryStore::class,
        io.github.iampopovich.aikit.core.LlmEngine::class,
        io.github.iampopovich.aikit.core.LlmGateway::class,
        io.github.iampopovich.aikit.core.GenerationOptions::class,
        io.github.iampopovich.aikit.memory.MemoryStore::class,
        io.github.iampopovich.aikit.context.ProfileStore::class,
        io.github.iampopovich.aikit.agent.SkillLibrary::class,
        io.github.iampopovich.aikit.agent.ArtifactLibrary::class,
        io.github.iampopovich.aikit.agent.LearningOptions::class,
        io.github.iampopovich.aikit.local.LocalAi::class,
        Class.forName("io.github.iampopovich.aikit.core.TextFile").kotlin,
    ) + listOfNotNull(
        // R-F: the MQTT client is built inside the bridge definition; by name so the test compiles without :core:mqtt.
        runCatching { Class.forName("io.github.iampopovich.eculense.core.mqtt.MqttPublisher").kotlin }.getOrNull(),
    )
}
