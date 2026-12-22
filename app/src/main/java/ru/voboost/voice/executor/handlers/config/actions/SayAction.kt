package ru.voboost.voice.executor.handlers.config.actions

import ru.voboost.voice.config.ActionConfig
import ru.voboost.voice.executor.handlers.config.ActionContext
import ru.voboost.voice.executor.handlers.config.IActionHandler

/** Только ответ из phrases.success (например, "что ты умеешь") */
class SayAction : IActionHandler {

    override val type = "say"

    override fun execute(action: ActionConfig, context: ActionContext): Boolean = true
}
