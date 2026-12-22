package ru.voboost.voice.executor.handlers.config.actions

import android.util.Log
import ru.voboost.voice.config.ActionConfig
import ru.voboost.voice.executor.handlers.config.ActionContext
import ru.voboost.voice.executor.handlers.config.ConfigActionHandler.Companion.TAG
import ru.voboost.voice.executor.handlers.config.IActionHandler
import ru.voboost.voice.executor.handlers.config.acStateOrNull
import ru.voboost.voice.executor.handlers.config.readAcStatus
import ru.voboost.voice.services.canbus.CanBusServiceManager

class AcAdjustAction(private val canBusManager: CanBusServiceManager) : IActionHandler {

    override val type = "ac_adjust"

    override fun execute(action: ActionConfig, context: ActionContext): Boolean {
        val state = acStateOrNull(action.state) ?: return false
        val current = canBusManager.readAcStatus(action.status) ?: return false
        val newValue = (current + (action.delta ?: 0)).coerceIn(action.min ?: Int.MIN_VALUE,
                                                                 action.max ?: Int.MAX_VALUE)
        Log.d(TAG, "${action.state}: $current -> $newValue")
        return canBusManager.setAirConditionState(state, newValue)
    }
}
