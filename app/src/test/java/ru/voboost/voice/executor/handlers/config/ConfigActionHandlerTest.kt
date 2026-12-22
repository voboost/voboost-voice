package ru.voboost.voice.executor.handlers.config

import android.content.ContextWrapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.voboost.voice.config.ActionConfig
import ru.voboost.voice.config.ActionRequires
import ru.voboost.voice.config.CommandConfig
import ru.voboost.voice.executor.CommandData
import ru.voboost.voice.executor.handlers.config.actions.SequenceAction
import ru.voboost.voice.executor.handlers.config.actions.VehicleToggleAction
import ru.voboost.voice.executor.handlers.config.query.formatRaw
import ru.voboost.voice.services.canbus.CanBusServiceManager
import ru.voboost.voice.services.homeassistant.HomeAssistantClient

class ConfigActionHandlerTest {

    private class Recorder(override val type: String, private val result: Boolean) : IActionHandler {
        val executed = mutableListOf<ActionConfig>()
        override fun execute(action: ActionConfig, context: ActionContext): Boolean {
            executed += action
            context.params[type] = "done"
            return result
        }
    }

    private val ok = Recorder("ok", true)
    private val fail = Recorder("fail", false)
    private val restrictions = ActionRestrictions(CanBusServiceManager(ContextWrapper(null)), HomeAssistantClient())
    private val handler = ConfigActionHandler(listOf(ok, fail, SequenceAction()), restrictions)

    private fun run(action: ActionConfig, zone: String = "front_left") =
        handler.execute(CommandData(data = CommandConfig(id = "test", enabled = true, patterns = emptyList(), confirmation = null, phrases = null, action = action), phrase = "", zone = zone,
                                    params = emptyMap()))

    private fun sequence(vararg steps: ActionConfig) = ActionConfig(type = "sequence", steps = steps.toList())

    @Test
    fun sequenceStopsAtFailedRequiredStep() {
        assertFalse(run(sequence(ActionConfig(type = "fail"), ActionConfig(type = "ok"))).result)
        assertEquals(1, fail.executed.size)
        assertEquals(0, ok.executed.size)
    }

    @Test
    fun sequenceStopsAtDeniedStepAndKeepsReason() {
        val denied = ActionConfig(type = "ok", requires = ActionRequires(gear = listOf("Parking"), phrase = "no"))
        val result = run(sequence(denied, ActionConfig(type = "ok")))
        assertFalse(result.result)
        assertEquals(0, ok.executed.size)
        assertEquals("no", result.extractedParams[ConfigActionHandler.PARAM_DENIED_PHRASE])
    }

    @Test
    fun sequenceSkipsFailedOptionalStep() {
        val result = run(sequence(ActionConfig(type = "fail", optional = true), ActionConfig(type = "ok")))
        assertTrue(result.result)
        assertNull(result.extractedParams["fail"])
        assertEquals("done", result.extractedParams["ok"])
    }

    @Test
    fun zoneOverridesAction() {
        val action = ActionConfig(type = "ok", value = 1, state = "A",
                                  zones = mapOf("front_right" to ActionConfig(valueParam = "level", state = "B")))
        run(action, "front_right")
        assertEquals(ActionConfig(type = "ok", value = 1, state = "B", valueParam = "level"), ok.executed.single())
    }

    @Test
    fun unknownTypeFails() = assertFalse(run(ActionConfig(type = "nope")).result)

    @Test(expected = IllegalArgumentException::class)
    fun duplicateTypesRejected() {
        ConfigActionHandler(listOf(ok, Recorder("ok", true)), restrictions)
    }

    @Test
    fun everyFieldIsOverridden() {
        val fields = ActionConfig::class.java.declaredFields
            .filter { !java.lang.reflect.Modifier.isStatic(it.modifiers) && !it.isSynthetic && it.name != "zones" }
        assertTrue(fields.size > 30)
        for (field in fields) {
            field.isAccessible = true
            val value: Any = when (field.type) {
                String::class.java -> "x"
                Int::class.javaObjectType -> 1
                Long::class.javaObjectType -> 1L
                Double::class.javaObjectType -> 1.0
                Boolean::class.javaObjectType -> true
                Map::class.java -> mapOf("x" to 1)
                List::class.java -> listOf("x")
                ActionRequires::class.java -> ActionRequires(maxSpeed = 1)
                else -> error("unsupported field ${field.name}: ${field.type}")
            }
            val override = ActionConfig().also { field.set(it, value) }
            assertEquals(field.name, value, field.get(ActionConfig().overriddenBy(override)))
            assertEquals(field.name, value, field.get(override.overriddenBy(ActionConfig())))
        }
    }

    private fun toggle(current: Int?, target: Int? = null, releaseIf: Int? = null): Pair<Boolean, Int> {
        var presses = 0
        val result = VehicleToggleAction.toggle(current, target, releaseIf) { presses++; true }
        return result to presses
    }

    @Test
    fun vehicleToggle() {
        assertEquals(false to 0, toggle(null, target = 1))
        assertEquals(false to 0, toggle(null, releaseIf = 1))
        assertEquals(true to 0, toggle(1, target = 1))
        assertEquals(true to 1, toggle(0, target = 1))
        assertEquals(true to 0, toggle(0, releaseIf = 1))
        assertEquals(true to 1, toggle(1, releaseIf = 1))
    }

    @Test
    fun queryValueFormat() {
        assertEquals("7", formatRaw(7.0, ActionConfig()))
        assertEquals("33", formatRaw(40.0, ActionConfig(scale = -0.55, offset = 55.0, round = true)))
        assertNull(formatRaw(2047.0, ActionConfig(invalid = listOf(2047))))
    }
}
