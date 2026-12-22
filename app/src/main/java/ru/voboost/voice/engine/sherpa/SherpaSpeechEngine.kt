package ru.voboost.voice.engine.sherpa

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.*
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean // Sherpa-ONNX импорты
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import kotlinx.coroutines.channels.Channel
import ru.voboost.voice.engine.BaseSpeechEngine

/**
 * Реализация синтеза речи через Sherpa-ONNX TTS
 * Модели: Piper/VITS
 *
 * Документация: https://k2-fsa.github.io/sherpa/onnx/tts/
 *
 * Поддерживает загрузку моделей с SD-карты (внешнего хранилища)
 */
class SherpaSpeechEngine(private val modelPath: String,
                         private val speakerId: Int,
                         // Пауза между предложениями: сама библиотека склеивает их почти без паузы
                         private val sentencePauseMs: Int)
    : BaseSpeechEngine() {

    companion object {
        const val TAG = "SherpaSynthesis"
        private const val SILENCE_SCALE = 0.5f
        private val SENTENCE_END = Regex("(?<=[.!?…])\\s+")
    }

    @Volatile private var isInitialized = false
    @Volatile private var rate = 1.0f
    @Volatile private var pitch = 1.0f
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val isPlaying = AtomicBoolean(false)
    private var currentJob: Job? = null
    private var offlineTts: OfflineTts? = null

    override suspend fun initialize(rate: Float, pitch: Float) {

        this.rate = rate.coerceIn(0.5f, 2.0f)
        this.pitch = pitch.coerceIn(0.5f, 2.0f)

        withContext(Dispatchers.IO) {
            try {
                Log.i(TAG, "Initializing Sherpa-ONNX TTS... Model path: $modelPath Speaker ID: $speakerId")
                val modelFile = File(modelPath)
                if (!modelFile.exists()) {
                    throw IllegalStateException("Sherpa TTS model not found at: ${modelPath}\n" + "Please copy the model using copy-sherpa-models.bat script")
                }
                // Инициализация Sherpa-ONNX TTS
                offlineTts = createTts(modelPath)
                isInitialized = true
                Log.i(TAG, "Sherpa-ONNX TTS initialized successfully! (sample rate: ${offlineTts?.sampleRate()})")
            }
            catch (e: Exception) {
                Log.e(TAG, "Failed to initialize Sherpa-ONNX TTS", e)
                isInitialized = false
                throw e
            }
        }
    }

    /**
     * Создать конфигурацию для OfflineTts
     */
    private fun createTts(modelPath: String): OfflineTts {
        val modelFile = File(modelPath)

        // Если это файл .onnx
        val modelPathStr = if (modelFile.isFile && modelFile.extension == "onnx") {
            modelFile.absolutePath
        }
        else { // Если это директория, ищем модель
            val onnxFile = modelFile.listFiles { f -> f.extension == "onnx" }?.firstOrNull()
            onnxFile?.absolutePath ?: modelFile.absolutePath
        }

        Log.d(TAG, "TTS model path: $modelPathStr")
        // Для Sherpa-ONNX Piper моделей (ru_RU-ruslan-medium) используем tokens.txt + espeak
        val modelDir = File(modelPath)
        val tokensFile = File(modelDir, "tokens.txt")
        val espeakDir = File(modelDir, "espeak-ng-data")

        Log.d(TAG, "Model dir: ${modelDir.absolutePath}")
        Log.d(TAG, "Tokens file: ${tokensFile.absolutePath}, exists: ${tokensFile.exists()}")
        Log.d(TAG, "eSpeak dir: ${espeakDir.absolutePath}, exists: ${espeakDir.exists()}")

        // Создаём конфигурацию VITS модели для Sherpa-ONNX Piper
        // Передаём data_dir для eSpeak-ng (требуется для phonemization)
        val vitsModelConfig = OfflineTtsVitsModelConfig(
            model = modelPathStr,
            tokens = if (tokensFile.exists()) tokensFile.absolutePath else "",
            dataDir = if (espeakDir.exists()) espeakDir.absolutePath else "",
            noiseScale = 0.667f,
            noiseScaleW = 0.8f,
            lengthScale = 1.0f)

        val ttsModelConfig = OfflineTtsModelConfig(
            vits = vitsModelConfig,
            numThreads = 2,
            provider = "cpu",
            debug = false)

        // Создаём основную конфигурацию TTS
        val ttsConfig = OfflineTtsConfig(model = ttsModelConfig)
        return OfflineTts(config = ttsConfig)
    }

    override fun isReady(): Boolean = isInitialized

    override fun speak(text: String) {
        if (text.isBlank()) {
            Log.w(TAG, "Empty text, skipping TTS")
            onSpeechFinish()
            return
        }

        if (!isInitialized) {
            Log.w(TAG, "TTS not initialized")
            onSpeechFinish()
            return
        }

        Log.d(TAG, "Speaking: $text")

        // Запустить воспроизведение если не играет
        if (!isPlaying.get()) {
            currentJob = scope.launch {
                playSpeech(text)
            }
        }
    }

    override fun stop() {
        Log.d(TAG, "Stopping TTS playback")
        currentJob?.cancel()
        isPlaying.set(false)
    }

    override fun isAvailable(): Boolean = isInitialized && offlineTts != null

    override fun shutdown() {
        Log.i(TAG, "Shutting down...")
        stop()
        scope.cancel()
        offlineTts?.release()
        offlineTts = null
        isInitialized = false
        Log.i(TAG, "Shutdown complete")
    }

    private suspend fun playSpeech(text: String) {
        try {
            val tts = offlineTts ?: throw IllegalStateException("TTS not initialized")
            coroutineScope {
                // Следующее предложение считается, пока звучит текущее
                val sentences = Channel<FloatArray>(Channel.UNLIMITED)
                launch {
                    try {
                        for (sentence in text.split(SENTENCE_END).filter { it.isNotBlank() }) {
                            ensureActive()
                            sentences.send(synthesize(tts, sentence))
                        }
                    }
                    finally {
                        sentences.close()
                    }
                }
                playAudioData(sentences, tts.sampleRate())
            }
        }
        catch (e: Exception) {
            Log.e(TAG, "Error playing speech", e)
        }
        finally {
            onSpeechFinish()
        }
    }

    private fun synthesize(tts: OfflineTts, sentence: String): FloatArray {
        val started = SystemClock.elapsedRealtime()
        val audio = tts.generateWithConfig(sentence, GenerationConfig(silenceScale = SILENCE_SCALE,
                                                                      speed = rate,
                                                                      sid = speakerId))
        val spent = SystemClock.elapsedRealtime() - started
        Log.i(TAG, "Synthesis: $spent ms for ${audio.samples.size * 1000L / audio.sampleRate} ms of audio")
        return audio.samples
    }

    @SuppressLint("MissingPermission")
    private suspend fun playAudioData(sentences: Channel<FloatArray>, sampleRate: Int) {
        val bufferSize = AudioTrack.getMinBufferSize(sampleRate,
                                                     AudioFormat.CHANNEL_OUT_MONO,
                                                     AudioFormat.ENCODING_PCM_FLOAT)
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val audioFormat = AudioFormat.Builder()
            .setSampleRate(sampleRate)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
            .build()
        val audioTrack = AudioTrack(audioAttributes,
                                    audioFormat,
                                    bufferSize,
                                    AudioTrack.MODE_STREAM,
                                    AudioManager.AUDIO_SESSION_ID_GENERATE)
        try {
            audioTrack.play()
            var first = true
            for (samples in sentences) {
                if (!first) audioTrack.writeAll(FloatArray(sampleRate * sentencePauseMs / 1000), bufferSize)
                first = false
                audioTrack.writeAll(samples, bufferSize)
            }
            // Тишина длиной в буфер: иначе flush обрежет конец последнего слова
            audioTrack.writeAll(FloatArray(bufferSize / Float.SIZE_BYTES), bufferSize)
            audioTrack.stop()
            audioTrack.flush()
            Log.d(TAG, "Audio playback completed")
        }
        finally {
            audioTrack.release()
        }
    }

    private suspend fun AudioTrack.writeAll(audio: FloatArray, bufferSize: Int) {
        val chunkSize = bufferSize / Float.SIZE_BYTES
        var offset = 0
        while (offset < audio.size && currentCoroutineContext().isActive) {
            val written = write(audio, offset, minOf(chunkSize, audio.size - offset), AudioTrack.WRITE_BLOCKING)
            if (written <= 0) throw IllegalStateException("AudioTrack write failed: $written")
            offset += written
        }
    }
}
