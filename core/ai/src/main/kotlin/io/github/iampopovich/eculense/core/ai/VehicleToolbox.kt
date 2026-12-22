package io.github.iampopovich.eculense.core.ai

import io.github.iampopovich.aikit.core.AiTool

/**
 * Vehicle data for the assistant (implemented by :core:aitools; without it the chat works without data).
 * Read-only; responses are compact JSON without VIN or coordinates.
 */
interface VehicleToolbox {
    /** The active car is resolved when a tool is called, so one set serves every question. */
    val tools: List<AiTool>

    /**
     * The [sections] (tool names, in this order) as plain text, for a model on the phone that does not call tools: the
     * numbers are still computed by the app. [days] is the period for trends and trips. null means no data.
     */
    suspend fun digest(sections: List<String>, days: Int): String?
}
