package ru.voboost.voice.services.speech

import android.content.Context
import android.util.Log
import ru.voboost.voice.VoboostVoiceService
import ru.voboost.voice.config.ConfigManager
import ru.voboost.voice.config.ExternalStoragePaths
import ru.voboost.voice.config.OfflineTtsConfig
import ru.voboost.voice.engine.ISpeechEngine
import ru.voboost.voice.engine.sherpa.SherpaSpeechEngine
import ru.voboost.voice.engine.system.SystemSpeechEngine
import ru.voboost.voice.engine.voca.VocaSpeechEngine
import java.io.File

object SpeechServiceFactory {

    const val TAG = "SpeechEngineFactory"

    enum class SpeechEngine {
        SYSTEM,
        SHERPA,
        VOCA,
    }

    /**
     * Создать модуль синтеза речи
     * Если voca не загрузился, говорит голос Sherpa из папки tts.offline.model, а без неё — ruslan
     */
    suspend fun create(context: Context, configManager: ConfigManager): ISpeechService {
        val speechConfig = configManager.getConfig().tts
        val engine = when (speechConfig.offline.engine.lowercase()) {
            "voca" -> SpeechEngine.VOCA
            "sherpa" -> {
                Log.i(VoboostVoiceService.Companion.TAG, "TTS engine from config: Sherpa-ONNX")
                SpeechEngine.SHERPA
            }
            else -> {
                Log.i(VoboostVoiceService.Companion.TAG, "TTS engine from config: System TTS")
                SpeechEngine.SYSTEM
            }
        }
        val offline = speechConfig.offline
        if (engine == SpeechEngine.SYSTEM) {
            Log.i(TAG, "Creating System TTS engine")
            return start(SystemSpeechEngine(context), offline)
        }
        if (engine == SpeechEngine.VOCA) {
            try {
                Log.i(TAG, "Creating Voca TTS engine: ${offline.voice}")
                return start(VocaSpeechEngine(context, offline), offline)
            }
            catch (e: Exception) {
                Log.e(TAG, "Voca failed, using ${offline.model}", e)
            }
        }
        val fallbackDir = ExternalStoragePaths.sherpaTtsModelDir
        val modelDir = File(ExternalStoragePaths.sherpaDir, offline.model)
        if (modelDir != fallbackDir) {
            try {
                return start(sherpa(modelDir, offline), offline)
            }
            catch (e: Exception) {
                Log.e(TAG, "Voice ${offline.model} failed, using ${fallbackDir.name}", e)
            }
        }
        return start(sherpa(fallbackDir, offline), offline)
    }

    private fun sherpa(modelDir: File, offline: OfflineTtsConfig): ISpeechEngine {
        Log.i(TAG, "Creating Sherpa TTS engine: ${modelDir.name}")
        return SherpaSpeechEngine(modelDir.absolutePath, offline.speaker, offline.sentencePauseMs)
    }

    private suspend fun start(engine: ISpeechEngine, offline: OfflineTtsConfig): ISpeechService {
        engine.initialize(offline.rate, offline.pitch)
        return SpeechService(engine)
    }
}
