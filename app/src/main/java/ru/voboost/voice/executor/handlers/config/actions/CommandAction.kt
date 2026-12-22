package ru.voboost.voice.executor.handlers.config.actions

import android.util.Log
import ru.voboost.voice.config.ActionConfig
import ru.voboost.voice.executor.handlers.config.ActionContext
import ru.voboost.voice.executor.handlers.config.ConfigActionHandler.Companion.TAG
import ru.voboost.voice.executor.handlers.config.IActionHandler

/** Выполнение другой команды по id */
class CommandAction(private val commandRunner: (String, String, Map<String, String>) -> Boolean) : IActionHandler {

    override val type = "command"

    override fun execute(action: ActionConfig, context: ActionContext): Boolean {
        val id = action.command ?: return false.also { Log.e(TAG, "command step without id") }
        return commandRunner(id, action.zone ?: context.zone, action.params ?: emptyMap())
    }
}
