package ru.voboost.voice.services.warnings

import ru.voboost.voice.config.WarningRule
import ru.voboost.voice.config.WarningsConfig

/**
 * Движок голосовых предупреждений (без Android — проверяется JVM-тестом).
 *
 * На вход — события машины (onState / onSpeed / onDoors / onTpms), периодически — tick(now).
 * На выход — предупреждения для озвучки.
 *
 * Правило срабатывает, когда условие держится [WarningRule.delayMs]; повторно — только после того,
 * как условие пропало и вернулось (или через repeat_sec, если задан), и не чаще cooldown_sec.
 * Правило с [WarningRule.from] срабатывает только на переходе from -> values.
 * Значение, побывавшее между тиками (импульс 0,1 с, например AC_PoorOUTAirQuality), тоже считается.
 * Правило с [WarningRule.suggest] после отказа ([decline]) молчит decline_cooldown_sec.
 */
class WarningEngine(config: WarningsConfig) {

    data class Alert(val ruleId: String, val phrase: String, val priority: String, val suggest: String? = null)

    private class Track {
        var since = NONE         // с какого момента условие выполняется
        var armed = true         // можно срабатывать (условие пропадало)
        var lastFired = Long.MIN_VALUE / 2
        var transitionAt = NONE  // момент перехода from -> values
        var declinedUntil = NONE // предложение отклонено — молчим до этого момента
    }

    private val rules = if (config.enabled) {
        config.rules.filter { it.enabled && it.group !in config.disabledGroups }
    } else emptyList()

    private val states = HashMap<String, Int>()
    private val pulses = HashMap<String, MutableSet<Int>>() // значения между тиками
    private val ac = HashMap<String, Int>()
    private val doors = HashMap<String, Int>()
    private val tpms = HashMap<String, Float>()
    private val tracks = HashMap<String, Track>()
    private var speed = 0

    /** VehicleState, которые нужны правилам (для начального опроса) */
    val watchedStates: Set<String> = rules.flatMap { listOfNotNull(it.state) + (it.requires?.keys ?: emptySet()) }.toSet()

    val hasRules: Boolean get() = rules.isNotEmpty()

    fun onState(name: String, value: Int, now: Long) {
        val prev = states[name]
        states[name] = value
        if (prev == value) return
        pulses.getOrPut(name) { HashSet() } += value
        for (rule in rules) {
            if (rule.type == "state" && rule.state == name && rule.from != null &&
                prev != null && prev in rule.from && value in rule.values) {
                track(rule.id).transitionAt = now
            }
        }
    }

    fun onSpeed(value: Int) {
        speed = value
    }

    fun onAc(values: Map<String, Int>) {
        ac.putAll(values)
    }

    /** Срабатывание правила [ruleId] без условий — для проверки фразы и предложения (adb TEST_WARNING) */
    fun alertFor(ruleId: String): Alert? =
        rules.firstOrNull { it.id == ruleId }?.let { Alert(it.id, it.phrase, it.priority, it.suggest) }

    /** Предложение правила [ruleId] отклонено: не предлагать decline_cooldown_sec */
    fun decline(ruleId: String, now: Long) {
        val rule = rules.firstOrNull { it.id == ruleId } ?: return
        track(ruleId).declinedUntil = now + rule.declineCooldownSec * 1000L
    }

    fun onDoors(values: Map<String, Int>) {
        doors.putAll(values)
    }

    fun onTpms(values: Map<String, Float>) {
        tpms.putAll(values)
    }

    fun tick(now: Long): List<Alert> {
        val alerts = mutableListOf<Alert>()
        for (rule in rules) {
            when (rule.type) {
                "state" -> evaluateState(rule, now)?.let { alerts += it }
                "door" -> for ((field, phrase) in rule.fields ?: emptyMap()) {
                    val open = doors[field] == 1
                    level(rule, "${rule.id}:$field", open && commonConditions(rule), now, phrase, null)?.let { alerts += it }
                }
                "tpms" -> for ((wheel, pressure) in tpms) {
                    val threshold = rule.threshold ?: continue
                    // 0 и меньше — нет данных; гистерезис 0.1 бар, чтобы не дёргалось на границе
                    val low = pressure > 0f && (pressure < threshold ||
                              (track("${rule.id}:$wheel").since != NONE && pressure < threshold + 0.1f))
                    val phrase = rule.phrase.replace("{wheel}", WHEEL_NAMES[wheel] ?: wheel)
                        .replace("{value}", "%.1f".format(pressure))
                    level(rule, "${rule.id}:$wheel", low && commonConditions(rule), now, phrase, null)?.let { alerts += it }
                }
            }
        }
        pulses.clear()
        return alerts
    }

    private fun evaluateState(rule: WarningRule, now: Long): Alert? {
        val name = rule.state ?: return null
        val current = states[name] ?: return null
        // импульс между тиками: значение из values успело прийти и уйти
        val value = pulses[name]?.firstOrNull { it in rule.values } ?: current
        val matches = value in rule.values && commonConditions(rule)
        val phrase = rule.phrases?.get(value.toString()) ?: rule.phrase
        if (rule.from == null) return level(rule, rule.id, matches, now, phrase, value)

        // переход from -> values: ждём delay и проверяем, что значение удержалось
        val track = track(rule.id)
        if (track.transitionAt == NONE) return null
        if (!matches) {
            track.transitionAt = NONE
            return null
        }
        if (now - track.transitionAt < rule.delayMs) return null
        track.transitionAt = NONE
        return fire(rule, track, now, phrase, value)
    }

    /** Условие-уровень: сработать, когда держится delay; снова — после пропадания или через repeat_sec */
    private fun level(rule: WarningRule, key: String, condition: Boolean, now: Long,
                      phrase: String, value: Int?): Alert? {
        val track = track(key)
        if (!condition) {
            track.since = NONE
            track.armed = true
            return null
        }
        if (track.since == NONE) track.since = now
        if (now - track.since < rule.delayMs) return null
        val repeatDue = rule.repeatSec > 0 && now - track.lastFired >= rule.repeatSec * 1000L
        if (!track.armed && !repeatDue) return null
        return fire(rule, track, now, phrase, value)
    }

    private fun fire(rule: WarningRule, track: Track, now: Long, phrase: String, value: Int?): Alert? {
        if (now - track.lastFired < rule.cooldownSec * 1000L) return null
        if (track.declinedUntil != NONE && now < track.declinedUntil) return null
        track.lastFired = now
        track.armed = false
        if (phrase.isBlank()) return null
        val text = phrase.replace("{value}", value?.toString() ?: "").replace("{speed}", speed.toString())
        return Alert(rule.id, text, rule.priority, rule.suggest)
    }

    private fun commonConditions(rule: WarningRule): Boolean {
        if (speed < rule.minSpeed) return false
        if (rule.requiresAc?.all { (field, allowed) -> ac[field]?.let { it in allowed } ?: false } == false) return false
        return rule.requires?.all { (state, allowed) -> states[state]?.let { it in allowed } ?: false } ?: true
    }

    private fun track(key: String) = tracks.getOrPut(key) { Track() }

    companion object {
        private const val NONE = Long.MIN_VALUE
        val WHEEL_NAMES = mapOf("fl" to "переднем левом", "fr" to "переднем правом",
                                "rl" to "заднем левом", "rr" to "заднем правом")
    }
}
