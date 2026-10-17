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
 *   время  WARN   id  фраза  speed=N — озвученное предупреждение ([WarningsManager])
 *
 * Ротация: файл до MAX_FILE_BYTES, затем новый; хранятся последние MAX_FILES файлов.
 * Файлы, writer и счётчик размера — только в потоке executor.
 */
class CanEventRecorder : ICanBusServiceConnectionCallback {

    companion object {
        const val TAG = "CanEventRecorder"
        private const val SPEED_LOG_INTERVAL_MS = 1000L
        private const val MAX_FILE_BYTES = 10L * 1024 * 1024
        private const val MAX_FILES = 10
        private const val FILE_PREFIX = "can_"
        private const val FILE_SUFFIX = ".log"
    }

    private val executor = Executors.newSingleThreadExecutor()
    private var canBusManager: CanBusServiceManager? = null
    private var registered = false
    @Volatile private var recording = false
    private var writer: BufferedWriter? = null
    private var fileBytes = 0L
    @Volatile private var speed = 0
    private var lastSpeedLog = 0L
    private val lastRaw = HashMap<Int, String>()
    private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    private val logDir: File get() = File(ExternalStoragePaths.baseDir, "canlog")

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
        executor.execute { openNewFile() }
        register()
        // текущие значения ключевых сигналов — точка отсчёта
        canBusManager?.let { m ->
            write("SPEED\t${m.getVehicleSpeed()}")
            m.getDoorStatus()?.let { write("DOOR\t${fields(it)}") }
            m.getLightStatus()?.let { write("LIGHT\t${fields(it)}") }
            m.getTPMSInfo()?.let { write("TPMS\t${fields(it)}") }
        }
    }

    @Synchronized
    fun stop() {
        if (!recording) return
        recording = false
        executor.execute { closeFile() }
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
        if (!recording) return
        val time = System.currentTimeMillis()
        executor.execute {
            val w = writer ?: return@execute
            val stamped = "${timeFormat.format(Date(time))}\t$line\n"
            runCatching {
                w.write(stamped)
                w.flush()
                fileBytes += stamped.toByteArray().size
                if (fileBytes >= MAX_FILE_BYTES) openNewFile()
            }.onFailure { Log.e(TAG, "Write error", it) }
        }
    }

    // --- Только поток executor ---

    private fun openNewFile() {
        closeFile()
        if (!recording) return
        val dir = logDir.apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        val file = File(dir, "$FILE_PREFIX$stamp$FILE_SUFFIX")
        writer = runCatching { BufferedWriter(FileWriter(file)) }
            .onFailure { Log.e(TAG, "Open error: ${file.absolutePath}", it) }
            .getOrNull()
        fileBytes = 0
        deleteOldFiles()
        Log.i(TAG, "Recording to ${file.absolutePath}")
    }

    private fun closeFile() {
        val w = writer ?: return
        writer = null
        runCatching { w.flush(); w.close() }
    }

    // Имена can_<время>.log сортируются по времени: оставляем последние MAX_FILES
    private fun deleteOldFiles() {
        val files = logDir.listFiles { f -> f.name.startsWith(FILE_PREFIX) && f.name.endsWith(FILE_SUFFIX) }
            ?: return
        files.sortedBy { it.name }.dropLast(MAX_FILES).forEach { f ->
            if (f.delete()) Log.i(TAG, "Deleted old log ${f.name}")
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
