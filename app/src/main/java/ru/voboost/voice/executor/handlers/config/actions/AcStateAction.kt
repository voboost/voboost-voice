package ru.voboost.voice.executor.handlers.config.actions

import ru.voboost.voice.config.ActionConfig
import ru.voboost.voice.executor.handlers.config.ActionContext
import ru.voboost.voice.executor.handlers.config.IActionHandler
import ru.voboost.voice.executor.handlers.config.acStateOrNull
import ru.voboost.voice.executor.handlers.config.valueFrom
import ru.voboost.voice.services.canbus.CanBusServiceManager

class AcStateAction(private val canBusManager: CanBusServiceManager) : IActionHandler {

    override val type = "ac_state"

    override fun execute(action: ActionConfig, context: ActionContext): Boolean {
        val state = acStateOrNull(action.state) ?: return false
        val value = action.valueFrom(context.phraseParams) ?: return false
        return canBusManager.setAirConditionState(state, value)
    }
}
