package io.github.iampopovich.eculense.core.ai

import android.content.Context
import android.content.res.Configuration
import io.github.iampopovich.aikit.agent.Agent
import io.github.iampopovich.aikit.agent.DomainPack
import io.github.iampopovich.aikit.agent.Expert
import io.github.iampopovich.aikit.agent.Route
import io.github.iampopovich.aikit.context.contextSource
import io.github.iampopovich.aikit.core.AiKit
import io.github.iampopovich.aikit.core.AiKitConfig
import io.github.iampopovich.aikit.core.AiStorage
import io.github.iampopovich.aikit.core.AiStores
import io.github.iampopovich.aikit.core.EngineLimits
import io.github.iampopovich.aikit.core.TurnInput
import io.github.iampopovich.eculense.core.model.AppLanguage
import java.util.Locale
import kotlinx.coroutines.CoroutineScope

/** What makes the shared assistant (android-ai-kit) the assistant of a car owner. */
internal fun carPack(toolbox: VehicleToolbox?, title: (ExpertRole) -> String): DomainPack {
    val tools = toolbox?.tools.orEmpty()
    val names = tools.map { it.name }.toSet()
    return DomainPack(
        instructions = SystemPrompts.ASSISTANT,
        experts = ExpertRoles.ALL.map { r -> Expert(r.id, title(r), r.focus, r.prompt, r.limits, tools = r.tools intersect names) },
        tools = tools,
        remember = SystemPrompts.REMEMBER,
        rules = SystemPrompts.RULES,
    )
}

/**
 * The dispatcher's decision for the kit. With the car data off one expert is enough: the others would have nothing to
 * look at. A question without a single known word («and why?») is left to the model, which sees the dialog.
 */
internal fun carRoute(input: TurnInput, limits: EngineLimits, hasTools: Boolean, route: ChatRoute = ChatRouter.route(input.userText)): Route {
    val withData = input.useContext && hasTools
    val open = !route.recognized && limits.toolCalls && route.intent != ChatIntent.SMALLTALK
    val data = when {
        !withData || route.intent == ChatIntent.SMALLTALK -> ""
        limits.toolCalls -> SystemPrompts.VEHICLE_DATA + if (open) "" else "\n" + SystemPrompts.period(route.periodDays, withTools = true)
        else -> SystemPrompts.DIGEST_RULES + route.days?.let { "\n" + SystemPrompts.period(it, withTools = false) }.orEmpty()
    }
    return Route(
        experts = if (open) null else route.roles.map { it.id }.let { if (withData) it else it.take(1) },
        forAll = data,
        forAnswer = if (open) "" else SystemPrompts.answerForm(route.intent),
    )
}

internal fun createAiKit(context: Context, language: AppLanguage, dao: ChatMessageDao): AiKit = AiKit.create(
    context,
    AiKitConfig(
        // Names of files and keys that older versions wrote: never rename.
        storage = AiStorage(
            settingsDataStore = "llm_settings", chatPrefsDataStore = "ai_chat",
            keystoreAlias = "eculense_llm_keys", localDataStore = "ailocal", modelsDirectory = "packs",
        ),
        languageTag = language::tag,
        stores = AiStores(
            history = RoomChatHistory(dao),
            settingsMigrations = listOf(LegacyPrefs.connection),
            chatPrefsMigrations = listOf(LegacyPrefs.chat),
        ),
    ),
)

internal fun createAgent(context: Context, kit: AiKit, language: AppLanguage, toolbox: VehicleToolbox?, scope: CoroutineScope): Agent {
    val engine = kit.engine
    return kit.agent(
        pack = {
            val config = Configuration(context.resources.configuration).apply { setLocale(Locale.forLanguageTag(language.tag())) }
            val texts = context.createConfigurationContext(config)
            carPack(toolbox) { texts.getString(it.titleRes) }
        },
        scope = scope,
        sources = listOf(
            contextSource("car_data", "Car data", priority = 1, droppable = false) { input ->
                val route = ChatRouter.route(input.userText)
                if (engine.limits().toolCalls || route.digestSections.isEmpty()) null else toolbox?.digest(route.digestSections, route.periodDays)
            },
        ),
        route = { carRoute(it, engine.limits(), toolbox != null) },
    )
}
