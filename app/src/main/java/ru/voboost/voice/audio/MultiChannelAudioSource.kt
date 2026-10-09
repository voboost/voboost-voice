package ru.voboost.voice.audio

import android.util.Log
import com.qinggan.audiorecord.record.NativeRecord
import com.qinggan.audiorecord.record.api.IRecordListener
import ru.voboost.voice.config.AudioConfig
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.log10

/**
 * Многоканальный IAudioSource на системной библиотеке libSpeechRecord4Mic.so (как штатный QGSpeechService).
 *
 * Формат потока библиотеки: 16 кГц, 16 бит, 6 каналов interleaved —
 * 4 микрофона (по одному на место) + 2 опорных канала (сигнал динамиков, для AEC).
 * Порядок микрофонов задаётся в config.json (audio.mic_zones) и проверяется дампом.
 *
 * Слушателям отдаётся МОНО (Vosk ожидает 1 канал): канал микрофона зоны говорящего
 * (или фиксированный audio.output_channel). Зона — [EnergyZoneDetector].
 */
class MultiChannelAudioSource(private val config: AudioConfig) : IAudioSource {

    companion object {
        const val TAG = "MultiChannelAudioSource"
        const val ZONE_FRONT_LEFT = "front_left"
        const val ZONE_FRONT_RIGHT = "front_right"
        const val ZONE_SECOND_LEFT = "second_left"
        const val ZONE_SECOND_RIGHT = "second_right"
        const val ZONE_ALL_LOCATION = "all_location"
        const val CHANNEL_COUNT = 6
        const val MIC_COUNT = 4
        private const val BYTES_PER_SAMPLE = 2
        private const val FRAME_BYTES = CHANNEL_COUNT * BYTES_PER_SAMPLE
        private const val LEVEL_LOG_INTERVAL_MS = 1000L
    }

    private val listeners = CopyOnWriteArrayList<IAudioSource.Listener>()
    private val nativeRecord = NativeRecord.getInstance()
    private val zoneDetector = EnergyZoneDetector(config.micZones.take(MIC_COUNT),
                                                  config.micGains,
                                                  config.speechThresholdDb,
                                                  config.zoneWindowMs)

    @Volatile private var isRecording = false
    @Volatile private var isInitialized = false

    // Переиспользуемые буферы (колбэк native-потока — без лишних аллокаций)
    private var monoBuffer = ByteArray(0)
    private val sumSquares = DoubleArray(CHANNEL_COUNT)

    // Отладочный дамп сырого 6-канального потока
    @Volatile private var dumpStream: FileOutputStream? = null
    private var dumpBytesLeft = 0L
    private var dumpFile: File? = null
    private val dumpLevelSums = DoubleArray(CHANNEL_COUNT)
    private var dumpLevelFrames = 0
    private var dumpLastLogMs = 0L

    private val recordListener = object : IRecordListener {
        override fun onData(data: ByteArray, length: Int) = handleOnData(data, length)
        override fun onStart() {
            Log.i(TAG, "Recording started")
            isRecording = true
        }
        override fun onStop() {
            Log.i(TAG, "Recording stopped")
            isRecording = false
        }
    }

    override fun initialize(): Boolean {
        if (isInitialized) return true
        return try {
            nativeRecord.addRecordListener(recordListener)
            isInitialized = true
            Log.i(TAG, "Initialized: micZones=${config.micZones}, gains=${config.micGains}, " +
                       "outputChannel=${config.outputChannel}")
            true
        }
        catch (e: Throwable) { // UnsatisfiedLinkError — библиотека не загрузилась
            Log.e(TAG, "Failed to initialize libSpeechRecord4Mic", e)
            false
        }
    }

