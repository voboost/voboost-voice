package ru.voboost.voice.services.speech

import android.content.Context
import android.util.Log
import ru.voboost.voice.config.ConfigManager
import ru.voboost.voice.engine.system.SystemSpeechEngine
import ru.voboost.voice.engine.voca.VocaSpeechEngine

object SpeechServiceFactory {

    const val TAG = "SpeechEngineFactory"

    /**
     * Создать модуль синтеза речи
     * Если голос не загрузился, ассистент молчит, но команды выполняет
     */
    suspend fun create(context: Context, configManager: ConfigManager): ISpeechService {
        val config = configManager.getConfig().tts.offline
        val engine = if (config.engine.equals("system", ignoreCase = true)) SystemSpeechEngine(context)
                     else VocaSpeechEngine(context, config)
        try {
            engine.initialize(config.rate, config.pitch)
            Log.i(TAG, "Voice ready: engine=${config.engine}, voice=${config.voice}")
        }
        catch (e: Exception) {
            Log.e(TAG, "Voice failed (engine=${config.engine}), assistant stays silent", e)
        }
        return SpeechService(engine)
    }
}
