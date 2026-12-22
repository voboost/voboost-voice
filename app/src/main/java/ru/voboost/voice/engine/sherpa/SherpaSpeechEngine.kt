package ru.voboost.voice.engine.sherpa

import android.util.Log
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import ru.voboost.voice.engine.PcmSpeechEngine
import java.io.File

/**
 * Запасной голос: Sherpa-ONNX, модели Piper/VITS с внешнего хранилища
 *
 * Документация: https://k2-fsa.github.io/sherpa/onnx/tts/
 */
class SherpaSpeechEngine(private val modelPath: String,
                         private val speakerId: Int,
                         sentencePauseMs: Int)
    : PcmSpeechEngine(TAG, sentencePauseMs) {

    companion object {
        const val TAG = "SherpaSynthesis"
        private const val SILENCE_SCALE = 0.5f
    }

    private var offlineTts: OfflineTts? = null
    private val tts get() = checkNotNull(offlineTts) { "TTS not initialized" }

    override val sampleRate get() = tts.sampleRate()

    override fun load() {
        check(File(modelPath).exists()) { "Sherpa TTS model not found at: $modelPath" }
        offlineTts = createTts(modelPath)
    }

    override fun synthesize(sentence: String): FloatArray =
        tts.generateWithConfig(sentence, GenerationConfig(silenceScale = SILENCE_SCALE, speed = rate, sid = speakerId)).samples

    override fun release() {
        offlineTts?.release()
        offlineTts = null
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
}
