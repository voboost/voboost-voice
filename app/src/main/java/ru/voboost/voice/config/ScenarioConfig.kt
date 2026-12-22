package ru.voboost.voice.config

import com.google.gson.annotations.SerializedName

/**
 * Файл сценариев scenarios.json: /storage/emulated/0/Android/data/ru.voboost.voice/files/scenarios.json
 * (переопределение) или assets/scenarios.json. Отдельно от config.json — пользовательские данные,
 * в будущем редактируются из UI.
 */
data class ScenariosFile(@SerializedName("scenarios") val scenarios: List<ScenarioConfig> = emptyList())

/**
 * Сценарий: несколько действий одной фразой. При загрузке становится обычной командой
 * (распознавание по patterns, подтверждение, фразы, ограничения — как у команд), см. [toCommand].
 *
 * steps — шаги ActionConfig: ссылка на команду {"command":"seat_heat_on"} (+ zone, params) или любое
 * действие {"type":"vehicle_state",...}; delay_ms — пауза после шага; optional — неудача шага
 * не делает сценарий неудачным (например, обогрев руля только с места водителя);
 * неудача обязательного шага останавливает сценарий.
 */
data class ScenarioConfig(@SerializedName("id") val id: String = "",
                          @SerializedName("enabled") val enabled: Boolean = true,
                          @SerializedName("patterns") val patterns: List<String> = emptyList(),
                          @SerializedName("show_notification") val showNotification: Boolean = false,
                          @SerializedName("confirmation") val confirmation: ConfirmationCommandConfig? = null,
                          @SerializedName("phrases") val phrases: CommandPhrases? = null,
                          @SerializedName("requires") val requires: ActionRequires? = null,
                          @SerializedName("allowed_zones") val allowedZones: List<String>? = null,
                          @SerializedName("steps") val steps: List<ActionConfig> = emptyList()) {

    fun toCommand(): CommandConfig = CommandConfig(id = id,
                                                   enabled = enabled,
                                                   patterns = patterns,
                                                   showNotification = showNotification,
                                                   confirmation = confirmation,
                                                   phrases = phrases,
                                                   action = ActionConfig(type = "sequence",
                                                                         steps = steps,
                                                                         requires = requires,
                                                                         allowedZones = allowedZones))
}
