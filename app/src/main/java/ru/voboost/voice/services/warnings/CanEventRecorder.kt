package ru.voboost.voice.services.warnings

import android.os.Bundle
import android.util.Log
import com.qinggan.canbus.AirCondition
import com.qinggan.canbus.CanBusListener
import com.qinggan.canbus.DoorStatus
import com.qinggan.canbus.GearState
import com.qinggan.canbus.LightStatus
import com.qinggan.canbus.RealityWarningInfo
import com.qinggan.canbus.SeatBelt
import com.qinggan.canbus.TPMSInfo
import com.qinggan.canbus.VehicleState
import com.qinggan.canbus.WindowStatus
import ru.voboost.voice.services.canbus.CanBusServiceManager
import ru.voboost.voice.services.canbus.ICanBusServiceConnectionCallback
import ru.voboost.voice.services.logging.RotatingLogFile

/**
 * Самописец CAN-событий для исследования: какие сигналы и значения приходят в поездке
 * (знаки ограничения скорости, светофоры, ACC/ICA, DMS, ремни, двери, шины, климат).
 *
 * Пишет в /storage/emulated/0/Android/data/ru.voboost.voice/files/canlog/can_<время>.log строки:
 *   время  STATE  ИМЯ  значение  speed=N
 *   время  RAW    538  0a 1b ...       — сырой кадр камеры MPC_state (0x21A) и 766, только при изменении
 *   время  DOOR / LIGHT / TPMS / BELT / REALITY  поля объекта
 *   время  AC / WINDOW  поля объекта — только при изменении (климат: рециркуляция, качество воздуха)
 *   время  GEAR  Parking / Drive / ...;  RAIN  уровень дождя
 *   время  WARN   id  фраза  speed=N — озвученное предупреждение ([WarningsManager])
 *
 * Ротация: файл до MAX_FILE_BYTES, затем новый; хранятся последние MAX_FILES файлов ([RotatingLogFile]).
 */
class CanEventRecorder : ICanBusServiceConnectionCallback {

    companion object {
        const val TAG = "CanEventRecorder"
        private const val SPEED_LOG_INTERVAL_MS = 1000L
        private const val MAX_FILE_BYTES = 10L * 1024 * 1024
        private const val MAX_FILES = 10
    }

    private val log = RotatingLogFile("canlog", "can_", MAX_FILE_BYTES, MAX_FILES, TAG)
    private var canBusManager: CanBusServiceManager? = null
    private var registered = false
    @Volatile private var recording = false
    @Volatile private var speed = 0
    private var lastSpeedLog = 0L
    private val lastRaw = HashMap<Int, String>()
    // Последняя записанная строка по типу события: климат и окна приходят часто и без изменений
    private val lastFields = HashMap<String, String>()

    val isRecording: Boolean get() = recording

    private val listener = object : CanBusListener() {
        override fun onVehicleStateChanged(vehicle: VehicleState, state: Int) =
            write("STATE\t${vehicle.name}\t$state\tspeed=$speed")

        override fun onVehicleSpeedChanged(speed: Int) {
            this@CanEventRecorder.speed = speed
            val now = System.currentTimeMillis()
            if (now - lastSpeedLog >= SPEED_LOG_INTERVAL_MS) {
                lastSpeedLog = now
                write("SPEED\t$speed")
            }
        }

        override fun onCanRawDataChanged(canID: Int, data: Bundle) {
            val bytes = data.getIntArray(canID.toString()) ?: return
            val hex = bytes.joinToString(" ") { "%02x".format(it and 0xFF) }
            synchronized(lastRaw) {
                if (lastRaw[canID] == hex) return
                lastRaw[canID] = hex
            }
            write("RAW\t$canID\t$hex\tspeed=$speed")
        }

        override fun onDoorStatusChanged(doorStatus: DoorStatus) = write("DOOR\t${fields(doorStatus)}")
        override fun onLightStatusChanged(lightStatus: LightStatus) = write("LIGHT\t${fields(lightStatus)}")
        override fun onTPMSInfoChange(tpmsInfo: TPMSInfo) = write("TPMS\t${fields(tpmsInfo)}")
        override fun onSeatBeltChanged(state: SeatBelt) = write("BELT\t${fields(state)}")
        override fun onRealityWarningInfoChange(realityWarningInfo: RealityWarningInfo) =
            write("REALITY\t${fields(realityWarningInfo)}")
        override fun onRealityWarningInfoChanged(key: Int, value: Int) = write("REALITY_KV\t$key\t$value")
        override fun onAirConditionChanged(airCondition: AirCondition) = writeIfChanged("AC", fields(airCondition))
        override fun onWindowsStatusChanged(state: WindowStatus) = writeIfChanged("WINDOW", fields(state))
        override fun onGearStatusChanged(gear: GearState) = write("GEAR\t${gear.name}\tspeed=$speed")
        override fun onRainFallLevelChanged(rainfallLevel: Int) = write("RAIN\t$rainfallLevel\tspeed=$speed")
    }

    override fun handlerConnected(canBusServiceManager: CanBusServiceManager) {
        canBusManager = canBusServiceManager
        if (isRecording) register()
    }

    override fun handlerDisconnected(canBusServiceManager: CanBusServiceManager) {
        registered = false
        canBusManager = null
    }

    override fun handlerConnectionFailed(canBusServiceManager: CanBusServiceManager, error: String) {}

    @Synchronized
    fun start() {
        if (recording) return
        recording = true
        synchronized(lastFields) { lastFields.clear() }
        log.open()
        register()
        // текущие значения ключевых сигналов — точка отсчёта
        canBusManager?.let { m ->
            write("SPEED\t${m.getVehicleSpeed()}")
            m.getDoorStatus()?.let { write("DOOR\t${fields(it)}") }
            m.getLightStatus()?.let { write("LIGHT\t${fields(it)}") }
            m.getTPMSInfo()?.let { write("TPMS\t${fields(it)}") }
            m.getGearStatus()?.let { write("GEAR\t${it.name}") }
            m.getAirCondition()?.let { writeIfChanged("AC", fields(it)) }
            m.getWindowStatus()?.let { writeIfChanged("WINDOW", fields(it)) }
        }
    }

    @Synchronized
    fun stop() {
        if (!recording) return
        recording = false
        log.close()
        if (registered) canBusManager?.unregisterCallback(listener)
        registered = false
        Log.i(TAG, "Recording stopped")
    }

    /** Записать озвученное предупреждение (если идёт запись) */
    fun noteWarning(ruleId: String, phrase: String) = write("WARN\t$ruleId\t$phrase\tspeed=$speed")

    private fun register() {
        if (registered) return
        registered = canBusManager?.registerCallback(listener) == true
    }

    private fun write(line: String) {
        if (recording) log.write(line)
    }

    private fun writeIfChanged(type: String, fields: String) {
        synchronized(lastFields) {
            if (lastFields[type] == fields) return
            lastFields[type] = fields
        }
        write("$type\t$fields")
    }

    /** Все поля объекта CanBus в виде "имя=значение" */
    private fun fields(obj: Any): String =
        obj.javaClass.declaredFields
            .filter { !java.lang.reflect.Modifier.isStatic(it.modifiers) }
            .joinToString(" ") { f ->
                f.isAccessible = true
                "${f.name}=${runCatching { f.get(obj) }.getOrNull()}"
            }
}
