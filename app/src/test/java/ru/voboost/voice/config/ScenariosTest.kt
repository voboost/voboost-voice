package ru.voboost.voice.config

import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.voboost.voice.nlu.slots.SlotLexicon
import ru.voboost.voice.nlu.slots.SlotNlu
import java.io.File

/**
 * scenarios.json: ссылки шагов на существующие команды, id не пересекаются с командами,
 * фразы сценариев распознаются в сценарий (точный шаблон важнее разбора по словарю).
 */
class ScenariosTest {

    private val assets = File("src/main/assets")
    private val gson = Gson()
    private val config = gson.fromJson(File(assets, "config.json").readText(), AppConfig::class.java)
    private val scenarios = gson.fromJson(File(assets, "scenarios.json").readText(), ScenariosFile::class.java).scenarios

    @Test
    fun stepsReferenceExistingCommands() {
        val ids = config.commands.map { it.id }.toSet()
        assertTrue("no scenarios", scenarios.isNotEmpty())
        for (scenario in scenarios) {
            assertTrue("scenario '${scenario.id}' clashes with a command", scenario.id !in ids)
            assertTrue("scenario '${scenario.id}' has no steps", scenario.steps.isNotEmpty())
            for (step in scenario.steps) {
                val command = step.command ?: continue
                assertTrue("scenario '${scenario.id}': unknown command '$command'", command in ids)
            }
        }
        assertEquals("duplicate scenario ids", scenarios.size, scenarios.map { it.id }.toSet().size)
    }

    @Test
    fun patternsRecognizedAsScenario() {
        val commands = scenarios.filter { it.enabled }.map { it.toCommand() } + config.commands
        val nlu = SlotNlu(SlotLexicon(File(assets, "lexicon.json").readText()), commands)
        for (scenario in scenarios.filter { it.enabled }) {
            for (pattern in scenario.patterns) {
                val ids = nlu.parse(pattern).commands.map { it.id }
                assertEquals("'$pattern'", listOf(scenario.id), ids)
            }
        }
    }
}
