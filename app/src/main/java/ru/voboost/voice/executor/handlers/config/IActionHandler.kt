package ru.voboost.voice.executor.handlers.config

import ru.voboost.voice.config.ActionConfig

/** Обработчик одного типа действия: [type] — значение поля "type" в config.json */
interface IActionHandler {
    val type: String
    fun execute(action: ActionConfig, context: ActionContext): Boolean
}

/**
 * Данные одного выполнения.
 *
 * @property phraseParams параметры, распознанные из фразы ({place}, {level})
 * @property params параметры ответа; сюда же попадает причина отказа
 */
class ActionContext(val zone: String,
                    val phraseParams: Map<String, String>,
                    val params: MutableMap<String, String>,
                    private val runner: (ActionConfig, ActionContext) -> Boolean) {

    /** Выполнить вложенное действие (шаг сценария) */
    fun run(step: ActionConfig, params: MutableMap<String, String> = this.params): Boolean =
        runner(step, ActionContext(zone, phraseParams, params, runner))
}
