package ru.voboost.voice.config

import com.google.gson.annotations.SerializedName

/**
 * Голосовые предупреждения по событиям CanBusService (config.json "warnings").
 *
 * enabled — общий выключатель; disabled_groups — отключить группу целиком ("adas", "dms", ...)
 */
data class WarningsConfig(@SerializedName("enabled") val enabled: Boolean = true,
                          @SerializedName("disabled_groups") val disabledGroups: List<String> = emptyList(),
                          @SerializedName("rules") val rules: List<WarningRule> = emptyList())

/**
 * Правило предупреждения.
 *
 * type:
 *  - "state" — VehicleState [state] принимает значение из [values]
 *              (если задан [from] — только при переходе из этих значений)
 *  - "door"  — открыта дверь/капот: [fields] — геттер DoorStatus -> фраза ("getFLDoor": "Открыта ...")
 *  - "tpms"  — давление в шине ниже [threshold] (бар); фраза с {wheel} и {value}
 *
 * Условия: [min_speed] км/ч, [requires] — другие VehicleState должны иметь одно из значений
 * (например, включённый в настройках переключатель), [delay_ms] — условие должно держаться
 * (защита от дребезга), [cooldown_sec] — не чаще, [repeat_sec] — повторять, пока условие держится.
 *
 * [requires_ac] — поля климата (AirCondition, имена как в самописце CAN: "airCirculationMode": [1]).
 *
 * Фраза: [phrase] или [phrases] по значению ("2": "..."); подстановки {value}, {speed}.
 * priority: "critical" | "high" | "normal" | "low"
 *
 * Предложение действия: [suggest] — id команды; фраза становится вопросом "да/нет" (если ассистент свободен),
 * "да" — команда выполняется; "нет" или молчание — правило молчит [decline_cooldown_sec].
 */
data class WarningRule(@SerializedName("id") val id: String = "",
                       @SerializedName("enabled") val enabled: Boolean = true,
                       @SerializedName("group") val group: String = "",
                       @SerializedName("type") val type: String = "state",
                       @SerializedName("state") val state: String? = null,
                       @SerializedName("values") val values: List<Int> = emptyList(),
                       @SerializedName("from") val from: List<Int>? = null,
                       @SerializedName("requires") val requires: Map<String, List<Int>>? = null,
                       @SerializedName("requires_ac") val requiresAc: Map<String, List<Int>>? = null,
                       @SerializedName("fields") val fields: Map<String, String>? = null,
                       @SerializedName("threshold") val threshold: Float? = null,
                       @SerializedName("min_speed") val minSpeed: Int = 0,
                       @SerializedName("delay_ms") val delayMs: Long = 0,
                       @SerializedName("cooldown_sec") val cooldownSec: Int = 30,
                       @SerializedName("repeat_sec") val repeatSec: Int = 0,
                       @SerializedName("priority") val priority: String = "high",
                       @SerializedName("phrase") val phrase: String = "",
                       @SerializedName("phrases") val phrases: Map<String, String>? = null,
                       @SerializedName("suggest") val suggest: String? = null,
                       @SerializedName("decline_cooldown_sec") val declineCooldownSec: Int = 3600)

/**
 * Самописец CAN-событий для исследования (знаки, светофоры, смысл значений).
 * Пишет в /storage/emulated/0/Android/data/ru.voboost.voice/files/canlog/. Включается здесь или командой:
 *   adb shell am broadcast -a ru.voboost.voice.CAN_RECORD --ez on true
 *
 * phrases: лог распознанных команд и статуса NLU (files/phraselog/, см. PhraseLog)
 * phrase_audio: к каждой строке лога фраз — звук последних 8 с (files/phraseaudio/, только audio.source=multichannel)
 */
data class RecorderConfig(@SerializedName("enabled") val enabled: Boolean = false,
                          @SerializedName("phrases") val phrases: Boolean = true,
                          @SerializedName("phrase_audio") val phraseAudio: Boolean = true)
