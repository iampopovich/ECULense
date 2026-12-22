package io.github.iampopovich.eculense.core.ailocal

import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.SamplerConfig
import io.github.iampopovich.aikit.core.EngineLimits
import io.github.iampopovich.aikit.core.LlmChunk
import io.github.iampopovich.aikit.core.LlmEngine
import io.github.iampopovich.aikit.core.LlmException
import io.github.iampopovich.aikit.core.LlmProblem
import io.github.iampopovich.aikit.core.LlmRequest
import io.github.iampopovich.aikit.core.LlmTurn
import io.github.iampopovich.aikit.core.ProviderInfo
import io.github.iampopovich.eculense.core.ai.OnDeviceLlm
import io.github.iampopovich.eculense.core.ai.OnDeviceRating
import io.github.iampopovich.eculense.core.ai.OnDeviceSummary
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Runs the selected model with LiteRT-LM for the assistant, which talks to it like to a cloud provider, only without
 * tools. LiteRT-LM is used directly: the Koog client on top of it neither streams nor stops, so after «Stop» the phone
 * went on computing the whole answer. The engine (gigabytes of weights) lives between questions and is recreated only
 * when the model or backend changes or a cloud provider is selected.
 */
class LocalLlmRuntime(
    private val store: LocalModelStore,
    private val models: LocalModels,
    private val cacheDir: File,
    /** The app's native library directory, for the NPU backend (vendor dispatchers). */
    private val nativeLibDir: String? = null,
) : OnDeviceLlm {
    /** Held for the whole answer: one question at a time, and the engine is not closed under it. */
    private val lock = Mutex()
    private var engine: Engine? = null

    /** The answer being generated, so that [release] does not wait for its end. */
    @Volatile private var running: LocalChat? = null
    private var key: Pair<String, BackendKind>? = null

    override val summary: Flow<OnDeviceSummary?> = combine(store.active, store.reports, models.models) { active, reports, list ->
        active ?: return@combine null
        val model = list.firstOrNull { it.packId == active.packId } ?: return@combine null
        val run = reports[active.packId]?.runs?.firstOrNull { it.backend == active.backend && it.ok }
        val verdict = reports[active.packId]?.verdict
        val rating = when (verdict) {
            Verdict.COMFORT -> OnDeviceRating.COMFORT
            Verdict.SLOW -> OnDeviceRating.SLOW
            Verdict.UNSUITABLE -> OnDeviceRating.UNSUITABLE
            null -> null
        }
        OnDeviceSummary(model.title, active.backend.label, run?.decodeTokensPerSecond, rating)
    }

    override suspend fun engine(): LlmEngine? {
        val active = store.active.first() ?: return null
        val model = models.find(active.packId) ?: return null
        return LocalEngine(active, model)
    }

    /** The selected model as the assistant sees it. The weights load with the first question, not here. */
    private inner class LocalEngine(private val active: ActiveModel, private val model: LocalModel) : LlmEngine {
        override suspend fun provider() = ProviderInfo(PROVIDER_KEY, "On device", "${model.title} (${active.backend.label})", onDevice = true)

        // Gemma 4 on LiteRT-LM 0.11 does not call tools (measured through Koog in 3.10), so vehicle data goes in as a digest (VehicleToolbox.digest).
        override suspend fun limits() = EngineLimits(toolCalls = false, contextTokens = CONTEXT_TOKENS)

        override fun stream(request: LlmRequest): Flow<LlmChunk> = flow {
            lock.withLock {
                val chat = open(request)
                running = chat
                try {
                    emitAll(chat.answer().map { LlmChunk.Text(it) })
                } finally {
                    running = null
                }
            }
        }.catch { e ->
            if (e is CancellationException) throw e
            throw LlmException(LlmProblem.OnDevice(e.message ?: e::class.simpleName.orEmpty()), cause = e)
        }.flowOn(Dispatchers.IO)

        /** The digest in the system prompt differs from question to question, so every question is a new conversation. */
        private fun open(request: LlmRequest): LocalChat {
            // Tool results never come: the model declares no tools.
            val turns = request.turns.filter { it !is LlmTurn.ToolResults }
            val question = (turns.lastOrNull() as? LlmTurn.User)?.text ?: error("no question to answer")
            val conversation = load(active, model).createConversation(
                ConversationConfig(
                    systemInstruction = Contents.of(request.system),
                    initialMessages = turns.dropLast(1).map { turn ->
                        if (turn is LlmTurn.Assistant) Message.model(turn.text) else Message.user((turn as LlmTurn.User).text)
                    },
                    samplerConfig = SamplerConfig(topK = 10, topP = 0.95, temperature = 0.8),
                    automaticToolCalling = false,
                ),
            )
            return LiteRtChat(conversation, question)
        }
    }

    /** Call under [lock]. */
    private fun load(active: ActiveModel, model: LocalModel): Engine {
        val file = models.file(active.packId) ?: error("model file of '${model.title}' was deleted — download it again or pick another model")
        val wanted = active.packId to active.backend
        engine?.takeIf { key == wanted }?.let { return it }
        closeLocked()
        val created = Engine(
            EngineConfig(
                modelPath = file.absolutePath,
                backend = backend(active.backend),
                cacheDir = File(cacheDir, "litert").apply { mkdirs() }.absolutePath,
            ),
        )
        try {
            created.initialize()
        } catch (e: Throwable) {
            runCatching { created.close() }
            throw e
        }
        engine = created
        key = wanted
        Log.i(BenchService.TAG, "engine for ${file.name} on ${active.backend}")
        return created
    }

    override suspend fun deactivate() {
        store.deactivate()
        release()
    }

    /** Release the engine (model/backend change, file deletion, cloud selected); an answer in progress is interrupted. */
    suspend fun release() = withContext(Dispatchers.IO) {
        runCatching { running?.cancel() }
        lock.withLock { closeLocked() }
    }

    private fun closeLocked() {
        runCatching { engine?.close() }
        engine = null
        key = null
    }

    private fun backend(kind: BackendKind): Backend = when (kind) {
        BackendKind.CPU -> Backend.CPU()
        BackendKind.GPU -> Backend.GPU()
        BackendKind.NPU -> if (nativeLibDir != null) Backend.NPU(nativeLibDir) else Backend.NPU()
    }

    companion object {
        const val PROVIDER_KEY = "on-device"
        const val CONTEXT_TOKENS = 4_096
    }
}
