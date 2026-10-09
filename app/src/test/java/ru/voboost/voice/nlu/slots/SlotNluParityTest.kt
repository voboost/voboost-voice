package ru.voboost.voice.nlu.slots

import com.google.gson.Gson
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.voboost.voice.config.AppConfig
import java.io.File

/**
 * Kotlin-разбор по слотам должен совпадать с Python-стендом (scripts/nlu_bench).
 *
 * Эталон: scripts/nlu_bench/golden_slots.json (python export_golden.py) —
 * результат "точное совпадение + слоты" для всех тестовых фраз стенда.
 * После изменения lexicon.json / config.json: перегенерировать эталон и прогнать тест.
 */
class SlotNluParityTest {

    private val assets = File("src/main/assets")
    private val golden = File("../scripts/nlu_bench/golden_slots.json")

    private fun createNlu(): SlotNlu {
        val config = Gson().fromJson(File(assets, "config.json").readText(), AppConfig::class.java)
        return SlotNlu(SlotLexicon(File(assets, "lexicon.json").readText()), config.commands)
    }

    @Test
    fun matchesPythonBench() {
        val nlu = createNlu()
        val cases = JsonParser.parseString(golden.readText()).asJsonArray.map { it.asJsonObject }
        assertTrue("golden file is empty", cases.isNotEmpty())

        val mismatches = mutableListOf<String>()
        for (case in cases) {
            val text = case.get("text").asString
            val expectedCommands = case.getAsJsonArray("commands").map { it.asString }
            val expectedStatus = case.get("status").asString
            val expectedTemp = case.get("temp")?.takeUnless { it.isJsonNull }?.asDouble

            val result = nlu.parse(text)
            val commands = when (result.status) {
                SlotParser.Status.CLARIFY -> listOf("?")
                else -> result.commands.map { it.id }
            }
            val status = when (result.status) {
                SlotParser.Status.OK -> "ok"
                SlotParser.Status.CLARIFY -> "clarify"
                SlotParser.Status.NONE -> "none"
                SlotParser.Status.NEGATION -> "neg"
                SlotParser.Status.UNSUPPORTED -> "unsupported"
            }
            val temp = result.commands.firstNotNullOfOrNull { it.temp }
            val expectedParams = case.getAsJsonArray("params").map { p ->
                p.asJsonObject.entrySet().associate { (k, v) -> k to v.asString }
            }
            val params = if (result.status == SlotParser.Status.CLARIFY) listOf(emptyMap())
                         else result.commands.map { it.params }

            if (commands != expectedCommands || status != expectedStatus || temp != expectedTemp ||
                params != expectedParams) {
                mismatches += "'$text': python=$expectedCommands/$expectedStatus/$expectedTemp/$expectedParams " +
                              "kotlin=$commands/$status/$temp/$params | ${result.trace}"
            }
        }
        mismatches.take(30).forEach { println(it) }
        assertEquals("Kotlin != Python on ${mismatches.size} of ${cases.size} phrases", 0, mismatches.size)
    }

    @Test
    fun dialogMatchesPythonBench() {
        val nlu = createNlu()
        val lexicon = SlotLexicon(File(assets, "lexicon.json").readText())
        val dialog = SlotDialog(lexicon, continuationTtlMs = 30_000, undoTtlMs = 60_000) { text, seed ->
            nlu.parse(text, seed)
        }
        val dialogs = JsonParser.parseString(File("../scripts/nlu_bench/golden_dialog.json").readText())
            .asJsonArray.map { it.asJsonObject }
        assertTrue("dialog golden file is empty", dialogs.isNotEmpty())

        val mismatches = mutableListOf<String>()
        for (d in dialogs) {
            dialog.reset()
            var nowMs = 0L
            for (turnJson in d.getAsJsonArray("turns").map { it.asJsonObject }) {
                val text = turnJson.get("text").asString
                nowMs += (turnJson.get("pause_sec").asDouble * 1000).toLong()
                val expected = turnJson.getAsJsonArray("commands").map { it.asString }
                val turn = dialog.turn(text, nowMs)
                val got = (if (turn.undo) listOf("!undo") else emptyList()) +
                          (if (turn.status == SlotParser.Status.CLARIFY) listOf("?") else turn.commands.map { it.id })
                if (got != expected) {
                    mismatches += "${d.get("name").asString} '$text': python=$expected kotlin=$got | ${turn.trace}"
                }
            }
        }
        mismatches.take(30).forEach { println(it) }
        assertEquals("Kotlin != Python on ${mismatches.size} dialog turns", 0, mismatches.size)
    }

    @Test
    fun multiCommandSegments() {
        val result = createNlu().parse("включи кондиционер и поставь двадцать два с половиной градуса")
        assertEquals(listOf("ac_open", "ac_set_temp"), result.commands.map { it.id })
        assertEquals("поставь 22.5 градуса", result.commands[1].segment)
        assertEquals(22.5, result.commands[1].temp!!, 0.001)
    }
}