    private fun handleOnData(data: ByteArray, length: Int) {
        val frames = length / FRAME_BYTES
        if (frames <= 0) return

        writeDump(data, length)

        // Энергия каждого канала за блок
        sumSquares.fill(0.0)
        for (frame in 0 until frames) {
            val base = frame * FRAME_BYTES
            for (ch in 0 until CHANNEL_COUNT) {
                val sample = readSample(data, base + ch * BYTES_PER_SAMPLE)
                sumSquares[ch] += (sample * sample).toDouble()
            }
        }
        zoneDetector.onChunk(sumSquares, frames)
        updateDumpLevels(frames)

        val zone = zoneDetector.currentZone
        val channel = if (config.outputChannel in 0 until MIC_COUNT) config.outputChannel
                      else zoneDetector.micIndexOf(zone)

        // Моно: выбранный микрофонный канал
        val monoBytes = frames * BYTES_PER_SAMPLE
        if (monoBuffer.size < monoBytes) monoBuffer = ByteArray(monoBytes)
        for (frame in 0 until frames) {
            val src = frame * FRAME_BYTES + channel * BYTES_PER_SAMPLE
            val dst = frame * BYTES_PER_SAMPLE
            monoBuffer[dst] = data[src]
            monoBuffer[dst + 1] = data[src + 1]
        }

        for (listener in listeners) {
            try {
                listener.onAudioData(monoBuffer, monoBytes, zone)
            }
            catch (e: Exception) {
                Log.e(TAG, "Listener callback error", e)
            }
        }
    }

    private fun readSample(buffer: ByteArray, offset: Int): Int =
        ((buffer[offset].toInt() and 0xFF) or (buffer[offset + 1].toInt() shl 8)).toShort().toInt()

    override fun start() {
        if (!isInitialized && !initialize()) return
        if (isRecording) return
        nativeRecord.startRecord()
    }

    override fun stop() {
        if (!isRecording) return
        nativeRecord.stopRecord()
    }

    override fun release() {
        stop()
        stopDump()
        try {
            nativeRecord.release()
        }
        catch (e: Throwable) {
            Log.e(TAG, "Error releasing", e)
        }
        isInitialized = false
    }

    override fun addListener(listener: IAudioSource.Listener) {
        listeners.addIfAbsent(listener)
    }

    override fun removeListener(listener: IAudioSource.Listener) {
        listeners.remove(listener)
    }

    override fun isRecording(): Boolean = isRecording

    // === Отладочный дамп ===

    /**
     * Записать [seconds] секунд сырого 6-канального потока в [dir]
     * (файл raw6ch_<время>.pcm: s16le, 16000 Гц, 6 каналов).
     * Раз в секунду в лог пишется громкость каждого канала (dBFS).
     */
    @Synchronized
    fun startDump(dir: File, seconds: Int) {
        stopDump()
        dir.mkdirs()
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val file = File(dir, "raw6ch_$stamp.pcm")
        dumpFile = file
        dumpBytesLeft = seconds.toLong() * IAudioSource.SAMPLE_RATE * FRAME_BYTES
        dumpLevelSums.fill(0.0)
        dumpLevelFrames = 0
        dumpLastLogMs = System.currentTimeMillis()
        dumpStream = FileOutputStream(file)
        Log.i(TAG, "Dump started: ${file.absolutePath} ($seconds s), recording=$isRecording")
    }

    @Synchronized
    fun stopDump() {
        val stream = dumpStream ?: return
        dumpStream = null
        try {
            stream.close()
        }
        catch (e: Exception) {
            Log.w(TAG, "Dump close error", e)
        }
        Log.i(TAG, "Dump finished: ${dumpFile?.absolutePath}")
    }

    private fun writeDump(data: ByteArray, length: Int) {
        val stream = dumpStream ?: return
        try {
            val toWrite = minOf(length.toLong(), dumpBytesLeft).toInt()
            stream.write(data, 0, toWrite)
            dumpBytesLeft -= toWrite
            if (dumpBytesLeft <= 0) stopDump()
        }
        catch (e: Exception) {
            Log.e(TAG, "Dump write error", e)
            stopDump()
        }
    }

    private fun updateDumpLevels(frames: Int) {
        if (dumpStream == null) return
        for (ch in 0 until CHANNEL_COUNT) dumpLevelSums[ch] += sumSquares[ch]
        dumpLevelFrames += frames
        val now = System.currentTimeMillis()
        if (now - dumpLastLogMs >= LEVEL_LOG_INTERVAL_MS && dumpLevelFrames > 0) {
            val levels = dumpLevelSums.map { power ->
                val mean = power / dumpLevelFrames
                if (mean <= 0) "-inf" else "%.1f".format(10 * log10(mean / (32768.0 * 32768.0)))
            }
            Log.i(TAG, "Levels dBFS ch0..ch5: $levels, zone=${zoneDetector.currentZone}")
            dumpLevelSums.fill(0.0)
            dumpLevelFrames = 0
            dumpLastLogMs = now
        }
    }
}
