package ru.voboost.voice.services.warnings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.voboost.voice.config.WarningRule
import ru.voboost.voice.config.WarningsConfig

class WarningEngineTest {

    private fun engine(vararg rules: WarningRule, disabledGroups: List<String> = emptyList()) =
        WarningEngine(WarningsConfig(enabled = true, disabledGroups = disabledGroups, rules = rules.toList()))

    private val belt = WarningRule(id = "belt", group = "safety", state = "acu_driverSeatBeltSts", values = listOf(0),
                                   minSpeed = 10, delayMs = 3000, repeatSec = 60, cooldownSec = 60,
                                   phrase = "Пристегните ремень")

    @Test
    fun levelRuleWaitsDelayAndRepeats() {
        val e = engine(belt)
        e.onState("acu_driverSeatBeltSts", 0, 0)
        e.onSpeed(5)
        assertTrue("стоим — молчим", e.tick(10_000).isEmpty())
        e.onSpeed(50)
        assertTrue("условие только началось", e.tick(11_000).isEmpty())
        assertEquals(listOf("Пристегните ремень"), e.tick(14_100).map { it.phrase })
        assertTrue("не повторяем раньше repeat", e.tick(30_000).isEmpty())
        assertEquals(1, e.tick(74_200).size)
        e.onState("acu_driverSeatBeltSts", 1, 75_000)
        assertTrue("пристегнулся — тишина", e.tick(140_000).isEmpty())
    }

    @Test
    fun transitionRuleFiresOnlyOnFromToChange() {
        val acc = WarningRule(id = "acc_off", state = "MRR_ACC_MODE", from = listOf(3, 4, 5), values = listOf(1, 2),
                              delayMs = 500, cooldownSec = 5, phrase = "Круиз отключён")
        val e = engine(acc)
        e.onState("MRR_ACC_MODE", 2, 0)           // начальное состояние standby — не переход
        assertTrue(e.tick(1_000).isEmpty())
        e.onState("MRR_ACC_MODE", 3, 2_000)       // активировали
        e.onState("MRR_ACC_MODE", 2, 3_000)       // отключился
        assertTrue("ждём delay", e.tick(3_200).isEmpty())
        assertEquals(listOf("Круиз отключён"), e.tick(3_600).map { it.phrase })
        assertTrue(e.tick(10_000).isEmpty())
    }

    @Test
    fun phrasesByValueRequiresAndDisabledGroups() {
        val isa = WarningRule(id = "isa", group = "speed", state = "ISA_ISLC_STATUS", values = listOf(7),
                              requires = mapOf("ISA_ISLC_OVER_SPEED_WARNING_SWITCH" to listOf(2)),
                              cooldownSec = 10, phrase = "Превышение")
        val distract = WarningRule(id = "d", group = "dms", state = "DMS_DISTRACT_LEVEL_STS", values = listOf(1, 2),
                                   phrases = mapOf("1" to "Следите за дорогой", "2" to "Не отвлекайтесь"))
        val e = engine(isa, distract, disabledGroups = listOf("dms"))
        e.onState("ISA_ISLC_OVER_SPEED_WARNING_SWITCH", 1, 0)
        e.onState("ISA_ISLC_STATUS", 7, 0)
        e.onState("DMS_DISTRACT_LEVEL_STS", 2, 0)
        assertTrue("предупреждение ISA выключено в настройках, группа dms отключена", e.tick(100).isEmpty())
        e.onState("ISA_ISLC_OVER_SPEED_WARNING_SWITCH", 2, 200)
        assertEquals(listOf("Превышение"), e.tick(300).map { it.phrase })

        val e2 = engine(distract)
        e2.onState("DMS_DISTRACT_LEVEL_STS", 2, 0)
        assertEquals(listOf("Не отвлекайтесь"), e2.tick(100).map { it.phrase })
    }

    @Test
    fun tiresWithThreshold() {
        val tires = WarningRule(id = "tire", type = "tpms", threshold = 2.0f, delayMs = 1000, cooldownSec = 60,
                                phrase = "Низкое давление в {wheel} колесе: {value} бар")
        val e = engine(tires)
        e.onTpms(mapOf("fl" to 1.7f, "fr" to 2.4f, "rl" to -1f, "rr" to 2.3f))
        assertTrue(e.tick(0).isEmpty())
        val alerts = e.tick(1_500)
        assertEquals(1, alerts.size)
        assertTrue(alerts[0].phrase.startsWith("Низкое давление в переднем левом колесе: 1"))
    }

    private val poorAir = WarningRule(id = "air", group = "suggest", state = "AC_PoorOUTAirQuality", values = listOf(1),
                                      requiresAc = mapOf("airCirculationMode" to listOf(1)), minSpeed = 5,
                                      cooldownSec = 600, declineCooldownSec = 3600, suggest = "ac_recirc_on",
                                      phrase = "Воздух снаружи загрязнён. Включить рециркуляцию?")

    @Test
    fun pulseBetweenTicksFiresSuggestion() {
        val e = engine(poorAir)
        e.onSpeed(40)
        e.onAc(mapOf("airCirculationMode" to 1))
        e.onState("AC_PoorOUTAirQuality", 0, 0)
        assertTrue(e.tick(500).isEmpty())
        e.onState("AC_PoorOUTAirQuality", 1, 600)  // импульс 0,1 с — между тиками
        e.onState("AC_PoorOUTAirQuality", 0, 700)
        val alerts = e.tick(1_000)
        assertEquals(listOf("ac_recirc_on"), alerts.map { it.suggest })
        assertTrue("импульс учтён один раз", e.tick(1_500).isEmpty())
    }

    @Test
    fun suggestionNeedsAcStateAndRespectsDecline() {
        val e = engine(poorAir)
        e.onSpeed(40)
        e.onAc(mapOf("airCirculationMode" to 0))   // рециркуляция уже включена
        e.onState("AC_PoorOUTAirQuality", 1, 0)
        assertTrue(e.tick(100).isEmpty())
        e.onState("AC_PoorOUTAirQuality", 0, 200)
        e.tick(300)
        e.onAc(mapOf("airCirculationMode" to 1))
        e.onState("AC_PoorOUTAirQuality", 1, 1_000)
        assertEquals(1, e.tick(1_100).size)
        e.decline("air", 1_200)
        e.onState("AC_PoorOUTAirQuality", 0, 1_300)
        e.tick(1_400)
        e.onState("AC_PoorOUTAirQuality", 1, 700_000)  // после cooldown, но в пределах отказа
        assertTrue("после 'нет' молчим час", e.tick(700_100).isEmpty())
        e.onState("AC_PoorOUTAirQuality", 0, 700_200)
        e.tick(700_300)
        e.onState("AC_PoorOUTAirQuality", 1, 3_700_000)
        assertEquals(1, e.tick(3_700_100).size)
    }
}
