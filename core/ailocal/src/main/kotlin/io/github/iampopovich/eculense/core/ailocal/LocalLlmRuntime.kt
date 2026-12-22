package io.github.iampopovich.eculense.core.ailocal

import ai.koog.prompt.executor.clients.litert.LiteRTClientConfig
import ai.koog.prompt.executor.clients.litert.LiteRTLLMClient
import ai.koog.prompt.executor.clients.litert.LiteRTLLMProvider
import ai.koog.prompt.executor.clients.litert.LiteRTLLModels
import ai.koog.prompt.executor.llms.MultiLLMPromptExecutor
import ai.koog.prompt.executor.model.PromptExecutor
import ai.koog.prompt.dsl.prompt
import ai.koog.prompt.message.MessagePart
import ai.koog.prompt.llm.LLMCapability
import ai.koog.prompt.llm.LLModel
import android.util.Log
import com.google.ai.edge.litertlm.Backend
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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Execution via Koog: `LiteRTLLMClient` (prompt-executor-litert-client 1.3.0-beta, LiteRT-LM 0.11) behind
 * [OnDeviceLlm]; the assistant talks to it like to a cloud provider, only without tools. Verified on
 * Xiaomi 14T Pro: Gemma 4 E2B runs on CPU and GPU. The client (and the engine with gigabytes of weights) lives between questions
 * and is recreated only when the model/backend changes or a cloud provider is selected.
 */
class LocalLlmRuntime(
    private val store: LocalModelStore,
    private val models: LocalModels,
    private val cacheDir: File,
    /** The app's native library directory, for the NPU backend (vendor dispatchers). */
    private val nativeLibDir: String? = null,
) : OnDeviceLlm {
    private val lock = Mutex()
    private var client: LiteRTLLMClient? = null
    private var executor: PromptExecutor? = null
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

        // Gemma 4 via the Koog client does not call tools (measured in 3.10), so vehicle data goes in as a digest (VehicleToolbox.digest).
        override suspend fun limits() = EngineLimits(toolCalls = false, contextTokens = CONTEXT_TOKENS)

        // The Koog LiteRT client does not stream: the whole answer arrives at once.
        override fun stream(request: LlmRequest): Flow<LlmChunk> = flow {
            val text = try {
                answer(request)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw LlmException(LlmProblem.OnDevice(e.message ?: e::class.simpleName.orEmpty()), cause = e)
            }
            if (text.isNotEmpty()) emit(LlmChunk.Text(text))
        }

        private suspend fun answer(request: LlmRequest): String {
            val (executor, llm) = load(active, model)
            val chat = prompt("ecu-chat") {
                system(request.system)
                request.turns.forEach { turn ->
                    when (turn) {
                        is LlmTurn.User -> user(turn.text)
                        is LlmTurn.Assistant -> assistant(turn.text)
                        is LlmTurn.ToolResults -> Unit // never: the model declares no tools
                    }
                }
            }
            return executor.execute(chat, llm).parts.filterIsInstance<MessagePart.Text>().joinToString("") { it.text }
        }
    }

    private suspend fun load(active: ActiveModel, model: LocalModel): Pair<PromptExecutor, LLModel> = lock.withLock {
        val file = models.file(active.packId) ?: throw IllegalStateException("model file of '${model.title}' was deleted — download it again or pick another model")
        val llm = LiteRTLLModels.models.firstOrNull { it.id == file.name }
            ?: LLModel(LiteRTLLMProvider, file.name, listOf(LLMCapability.Tools, LLMCapability.Completion), contextLength = CONTEXT_TOKENS.toLong())
        val wanted = active.packId to active.backend
        val ready = executor.takeIf { key == wanted }
        if (ready != null) return@withLock ready to llm
        closeLocked()
        val created = LiteRTLLMClient(
            LiteRTClientConfig(
                defaultModel = llm,
                modelsPath = file.parentFile!!.absolutePath,
                cacheDir = File(cacheDir, "litert").apply { mkdirs() }.absolutePath,
                backend = backend(active.backend),
            ),
        )
        val loaded = MultiLLMPromptExecutor(created)
        client = created
        executor = loaded
        key = wanted
        Log.i(BenchService.TAG, "client for ${file.name} on ${active.backend}")
        loaded to llm
    }

    override suspend fun deactivate() {
        store.deactivate()
        release()
    }

    /** Release the engine (model/backend change, file deletion, cloud selected). */
    suspend fun release() = lock.withLock { closeLocked() }

    private fun closeLocked() {
        runCatching { client?.close() }
        client = null
        executor = null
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
