package ru.voboost.voice.nlu.slots

import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import ru.voboost.voice.config.AppConfig
import ru.voboost.voice.config.CommandConfig
import java.io.File

/** Шаблон по основам слов: распознавание дало другое окончание ("мойки" вместо "мойке") */
class SlotNluStemTest {

    private val assets = File("src/main/assets")
    private val lexicon = SlotLexicon(File(assets, "lexicon.json").readText())

    private fun command(id: String, vararg patterns: String) =
        CommandConfig(id, true, patterns.toList(), false, null, null)

    private fun ids(nlu: SlotNlu, text: String) = nlu.parse(text).commands.map { it.id }

    @Test
    fun stemDropsVowelEndings() {
        assertEquals("мойк", SlotNlu.stem("мойке"))
        assertEquals("мойк", SlotNlu.stem("мойки"))
        assertEquals("питан", SlotNlu.stem("питания"))
        assertEquals("окно", SlotNlu.stem("окно"))  // короткие слова не трогаются
    }

    @Test
    fun configPhraseWithOtherEnding() {
        val config = Gson().fromJson(File(assets, "config.json").readText(), AppConfig::class.java)
        val nlu = SlotNlu(lexicon, config.commands)
        // Без основ "не" уходило в отрицание
        assertEquals(listOf("power_hold_mode"), ids(nlu, "не выключай питания"))
        assertEquals(listOf("battery_precondition_on"), ids(nlu, "включи термо подготовку"))
    }

    @Test
    fun scenarioPhraseWithOtherEnding() {
        val nlu = SlotNlu(lexicon, listOf(command("scenario_car_wash", "мы на мойке"),
                                          command("wash_smart_mode", "на мойке")))
        assertEquals(listOf("scenario_car_wash"), ids(nlu, "мы на мойки"))
    }

    @Test
    fun ambiguousStemIsIgnored() {
        val nlu = SlotNlu(lexicon, listOf(command("a", "открой двери"), command("b", "открой дверь")))
        assertEquals(listOf("a"), ids(nlu, "открой двери"))
        assertNotEquals(listOf("a"), ids(nlu, "открой двере"))
        assertNotEquals(listOf("b"), ids(nlu, "открой двере"))
    }
}
