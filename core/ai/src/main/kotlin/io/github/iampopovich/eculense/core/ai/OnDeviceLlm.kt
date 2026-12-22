package io.github.iampopovich.eculense.core.ai

import io.github.iampopovich.aikit.core.EngineLimits
import io.github.iampopovich.aikit.core.LlmChunk
import io.github.iampopovich.aikit.core.LlmEngine
import io.github.iampopovich.aikit.core.LlmRequest
import io.github.iampopovich.aikit.core.ProviderInfo
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow

/**
 * On-device model (implemented by the optional :core:ailocal module; without it — cloud providers only). While it is
 * selected, the chat runs through it and the saved cloud connection stays untouched.
 */
interface OnDeviceLlm {
    /**
     * The selected local model; null — none is selected. Must be cheap and not throw: it is asked whenever the chat
     * opens. The weights load in [LlmEngine.stream], failures come from there.
     */
    suspend fun engine(): LlmEngine?

    /** For the settings: what is selected and how the model did in the test; null — nothing selected. */
    val summary: Flow<OnDeviceSummary?>

    /** The user picked a cloud provider: the local model is no longer active (files are kept). */
    suspend fun deactivate()
}

/** Summary of the selected local model: «Gemma 4 E2B» on «GPU», 13 tok/s, comfortable; the UI formats it. */
data class OnDeviceSummary(
    val model: String,
    val backend: String,
    val decodeTokensPerSecond: Double? = null,
    val rating: OnDeviceRating? = null,
)

/** Speed test verdict of the selected local model. */
enum class OnDeviceRating { COMFORT, SLOW, UNSUITABLE }

/** The model on the phone while it is selected, otherwise the provider connected in the settings. */
internal class SwitchingEngine(private val cloud: LlmEngine, private val onDevice: OnDeviceLlm?) : LlmEngine {
    private suspend fun current(): LlmEngine = onDevice?.engine() ?: cloud

    override suspend fun provider(): ProviderInfo? = current().provider()

    override suspend fun limits(): EngineLimits = current().limits()

    override fun stream(request: LlmRequest): Flow<LlmChunk> = flow { emitAll(current().stream(request)) }
}
