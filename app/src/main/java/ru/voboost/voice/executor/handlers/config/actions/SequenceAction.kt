package ru.voboost.voice.executor.handlers.config.actions

import android.util.Log
import ru.voboost.voice.config.ActionConfig
import ru.voboost.voice.executor.handlers.config.ActionContext
import ru.voboost.voice.executor.handlers.config.ConfigActionHandler.Companion.TAG
import ru.voboost.voice.executor.handlers.config.IActionHandler

/** Шаги по порядку; неудача обязательного шага останавливает последовательность */
class SequenceAction : IActionHandler {

    override val type = "sequence"

    override fun execute(action: ActionConfig, context: ActionContext): Boolean {
        for (step in action.steps ?: emptyList()) {
            if (step.optional == true) {
                // Причина отказа необязательного шага не должна попасть в ответ, а его данные
                // при успехе — должны ("Открываю бак, можно заправить {liters}")
                val stepParams = mutableMapOf<String, String>()
                if (context.run(step, stepParams)) context.params.putAll(stepParams)
                else Log.i(TAG, "Optional step skipped: ${step.command ?: step.type}")
            }
            else if (!context.run(step)) {
                Log.w(TAG, "Sequence stopped at: ${step.command ?: step.type}")
                return false
            }
            step.delayMs?.let { Thread.sleep(it) }
        }
        return true
    }
}
