package ru.voboost.voice.executor.handlers.config.actions

import android.util.Log
import ru.voboost.voice.config.ActionConfig
import ru.voboost.voice.executor.handlers.config.ActionContext
import ru.voboost.voice.executor.handlers.config.ConfigActionHandler.Companion.TAG
import ru.voboost.voice.executor.handlers.config.IActionHandler
import ru.voboost.voice.executor.handlers.config.valueFrom
import ru.voboost.voice.executor.handlers.config.vehicleStateOrNull
import ru.voboost.voice.services.canbus.CanBusServiceManager

class VehicleStateAction(private val canBusManager: CanBusServiceManager) : IActionHandler {

    override val type = "vehicle_state"

    override fun execute(action: ActionConfig, context: ActionContext): Boolean {
        val state = vehicleStateOrNull(action.state) ?: return false
        val value = action.valueFrom(context.phraseParams) ?: return false
        action.resetValue?.let { reset ->
            // Кэш CanBusService уже "включено" — повторная запись того же значения не срабатывает
            val current = canBusManager.getVehicleState(state)
            Log.d(TAG, "${action.state}: cached=$current target=$value")
            if (current == value) {
                Log.d(TAG, "${action.state}: cached $current, reset to $reset first")
                canBusManager.setVehicleState(state, reset)
                Thread.sleep(RESET_DELAY_MS)
            }
        }
        return canBusManager.setVehicleState(state, value)
    }

    private companion object {
        /** Пауза между сбросом (reset_value) и нужным значением */
        const val RESET_DELAY_MS = 500L
    }
}
