package ru.voboost.voice.executor.handlers.config.actions

import android.util.Log
import ru.voboost.voice.config.ActionConfig
import ru.voboost.voice.executor.handlers.AcButton
import ru.voboost.voice.executor.handlers.config.ActionContext
import ru.voboost.voice.executor.handlers.config.ConfigActionHandler.Companion.TAG
import ru.voboost.voice.executor.handlers.config.IActionHandler
import ru.voboost.voice.executor.handlers.config.acStateOrNull
import ru.voboost.voice.executor.handlers.config.readAcStatus
import ru.voboost.voice.services.canbus.CanBusServiceManager

/**
 * Кнопочный сигнал климата: значение 1 — "нажатие", переключает состояние.
 * Нажимаем, только если текущее состояние отличается от целевого.
 */
class AcToggleAction(private val canBusManager: CanBusServiceManager) : IActionHandler {

    override val type = "ac_toggle"

    override fun execute(action: ActionConfig, context: ActionContext): Boolean {
        val state = acStateOrNull(action.state) ?: return false
        val current = canBusManager.readAcStatus(action.status) ?: return false
        // выключение: нажимаем, только если сейчас включено (current == release_if)
        action.releaseIf?.let { active ->
            if (current != active) {
                Log.d(TAG, "${action.state} already off ($current)")
                return true
            }
            return canBusManager.setAirConditionState(state, 1)
        }
        val target = action.target ?: return false
        val result = AcButton.pressUntil(target,
                                         read = { canBusManager.readAcStatus(action.status) },
                                         press = { canBusManager.setAirConditionState(state, 1) })
        Log.i(TAG, "ac_toggle ${action.state}: $current -> $target: $result")
        return result == AcButton.Result.ALREADY || result == AcButton.Result.REACHED
    }
}
