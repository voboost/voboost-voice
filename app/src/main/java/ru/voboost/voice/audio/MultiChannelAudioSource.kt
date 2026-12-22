package ru.voboost.voice.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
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
 * При audio.apm.enabled моно проходит [WebRtcApm]: AEC по ch4/ch5, шумоподавление, усиление output_gain_db.
 *
 * Библиотека пишет с источника HOTWORD (только он даёт все 4 микрофона) — нужен CAPTURE_AUDIO_HOTWORD,
 * т.е. приложение должно быть privileged (заглушка в /system/priv-app, см. scripts/install/stub).
 * Библиотека пропатчена (scripts/tools/patch_speech_record.py): выход вместо SIGSEGV при ошибке OpenSL ES.
 * Native startAudioRecord() всегда возвращает 0, поэтому доступность источника проверяется
 * пробным AudioRecord до старта, а отсутствие данных после старта — сторожем; при неудаче — повтор.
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
        const val OUTPUT_ZONE = -1
        const val OUTPUT_MIX = -2
        private const val BYTES_PER_SAMPLE = 2
        private const val FRAME_BYTES = CHANNEL_COUNT * BYTES_PER_SAMPLE
        private const val LEVEL_LOG_INTERVAL_MS = 1000L
        private const val APM_STATS_INTERVAL_MS = 10_000L
        private const val DATA_TIMEOUT_MS = 2000L
        private const val RETRY_DELAY_MS = 3000L
        private const val AUDIO_SOURCE_HOTWORD = 1999 // MediaRecorder.AudioSource.HOTWORD (@SystemApi)
        private const val HISTORY_SECONDS = 8 // ключевая фраза + команда
        private const val MAX_PHRASE_AUDIO = 100 // фраз в папке (~1,8 МБ каждая), старые удаляются
    }

    private val listeners = CopyOnWriteArrayList<IAudioSource.Listener>()
    private val nativeRecord = NativeRecord.getInstance()
    private val zoneDetector = EnergyZoneDetector(config.micZones.take(MIC_COUNT),
                                                  config.micGains,
                                                  config.speechMarginDb,
                                                  config.zoneHysteresisDb,
                                                  config.zoneWindowMs)
    // Время прихода надёжнее громкости (не зависит от поворота головы); не уверен — зона по громкости
    private val tdoa = if (config.zoneTdoaMinLead > 0) {
        TdoaZoneEstimator(config.micZones.take(MIC_COUNT), config.zoneTdoaMinLead, config.zoneWindowMs,
                          IAudioSource.SAMPLE_RATE)
    }
    else null

    @Volatile private var isRecording = false
    @Volatile private var isInitialized = false
    @Volatile private var wantRecording = false
    @Volatile private var lastDataMs = 0L

    // Поток для повторных попыток старта и сторожа данных
    private val controlThread = HandlerThread("MultiChannelAudio").apply { start() }
    private val controlHandler = Handler(controlThread.looper)
    private val retryStart = Runnable { startNative() }
    private val dataWatchdog = Runnable { checkDataFlow() }

    // С APM усиление делает он сам (после обработки, с ограничителем), сюда идёт сырой сигнал
    private var apm: WebRtcApm? = null
    private var apmStatsLastMs = 0L
    private val outputGain = if (config.apm.enabled) 1.0 else Math.pow(10.0, config.outputGainDb / 20.0)
    private val mixGains = DoubleArray(MIC_COUNT) { i -> config.micGains.getOrElse(i) { 1f } * outputGain / MIC_COUNT }

    // Переиспользуемые буферы (колбэк native-потока — без лишних аллокаций)
    private var monoBuffer = ByteArray(0)
    private val sumSquares = DoubleArray(CHANNEL_COUNT)

    // Отладочный дамп сырого 6-канального потока
    @Volatile private var dumpStream: FileOutputStream? = null
    private var monoDumpStream: FileOutputStream? = null
    private var dumpBytesLeft = 0L
    private var dumpFile: File? = null
    private val dumpLevelSums = DoubleArray(CHANNEL_COUNT)
    private var dumpLevelFrames = 0
    private var dumpLastLogMs = 0L

    // Звук последних секунд — для сохранения фраз из лога фраз (saveRecent)
    private val history = AudioHistory(HISTORY_SECONDS, IAudioSource.SAMPLE_RATE, FRAME_BYTES, BYTES_PER_SAMPLE)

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
            if (config.apm.enabled) apm = WebRtcApm.create(config.apm, IAudioSource.SAMPLE_RATE, config.outputGainDb)
            isInitialized = true
            Log.i(TAG, "Initialized: micZones=${config.micZones}, gains=${config.micGains}, " +
                       "outputChannel=${config.outputChannel}, outputGainDb=${config.outputGainDb}, " +
                       "apm=${if (apm != null) config.apm else "off"}")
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
        lastDataMs = SystemClock.elapsedRealtime()

        writeDump(data, length)
        history.addRaw(data, frames * FRAME_BYTES)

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
        tdoa?.onData(data, frames, CHANNEL_COUNT)
        updateDumpLevels(frames)

        val zone = tdoa?.zone ?: zoneDetector.currentZone
        val channel = when {
            config.outputChannel in 0 until MIC_COUNT -> config.outputChannel
            config.outputChannel == OUTPUT_MIX -> OUTPUT_MIX
            else -> zoneDetector.micIndexOf(zone)
        }

        // Моно: выбранный микрофонный канал или среднее микрофонов, с усилением
        val monoBytes = frames * BYTES_PER_SAMPLE
        if (monoBuffer.size < monoBytes) monoBuffer = ByteArray(monoBytes)
        for (frame in 0 until frames) {
            val base = frame * FRAME_BYTES
            val value = if (channel == OUTPUT_MIX) {
                var sum = 0.0
                for (ch in 0 until MIC_COUNT) sum += readSample(data, base + ch * BYTES_PER_SAMPLE) * mixGains[ch]
                sum
            }
            else readSample(data, base + channel * BYTES_PER_SAMPLE) * outputGain
            val sample = value.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            val dst = frame * BYTES_PER_SAMPLE
            monoBuffer[dst] = sample.toByte()
            monoBuffer[dst + 1] = (sample shr 8).toByte()
        }

        apm?.let { processor ->
            processor.process(data, frames, monoBuffer)
            if (lastDataMs - apmStatsLastMs >= APM_STATS_INTERVAL_MS) {
                apmStatsLastMs = lastDataMs
                Log.i(TAG, "APM: ${processor.statsLine()}")
            }
        }

        writeMonoDump(monoBytes)
        history.addMono(monoBuffer, monoBytes)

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
        wantRecording = true
        startNative()
    }

    @Synchronized
    private fun startNative() {
        controlHandler.removeCallbacks(retryStart)
        if (!wantRecording || isRecording) return
        if (!isMicAvailable()) {
            Log.w(TAG, "Microphone unavailable, retry in $RETRY_DELAY_MS ms")
            controlHandler.postDelayed(retryStart, RETRY_DELAY_MS)
            return
        }
        lastDataMs = 0L
        nativeRecord.startRecord()
        controlHandler.removeCallbacks(dataWatchdog)
        controlHandler.postDelayed(dataWatchdog, DATA_TIMEOUT_MS)
    }

    @Synchronized
    private fun checkDataFlow() {
        if (!wantRecording || !isRecording || lastDataMs != 0L) return
        Log.w(TAG, "No audio data after start, restarting in $RETRY_DELAY_MS ms")
        nativeRecord.stopRecord()
        controlHandler.postDelayed(retryStart, RETRY_DELAY_MS)
    }

    // Пробный AudioRecord с тем же источником, что у библиотеки: если система не даёт микрофон
    // (нет CAPTURE_AUDIO_HOTWORD, сервис в фоне), не вызываем native-старт
    @SuppressLint("MissingPermission")
    private fun isMicAvailable(): Boolean {
        val minBuffer = AudioRecord.getMinBufferSize(IAudioSource.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                                                     AudioFormat.ENCODING_PCM_16BIT)
        val probe = try {
            AudioRecord(AUDIO_SOURCE_HOTWORD, IAudioSource.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT, minBuffer)
        }
        catch (e: Exception) {
            Log.w(TAG, "Probe AudioRecord failed", e)
            return false
        }
        return try {
            probe.state == AudioRecord.STATE_INITIALIZED
        }
        finally {
            probe.release()
        }
    }

    @Synchronized
    override fun stop() {
        wantRecording = false
        controlHandler.removeCallbacks(retryStart)
        controlHandler.removeCallbacks(dataWatchdog)
        if (!isRecording) return
        nativeRecord.stopRecord()
    }

    override fun release() {
        stop()
        controlThread.quitSafely()
        stopDump()
        try {
            nativeRecord.release()
        }
        catch (e: Throwable) {
            Log.e(TAG, "Error releasing", e)
        }
        apm?.release()
        apm = null
        isInitialized = false
    }

    override fun addListener(listener: IAudioSource.Listener) {
        listeners.addIfAbsent(listener)
    }

    override fun removeListener(listener: IAudioSource.Listener) {
        listeners.remove(listener)
    }

    override fun isRecording(): Boolean = isRecording

    // Старт HOTWORD-потока занимает 1–2 с: "отмена" сразу после ответа ассистента обрезалась до "мен".
    // Пока ассистент говорит, поток идёт (слушатели в MUTED звук не берут), AEC продолжает подстраиваться
    override val keepsRecordingWhenMuted: Boolean get() = true

    // === Отладочный дамп ===

    /**
     * Записать [seconds] секунд сырого 6-канального потока в [dir]
     * (файл raw6ch_<время>[_label].pcm: s16le, 16000 Гц, 6 каналов; рядом mono_… — поток для распознавания).
     * [label] — метка в имени файла (место при калибровке зоны: front_left, …), только буквы, цифры и _.
     * Раз в секунду в лог пишется громкость каждого канала (dBFS).
     */
    @Synchronized
    fun startDump(dir: File, seconds: Int, label: String? = null) {
        stopDump()
        dir.mkdirs()
        val suffix = label?.filter { it.isLetterOrDigit() || it == '_' }?.takeIf { it.isNotEmpty() }?.let { "_$it" } ?: ""
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + suffix
        val file = File(dir, "raw6ch_$stamp.pcm")
        dumpFile = file
        dumpBytesLeft = seconds.toLong() * IAudioSource.SAMPLE_RATE * FRAME_BYTES
        dumpLevelSums.fill(0.0)
        dumpLevelFrames = 0
        dumpLastLogMs = System.currentTimeMillis()
        dumpStream = try {
            monoDumpStream = FileOutputStream(File(dir, "mono_$stamp.pcm"))
            FileOutputStream(file)
        }
        catch (e: Exception) {
            Log.e(TAG, "Dump open error: ${file.absolutePath}", e)
            return
        }
        Log.i(TAG, "Dump started: ${file.absolutePath} ($seconds s), recording=$isRecording")
    }

    @Synchronized
    fun stopDump() {
        val stream = dumpStream ?: return
        dumpStream = null
        try {
            stream.close()
            monoDumpStream?.close()
            monoDumpStream = null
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

    /**
     * Сохранить последние [HISTORY_SECONDS] секунд звука в [dir]: <время>_<label>_raw6ch.pcm и <время>_<label>_mono.pcm
     * (форматы как у дампа). Запись — в фоновом потоке; в папке остаются [MAX_PHRASE_AUDIO] последних фраз.
     */
    fun saveRecent(dir: File, label: String) {
        val (raw, mono) = history.snapshot()
        if (raw.isEmpty()) return
        val safeLabel = label.filter { it.isLetterOrDigit() || it == '_' }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date()) + "_" + safeLabel
        controlHandler.post {
            try {
                dir.mkdirs()
                File(dir, "${stamp}_raw6ch.pcm").writeBytes(raw)
                File(dir, "${stamp}_mono.pcm").writeBytes(mono)
                val old = dir.listFiles { f -> f.name.endsWith("_mono.pcm") }?.sortedBy { it.name } ?: return@post
                for (f in old.dropLast(MAX_PHRASE_AUDIO)) {
                    f.delete()
                    File(dir, f.name.removeSuffix("_mono.pcm") + "_raw6ch.pcm").delete()
                }
            }
            catch (e: Exception) {
                Log.e(TAG, "Phrase audio write error: $stamp", e)
            }
        }
    }

    // Моно-поток, уходящий в распознавание (mono_<время>.pcm: s16le, 16000 Гц)
    private fun writeMonoDump(monoBytes: Int) {
        if (dumpStream == null) return
        try {
            monoDumpStream?.write(monoBuffer, 0, monoBytes)
        }
        catch (e: Exception) {
            Log.e(TAG, "Mono dump write error", e)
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
            Log.i(TAG, "Levels dBFS ch0..ch5: $levels, zone=${zoneDetector.currentZone}, tdoa=${tdoa?.zone}")
            dumpLevelSums.fill(0.0)
            dumpLevelFrames = 0
            dumpLastLogMs = now
        }
    }
}
