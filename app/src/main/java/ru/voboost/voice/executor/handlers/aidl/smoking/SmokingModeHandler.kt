package ru.voboost.voice.executor.handlers.aidl.smoking

import android.util.Log
import com.qinggan.canbus.AirConditionState
import com.qinggan.canbus.VehicleState
import ru.voboost.voice.audio.MultiChannelAudioSource
import ru.voboost.voice.executor.CommandData
import ru.voboost.voice.executor.handlers.CommandResult
import ru.voboost.voice.executor.handlers.ICommandHandler
import ru.voboost.voice.services.canbus.CanBusServiceManager

/**
 * Сценарий "Давай покурим" (в штатной прошивке H56 не реализован — AC_SMOKING_MODE игнорируется).
 *
 * start ("давай покурим"):
 *  1. Окно говорящего — в положение проветривания (WINDOW_VENT)
 *  2. Климат — на внешнюю циркуляцию (AC_RECIRC_AIR — кнопка, нажимаем пока режим != внешний)
 *  3. Вентилятор +2 (если климат включён)
 *
 * stop ("покурили"):
 *  закрывает окно и возвращает циркуляцию и вентилятор, сохранённые при start
 */
class SmokingModeHandler(private val canBusManager: CanBusServiceManager) {

    companion object {
        const val TAG = "SmokingMode"
        // AirCondition.getAirCirculationMode(): 0 — внутренняя, 1 — внешняя, 2 — авто
        private const val CIRCULATION_OUTER = 1
        private const val BLOWER_DELTA = 2
        private const val BLOWER_MAX = 8
        private const val TOGGLE_RECHECK_DELAY_MS = 300L
        private const val TOGGLE_MAX_PRESSES = 3

        private val WINDOW_BY_ZONE = mapOf(
            MultiChannelAudioSource.ZONE_FRONT_LEFT to VehicleState.DRIVER_WINDOW_CONTROL,
            MultiChannelAudioSource.ZONE_FRONT_RIGHT to VehicleState.PAS_WIDOW_CONTROL,
            MultiChannelAudioSource.ZONE_SECOND_LEFT to VehicleState.LEFT_BACK_WINDOW_CONTROL,
            MultiChannelAudioSource.ZONE_SECOND_RIGHT to VehicleState.RIGHT_BACK_WINDOW_CONTROL)
    }

    /** Состояние до начала перекура */
    private data class Session(val window: VehicleState,
                               val circulationMode: Int?,
                               val blowerLevel: Int?)

    @Volatile private var session: Session? = null

    val start = object : ICommandHandler {
        override fun execute(commandData: CommandData): CommandResult = startSmoking(commandData)
    }

    val stop = object : ICommandHandler {
        override fun execute(commandData: CommandData): CommandResult = stopSmoking(commandData)
    }

    private fun windowForZone(zone: String?): VehicleState =
        WINDOW_BY_ZONE[zone] ?: VehicleState.DRIVER_WINDOW_CONTROL

    private fun startSmoking(commandData: CommandData): CommandResult {
        if (!canBusManager.isConnected()) {
            Log.w(TAG, "Not connected to CanBusService")
            return ICommandHandler.NEGATIVE_RESULT
        }
        val window = windowForZone(commandData.zone)
        val airCondition = canBusManager.getAirCondition()
        val acOn = airCondition?.airSWStatus == 1
        val circulation = airCondition?.airCirculationMode
        val blower = airCondition?.airWindSpeed

        // Если сценарий уже запущен — не затираем исходное состояние
        if (session == null) {
            session = Session(window, circulation, blower)
        }
        Log.i(TAG, "Start: zone=${commandData.zone}, window=$window, acOn=$acOn, circulation=$circulation, blower=$blower")

        val windowOk = canBusManager.setVehicleState(window, CanBusServiceManager.WINDOW_VENT)

        if (acOn) {
            setCirculation(CIRCULATION_OUTER)
            if (blower != null) {
                val newBlower = (blower + BLOWER_DELTA).coerceAtMost(BLOWER_MAX)
                canBusManager.setAirConditionState(AirConditionState.AC_BLOWER, newBlower)
            }
        }
        return CommandResult(windowOk)
    }

    private fun stopSmoking(commandData: CommandData): CommandResult {
        if (!canBusManager.isConnected()) {
            Log.w(TAG, "Not connected to CanBusService")
            return ICommandHandler.NEGATIVE_RESULT
        }
        val saved = session
        session = null
        val window = saved?.window ?: windowForZone(commandData.zone)
        Log.i(TAG, "Stop: window=$window, restore=$saved")

        val windowOk = canBusManager.setVehicleState(window, CanBusServiceManager.WINDOW_CLOSE)

        if (saved != null && canBusManager.getAirCondition()?.airSWStatus == 1) {
            saved.circulationMode?.let { setCirculation(it) }
            saved.blowerLevel?.let { canBusManager.setAirConditionState(AirConditionState.AC_BLOWER, it) }
        }
        return CommandResult(windowOk)
    }

    /**
     * AC_RECIRC_AIR — кнопка: каждое нажатие (значение 1) переключает режим.
     * Нажимаем, пока не получим нужный режим (как штатный VehicleAir).
     */
    private fun setCirculation(targetMode: Int) {
        repeat(TOGGLE_MAX_PRESSES) {
            val current = canBusManager.getAirCondition()?.airCirculationMode ?: return
            if (current == targetMode) return
            canBusManager.setAirConditionState(AirConditionState.AC_RECIRC_AIR, 1)
            Thread.sleep(TOGGLE_RECHECK_DELAY_MS)
        }
        Log.w(TAG, "Circulation mode did not reach $targetMode")
    }
}
