package ru.voboost.voice.services.warnings

import android.os.Bundle
import android.util.Log
import com.qinggan.canbus.CanBusListener
import com.qinggan.canbus.DoorStatus
import com.qinggan.canbus.LightStatus
import com.qinggan.canbus.RealityWarningInfo
import com.qinggan.canbus.SeatBelt
import com.qinggan.canbus.TPMSInfo
import com.qinggan.canbus.VehicleState
import ru.voboost.voice.config.ExternalStoragePaths
import ru.voboost.voice.services.canbus.CanBusServiceManager
import ru.voboost.voice.services.canbus.ICanBusServiceConnectionCallback
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Самописец CAN-событий для исследования: какие сигналы и значения приходят в поездке
 * (знаки ограничения скорости, светофоры, ACC/ICA, DMS, ремни, двери, шины).
 *
 * Пишет в /storage/emulated/0/Android/data/ru.voboost.voice/files/canlog/can_<время>.log строки:
 *   время  STATE  ИМЯ  значение  speed=N
 *   время  RAW    538  0a 1b ...       — сырой кадр камеры MPC_state (0x21A) и 766, только при изменении
 *   время  DOOR / LIGHT / TPMS / BELT / REALITY  поля объекта
 */
class CanEventRecorder : ICanBusServiceConnectionCallback {

    companion object {
        const val TAG = "CanEventRecorder"
        private const val SPEED_LOG_INTERVAL_MS = 1000L
    }

    private val executor = Executors.newSingleThreadExecutor()
    private var canBusManager: CanBusServiceManager? = null
    private var registered = false
    @Volatile private var writer: BufferedWriter? = null
    @Volatile private var speed = 0
    private var lastSpeedLog = 0L
    private val lastRaw = HashMap<Int, String>()
    private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    val isRecording: Boolean get() = writer != null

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
        if (isRecording) return
        val dir = File(ExternalStoragePaths.baseDir, "canlog").apply { mkdirs() }
        val file = File(dir, "can_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}.log")
        writer = BufferedWriter(FileWriter(file))
        register()
        // текущие значения ключевых сигналов — точка отсчёта
        canBusManager?.let { m ->
            write("SPEED\t${m.getVehicleSpeed()}")
            m.getDoorStatus()?.let { write("DOOR\t${fields(it)}") }
            m.getLightStatus()?.let { write("LIGHT\t${fields(it)}") }
            m.getTPMSInfo()?.let { write("TPMS\t${fields(it)}") }
        }
        Log.i(TAG, "Recording to ${file.absolutePath}")
    }

    @Synchronized
    fun stop() {
        val w = writer ?: return
        writer = null
        executor.execute {
            runCatching { w.flush(); w.close() }
        }
        if (registered) canBusManager?.unregisterCallback(listener)
        registered = false
        Log.i(TAG, "Recording stopped")
    }

    private fun register() {
        if (registered) return
        registered = canBusManager?.registerCallback(listener) == true
    }

    private fun write(line: String) {
        val w = writer ?: return
        val stamped = "${timeFormat.format(Date())}\t$line"
        executor.execute {
            runCatching {
                w.write(stamped)
                w.newLine()
                w.flush()
            }
        }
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
