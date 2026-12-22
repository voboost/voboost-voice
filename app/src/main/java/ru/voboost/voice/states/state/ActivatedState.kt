package ru.voboost.voice.states.state

import android.util.Log
import ru.voboost.voice.SoundEffectManager
import ru.voboost.voice.audio.VolumeManager
import ru.voboost.voice.config.ConfigManager
import ru.voboost.voice.config.ConfigManager.PhraseType
import ru.voboost.voice.executor.CommandData
import ru.voboost.voice.services.recognition.IRecognitionService
import ru.voboost.voice.services.recognition.RecognitionService
import ru.voboost.voice.services.speech.ISpeechService
import ru.voboost.voice.services.speech.SpeechService
import ru.voboost.voice.states.StateContext
import ru.voboost.voice.states.StateResult
import ru.voboost.voice.states.StateType
import ru.voboost.voice.ui.VoceAnimationManager

/**
 * Состояние: Активация (после ключевого слова)
 *
 * Логика:
 * 1. Показать анимацию
 * 2. Приглушить музыку
 * 3. Сказать "Слушаю", а если прошлая команда ещё в памяти — "Да?"
 * 4. > finish(StateResult.Next(StateType.LISTENING_COMMAND))
 */
class ActivatedState(private val context: StateContext,
                     private var recognitionService: IRecognitionService,
                     private var voceAnimationManager: VoceAnimationManager,
                     private var volumeManager: VolumeManager,
                     private var speechService: ISpeechService,
                     private var configManager: ConfigManager,
                     private var soundEffectManager: SoundEffectManager)
    : BaseState() {

    companion object {
        const val TAG = "ActivatedState"
    }

    override suspend fun entering() {
        Log.i(TAG, "Entering state")
        context.attemptsCount = 0
        context.followUp = false
        // Контекст недавней команды жив contextMs: в этом окне продолжаем диалог
        val contextMs = configManager.getConfig().activation.contextMs
        val contextFresh = context.lastContextCmd.isNotEmpty() &&
                           System.currentTimeMillis() - context.lastCommandTime < contextMs
        val lastCmd = if (contextFresh) configManager.getCommandById(context.lastContextCmd.first()) else null
        // ОТКЛЮЧИТЬ распознавание пока TTS говорит (чтобы не было ЭХО)
        recognitionService.setMode(RecognitionService.Mode.MUTED)
        // Звук начала распознавания
        soundEffectManager.playStartSoundAsync()
        // Показать анимацию и приглушить музыку
        voceAnimationManager.show()
        volumeManager.duckMedia(targetVolume = 1)
        if (contextFresh && lastCmd != null) {
            // Передаём контекст недавней команды в NLU (ListeningCommandState читает commandData.contextCmd)
            context.commandData = CommandData(lastCmd, phrase = "", contextCmd = context.lastContextCmd)
            Log.i(TAG, "Continuing with live context: ${context.lastContextCmd}")
        }
        else {
            context.lastContextCmd = emptyList()
        }
        val phrase = if (context.lastContextCmd.isEmpty()) PhraseType.LISTENING else PhraseType.LISTENING_CONTINUE
        speechService.enqueueAsync(configManager.getDefaultPhrase(phrase), SpeechService.PRIOR_LOW)
        // Переходим к слушанию команды
        onComplite(StateResult(StateType.LISTENING_COMMAND))
    }

    override suspend fun canceled() = onComplite(StateResult(StateType.CANCEL))
}

