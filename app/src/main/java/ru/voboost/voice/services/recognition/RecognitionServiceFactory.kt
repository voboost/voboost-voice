package ru.voboost.voice.services.recognition

import android.util.Log
import org.vosk.Model
import org.vosk.Recognizer
import ru.voboost.voice.audio.IAudioSource
import ru.voboost.voice.config.ConfigManager
import ru.voboost.voice.engine.vosk.KeywordGrammar
import ru.voboost.voice.engine.vosk.VoskModelLoader
import ru.voboost.voice.engine.vosk.VoskRecognitionEngine
import ru.voboost.voice.nlu.NLUKeyword

object RecognitionServiceFactory {

    const val TAG = "RecognitionEngineFactory"

    /**
     * Создать распознаватель речи (утилита без состояний)
     * @param ru.voboost.voice.audio.IAudioSource Источник аудио (создаётся через AudioSourceFactory)
     * @param defaultZone Зона по умолчанию (опционально, зона теперь определяется в AudioSource callback)
     * @return SpeechRecognizer для управления распознаванием
     */
    fun create(audioSource: IAudioSource,
               configManager: ConfigManager): IRecognitionService {
        val keywordChecker = NLUKeyword(configManager)
        val activation = configManager.getConfig().activation

        Log.i(TAG, "Creating Vosk recognition engine")
        val model = VoskModelLoader().loadModel()
        if (model !is Model) {
            throw IllegalArgumentException("Expected Vosk Model, got ${model::class.simpleName}")
        }
        val recognizer = Recognizer(model, 16000f)
        // Ключевая фраза — распознаватель с грамматикой на той же модели (не нужен в режиме «только кнопка»)
        val keywordRecognizer =
            if (activation.buttonOnly || activation.keywordFullAsr) null
            else {
                val grammar = KeywordGrammar.build(listOf(activation.keyword) + activation.alternativeKeywords)
                Log.i(TAG, "Keyword grammar: $grammar")
                Recognizer(model, 16000f, grammar)
            }
        return RecognitionService(audioSource = audioSource,
                                  recognitionEngine = VoskRecognitionEngine(recognizer, keywordRecognizer),
                                  keywordChecker = keywordChecker,
                                  keywordListening = !activation.buttonOnly)
    }
}