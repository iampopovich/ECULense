package io.github.iampopovich.eculense.core.ai

import io.github.iampopovich.aikit.core.AiTool
import io.github.iampopovich.aikit.core.EngineLimits
import io.github.iampopovich.aikit.core.TurnInput
import io.github.iampopovich.aikit.core.aiTool
import kotlinx.serialization.Serializable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the car app gives to the shared assistant: experts, rules and the decision about each question. */
class CarAssistantTest {
    @Serializable private class None

    private val toolbox = object : VehicleToolbox {
        override val tools: List<AiTool> = ExpertRoles.ALL.flatMap { it.tools }.distinct().map { aiTool<None>(it, "d") { "{}" } }
        override suspend fun digest(sections: List<String>, days: Int): String? = null
    }
    private val cloud = EngineLimits()
    private val phone = EngineLimits(toolCalls = false, contextTokens = 4_096)

    private fun ask(text: String, limits: EngineLimits = cloud, data: Boolean = true, tools: Boolean = true) =
        carRoute(TurnInput(text, data, "ru"), limits, tools)

    @Test
    fun `every role becomes an expert with its own tools and a title for the user`() {
        val pack = carPack(toolbox) { "T:" + it.id }
        assertEquals(ExpertRoles.ALL.map { it.id }, pack.experts.map { it.id })
        assertEquals("T:body", pack.experts.first { it.id == "body" }.title)
        ExpertRoles.ALL.forEach { r -> assertEquals(r.id, r.tools, pack.experts.first { it.id == r.id }.tools) }
        // Without :core:aitools the assistant still works, with nothing to call.
        assertTrue(carPack(null) { it.id }.experts.all { it.tools == emptySet<String>() })
    }

    @Test
    fun `body and wear experts know when a live specialist is needed`() {
        assertTrue("side members" in ExpertRoles.BODY.limits && "airbags" in ExpertRoles.BODY.limits)
        assertTrue("Brakes, steering" in ExpertRoles.DEFECT.limits)
        assertTrue("do not name a limit from memory" in ExpertRoles.DEFECT.prompt)
    }

    @Test
    fun `an overview asks several experts and passes the period on`() {
        val r = ask("как моя машина ведет себя последние полгода")
        assertEquals("usage", r.experts!!.first())
        assertTrue(r.experts!!.size > 1)
        assertTrue("days=180" in r.forAll && "dtcHistory" in r.forAll)
        // The form is for whoever answers the user, not for the experts.
        assertTrue("was → now" in r.forAnswer && "was → now" !in r.forAll)
    }

    @Test
    fun `an unknown question is left to the model, a greeting to nobody`() {
        assertNull(ask("а почему так?").experts)
        assertNull(ask("расскажи подробнее").experts)
        assertEquals(emptyList<String>(), ask("привет").experts)
        assertEquals("", ask("привет").forAll)
    }

    @Test
    fun `without the car data one expert answers and no tool is mentioned`() {
        listOf(ask("почему плавают обороты", data = false), ask("почему плавают обороты", tools = false)).forEach { r ->
            assertEquals(listOf("engine"), r.experts)
            assertEquals("", r.forAll)
        }
    }

    @Test
    fun `the model on the phone gets rules for the digest instead of tools`() {
        val r = ask("как машина вела себя за полгода", limits = phone)
        assertTrue("Car data" in r.forAll && "days=" !in r.forAll && "dtcHistory" !in r.forAll)
        // It cannot ask experts by itself, so an unknown question gets the overview.
        assertEquals("usage", ask("расскажи подробнее", limits = phone).experts!!.first())
    }

    @Test
    fun `texts for the model are English only`() {
        val cyrillic = Regex("[\\u0400-\\u04FF]")
        val texts = ExpertRoles.ALL.flatMap { listOf(it.title, it.focus, it.prompt, it.limits) } + ChatIntent.entries.map(SystemPrompts::answerForm) +
            listOf(SystemPrompts.ASSISTANT, SystemPrompts.RULES, SystemPrompts.REMEMBER, SystemPrompts.VEHICLE_DATA, SystemPrompts.DIGEST_RULES)
        texts.forEach { assertFalse(it, cyrillic.containsMatchIn(it)) }
        listOf("decimal separator", "Clearing a trouble code is not a repair", "no VIN and no coordinates").forEach { assertTrue(it, it in SystemPrompts.RULES) }
        assertTrue("Never note: VIN" in SystemPrompts.REMEMBER)
    }
}
