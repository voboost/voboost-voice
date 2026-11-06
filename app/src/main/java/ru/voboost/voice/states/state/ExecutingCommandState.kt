package ru.voboost.voice.states.state

import android.util.Log
import ru.voboost.voice.config.ConfigManager
import ru.voboost.voice.services.recognition.RecognitionService
import ru.voboost.voice.executor.IVehicleCommandExecutor
import ru.voboost.voice.executor.handlers.config.ConfigActionHandler
import ru.voboost.voice.services.recognition.IRecognitionService
import ru.voboost.voice.services.speech.ISpeechService
import ru.voboost.voice.states.StateContext
import ru.voboost.voice.states.StateResult
import ru.voboost.voice.states.StateType
import ru.voboost.voice.ui.ToastMessengerManager
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Состояние: Выполнение команды
 *
 * Логика:
 * 1. Выполнить команду через CommandExecutor
 * 2. Ждём пока TTS закончит говорить
 * 3. > finish(StateResult.Next(StateType.IDLE))
 *
 * canCancel = false — кнопка игнорируется (команда уже отправлена)
 */
class ExecutingCommandState(private val context: StateContext,
                            private var recognitionService: IRecognitionService,
                            private var configManager: ConfigManager,
                            private var speechService: ISpeechService,
                            private val toastMessengerManager: ToastMessengerManager,
                            private val vehicleCommandExecutor: IVehicleCommandExecutor)
    : BaseState() {
    companion object {
        const val TAG = "ExecutingCommandState"
        private const val ZONE_DENIED_PHRASE = "Эта команда недоступна с вашего места"
        private const val REQUIRES_DENIED_PHRASE = "Сейчас это сделать нельзя"
        // После музыкальных команд не ждём продолжения, если музыка в ожидании приглушена (follow_up_duck)
        private const val MEDIA_COMMAND_PREFIX = "media_"
        private val PLURAL_REGEX = Regex("\\{(\\w+):([^}]+)\\}")
        private val OPTIONAL_REGEX = Regex("\\[([^\\]]*)\\]")
    }

    override val isCancelling: AtomicBoolean = AtomicBoolean(true)
    override val executeError: StateResult = StateResult(StateType.KEYWORD_ERROR)

    override suspend fun entering() {
        val commandData = context.commandData ?: run {
            Log.e(TAG, "No recognized command in context")
            onComplite(StateResult(StateType.COMMAND_ERROR))
            return
        }
        Log.i(TAG, "Entering EXECUTING_COMMAND IState: ${commandData.data.id}")
        recognitionService.setMode(RecognitionService.Mode.MUTED)
        val showNotification = commandData.data.showNotification
        // Выполняем команду (внутри TTS скажет "Закрываю окно")
        val commandResult = vehicleCommandExecutor.executeByCommandId(commandData)
        if (commandResult.result) {
            Log.i(TAG, "Command executed successfully")

            val successPhrase = commandData.data.phrases?.success
                                ?: configManager.getDefaultPhrase(ConfigManager.PhraseType.SUCCESS) // Подстановка параметров в фразу
            val finalPhrase = substituteParams(successPhrase, commandResult.extractedParams) // Голос + Overlay (если включено)
            if (finalPhrase.isNotEmpty()) {
                if (showNotification) {
                    toastMessengerManager.show(finalPhrase)
                }
                speechService.enqueueAsync(finalPhrase)
            }
        }
        else {
            Log.w(TAG, "Command execution failed")
            val failurePhrase = when (commandResult.extractedParams[ConfigActionHandler.PARAM_REASON]) {
                ConfigActionHandler.REASON_ZONE_DENIED ->
                    commandData.data.phrases?.zoneDenied ?: ZONE_DENIED_PHRASE
                ConfigActionHandler.REASON_REQUIRES_DENIED ->
                    commandResult.extractedParams[ConfigActionHandler.PARAM_DENIED_PHRASE] ?: REQUIRES_DENIED_PHRASE
                else -> commandData.data.phrases?.failure
                        ?: configManager.getDefaultPhrase(ConfigManager.PhraseType.FAILURE)
            } // Голос + Overlay (если включено)
            if (failurePhrase.isNotEmpty()) {
                toastMessengerManager.show(failurePhrase)
                speechService.enqueueAsync(failurePhrase)
            }
        }
        Log.i(TAG, "Command finished: ${commandData.data.id}")

        // Следующая команда из той же фразы
        val next = context.pendingCommands.removeFirstOrNull()
        if (next != null) {
            context.commandData = next
            onComplite(StateResult(StateType.EXECUTING_COMMAND))
            return
        }
        // Ответ уже прозвучал (enqueueAsync ждёт конца речи) — можно слушать продолжение
        val activation = configManager.getConfig().activation
        val mediaCommand = commandData.data.id.startsWith(MEDIA_COMMAND_PREFIX)
        if (activation.followUpMs > 0 && commandResult.result && !(mediaCommand && activation.followUpDuck)) {
            Log.i(TAG, "Waiting for follow-up command (${activation.followUpMs} ms, duck=${activation.followUpDuck})")
            context.followUp = true
            context.commandData = null
            context.zone = null
            context.attemptsCount = 0
            onComplite(StateResult(StateType.LISTENING_COMMAND))
            return
        }
        onComplite(StateResult(StateType.IDLE))
    }

    override suspend fun canceled() {}

    /**
     * Подставить параметры в фразу.
     * {key} — значение параметра;
     * {key:процент,процента,процентов} — слово, согласованное с числом в параметре;
     * [...] — необязательная часть: произносится, только если все параметры в ней известны
     *         ("Открываю бак[, можно заправить {liters} литров]")
     */
    private fun substituteParams(phrase: String, params: Map<String, String>): String {
        val withOptional = OPTIONAL_REGEX.replace(phrase) { match ->
            val part = substituteRequired(match.groupValues[1], params)
            if (part.contains('{')) "" else part
        }
        return substituteRequired(withOptional, params)
    }

    private fun substituteRequired(phrase: String, params: Map<String, String>): String {
        val withPlurals = PLURAL_REGEX.replace(phrase) { match ->
            val number = params[match.groupValues[1]]?.toLongOrNull()
            val forms = match.groupValues[2].split(',').map { it.trim() }
            if (number == null || forms.size != 3) match.value else pluralForm(number, forms)
        }
        var result = withPlurals
        for ((key, value) in params) {
            result = result.replace("{$key}", value)
        }
        return result
    }

    /** 1 процент, 2 процента, 5 процентов, 11 процентов, 21 процент */
    private fun pluralForm(number: Long, forms: List<String>): String {
        val n = kotlin.math.abs(number)
        return when {
            n % 100 in 11..14 -> forms[2]
            n % 10 == 1L -> forms[0]
            n % 10 in 2..4 -> forms[1]
            else -> forms[2]
        }
    }
}
