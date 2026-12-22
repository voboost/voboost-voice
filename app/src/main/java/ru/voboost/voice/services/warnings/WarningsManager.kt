package ru.voboost.voice.services.warnings

import android.os.SystemClock
import android.util.Log
import com.qinggan.canbus.AirCondition
import com.qinggan.canbus.CanBusListener
import com.qinggan.canbus.DoorStatus
import com.qinggan.canbus.TPMSInfo
import com.qinggan.canbus.VehicleState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import ru.voboost.voice.config.WarningsConfig
import ru.voboost.voice.services.canbus.CanBusServiceManager
import ru.voboost.voice.services.canbus.ICanBusServiceConnectionCallback
import ru.voboost.voice.services.speech.ISpeechService
import ru.voboost.voice.services.speech.SpeechService

/**
 * Голосовые предупреждения по событиям CanBusService (правила — config.json "warnings").
 * Логика правил — [WarningEngine].
 */
class WarningsManager(private val scope: CoroutineScope,
                      config: WarningsConfig,
                      private val speechService: ISpeechService,
                      private val recorder: CanEventRecorder? = null)
    : ICanBusServiceConnectionCallback {

    companion object {
        const val TAG = "WarningsManager"
        private const val TICK_MS = 500L
    }

    private val engine = WarningEngine(config)
    private var canBusManager: CanBusServiceManager? = null
    private var registered = false
    private var tickJob: Job? = null

    /**
     * Предложение действия (правило с suggest): (команда, вопрос, ответ) -> прозвучало ли (ассистент свободен).
     * Задаёт сервис — StateMachine.suggest.
     */
    var suggester: ((commandId: String, question: String, onAnswer: (Boolean) -> Unit) -> Boolean)? = null

    private val listener = object : CanBusListener() {
        override fun onVehicleStateChanged(vehicle: VehicleState, state: Int) {
            synchronized(engine) { engine.onState(vehicle.name, state, now()) }
        }

        override fun onVehicleSpeedChanged(speed: Int) {
            synchronized(engine) { engine.onSpeed(speed) }
        }

        override fun onDoorStatusChanged(doorStatus: DoorStatus) {
            synchronized(engine) { engine.onDoors(doors(doorStatus)) }
        }

        override fun onTPMSInfoChange(tpmsInfo: TPMSInfo) {
            synchronized(engine) { engine.onTpms(tires(tpmsInfo)) }
        }

        override fun onAirConditionChanged(airCondition: AirCondition) {
            synchronized(engine) { engine.onAc(intFields(airCondition)) }
        }
    }

    override fun handlerConnected(canBusServiceManager: CanBusServiceManager) {
        if (!engine.hasRules) return
        canBusManager = canBusServiceManager
        registered = canBusServiceManager.registerCallback(listener)
        readInitialState(canBusServiceManager)
        tickJob?.cancel()
        tickJob = scope.launch {
            while (isActive) {
                val alerts = synchronized(engine) { engine.tick(now()) }
                for (alert in alerts) speak(alert)
                delay(TICK_MS)
            }
        }
        Log.i(TAG, "Warnings started: watching ${engine.watchedStates}")
    }

    override fun handlerDisconnected(canBusServiceManager: CanBusServiceManager) {
        release()
    }

    override fun handlerConnectionFailed(canBusServiceManager: CanBusServiceManager, error: String) {}

    /** Отладка: озвучить/предложить правило [ruleId] без проверки условий */
    fun trigger(ruleId: String) {
        val alert = synchronized(engine) { engine.alertFor(ruleId) }
        if (alert == null) Log.w(TAG, "No rule: $ruleId") else speak(alert)
    }

    fun release() {
        tickJob?.cancel()
        tickJob = null
        if (registered) canBusManager?.unregisterCallback(listener)
        registered = false
        canBusManager = null
    }

    /** Текущие значения при старте — события приходят только при изменении */
    private fun readInitialState(manager: CanBusServiceManager) {
        val now = now()
        synchronized(engine) {
            engine.onSpeed(manager.getVehicleSpeed())
            for (name in engine.watchedStates) {
                val state = runCatching { VehicleState.valueOf(name) }.getOrNull() ?: continue
                val value = manager.getVehicleState(state)
                if (value >= 0) engine.onState(name, value, now)
            }
            manager.getDoorStatus()?.let { engine.onDoors(doors(it)) }
            manager.getTPMSInfo()?.let { engine.onTpms(tires(it)) }
            manager.getAirCondition()?.let { engine.onAc(intFields(it)) }
        }
    }

    private fun speak(alert: WarningEngine.Alert) {
        Log.i(TAG, "Warning ${alert.ruleId}: ${alert.phrase}")
        recorder?.noteWarning(alert.ruleId, alert.phrase)
        alert.suggest?.let { commandId ->
            val asked = suggester?.invoke(commandId, alert.phrase) { accepted ->
                Log.i(TAG, "Suggestion ${alert.ruleId}: ${if (accepted) "accepted" else "declined"}")
                if (!accepted) synchronized(engine) { engine.decline(alert.ruleId, now()) }
            } ?: false
            if (!asked) Log.i(TAG, "Suggestion ${alert.ruleId} skipped: assistant busy")
            return
        }
        val priority = when (alert.priority) {
            "critical" -> SpeechService.PRIOR_CRITICAL
            "high" -> SpeechService.PRIOR_HIGH
            "low" -> SpeechService.PRIOR_LOW
            else -> SpeechService.PRIOR_MEDIUM
        }
        speechService.enqueue(alert.phrase, priority)
    }

    private fun doors(status: DoorStatus): Map<String, Int> = mapOf(
        "getFLDoor" to status.fLDoor, "getFRDoor" to status.fRDoor,
        "getRLDoor" to status.rLDoor, "getRRDoor" to status.rRDoor,
        "getBonnetDoor" to status.bonnetDoor)

    private fun tires(info: TPMSInfo): Map<String, Float> = mapOf(
        "fl" to info.mLeftFrontTirePressureValue, "fr" to info.mRightFrontTirePressureValue,
        "rl" to info.mLeftRearTirePressureValue, "rr" to info.mRightRearTirePressureValue)

    // Числовые поля AirCondition по именам (как в самописце CAN): "airCirculationMode" -> 1
    private fun intFields(obj: Any): Map<String, Int> =
        obj.javaClass.declaredFields
            .filter { !java.lang.reflect.Modifier.isStatic(it.modifiers) && it.type == Int::class.javaPrimitiveType }
            .associate { f ->
                f.isAccessible = true
                f.name to f.getInt(obj)
            }

    private fun now() = SystemClock.elapsedRealtime()
}
