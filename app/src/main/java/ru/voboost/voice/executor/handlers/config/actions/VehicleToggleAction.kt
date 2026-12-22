package ru.voboost.voice.executor.handlers.config.actions

import android.util.Log
import ru.voboost.voice.config.ActionConfig
import ru.voboost.voice.executor.handlers.config.ActionContext
import ru.voboost.voice.executor.handlers.config.ConfigActionHandler.Companion.TAG
import ru.voboost.voice.executor.handlers.config.IActionHandler
import ru.voboost.voice.executor.handlers.config.readLightStatus
import ru.voboost.voice.executor.handlers.config.vehicleStateOrNull
import ru.voboost.voice.services.canbus.CanBusServiceManager

/**
 * Кнопочный сигнал кузова/света (штатный VehicleAir для H97: прочитать состояние, нажать 1, если нужно).
 * Режимы фар: LAMP_SWITCH_POSITION_FB 0 авто, 1 ближний, 2 габариты, 3 выкл.
 * Состояние неизвестно — не нажимаем: кнопка может переключить в обратную сторону.
 */
class VehicleToggleAction(private val canBusManager: CanBusServiceManager) : IActionHandler {

    override val type = "vehicle_toggle"

    override fun execute(action: ActionConfig, context: ActionContext): Boolean {
        val state = vehicleStateOrNull(action.state) ?: return false
        val current = when (action.statusSource) {
            "light_status" -> canBusManager.readLightStatus(action.status)
            else -> vehicleStateOrNull(action.status)?.let { canBusManager.getVehicleState(it) }?.takeIf { it >= 0 }
        }
        Log.d(TAG, "vehicle_toggle ${action.state}: current=$current target=${action.target} releaseIf=${action.releaseIf}")
        return toggle(current, action.target, action.releaseIf) {
            canBusManager.setVehicleState(state, action.value ?: 1)
        }
    }

    internal companion object {
        fun toggle(current: Int?, target: Int?, releaseIf: Int?, press: () -> Boolean): Boolean {
            if (current == null) return false
            val needPress = if (releaseIf != null) current == releaseIf else current != target
            return if (needPress) press() else true
        }
    }
}
