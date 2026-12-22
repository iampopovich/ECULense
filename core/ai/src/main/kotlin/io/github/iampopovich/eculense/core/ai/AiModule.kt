package io.github.iampopovich.eculense.core.ai

import androidx.room.Room
import io.github.iampopovich.aikit.agent.Agent
import io.github.iampopovich.aikit.core.AiKit
import io.github.iampopovich.aikit.ui.AiChatController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.koin.android.ext.koin.androidContext
import org.koin.core.qualifier.named
import org.koin.dsl.module

/** Answers and learning outlive a screen: leaving the chat does not stop them. */
private val AI_SCOPE = named("ai-scope")

val aiModule = module {
    single<SecretCipher> { KeystoreCipher() }
    single { Room.databaseBuilder(androidContext(), AiChatDatabase::class.java, "ai_chat.db").build() }
    single<CoroutineScope>(AI_SCOPE) { CoroutineScope(SupervisorJob() + Dispatchers.Default) }
    single<AiKit> { createAiKit(androidContext(), get(), get<AiChatDatabase>().messages()) }
    single<Agent> { createAgent(androidContext(), get(), get(), getOrNull(), getOrNull(), get(AI_SCOPE)) }
    single<AiChatController> {
        val agent = get<Agent>()
        AiChatController(agent.gateway, get<AiKit>().chatPrefs, get(AI_SCOPE), contextAvailable = getOrNull<VehicleToolbox>() != null, onAnswer = agent::onAnswer)
    }
}
