package ru.voboost.voice.states.state

import android.util.Log
import ru.voboost.voice.services.logging.PhraseLog
import ru.voboost.voice.services.recognition.RecognitionService
import ru.voboost.voice.services.recognition.RecognitionServiceResult
import kotlinx.coroutines.flow.first
import ru.voboost.voice.config.ConfigManager
import ru.voboost.voice.executor.IVehicleCommandExecutor
import ru.voboost.voice.nlu.INLUEngine
import ru.voboost.voice.nlu.NluResult
import ru.voboost.voice.services.recognition.IRecognitionService
import ru.voboost.voice.states.StateContext
import ru.voboost.voice.states.StateResult
import ru.voboost.voice.states.StateType

/**
 * Состояние: Слушание команды
 *
 * Логика:
 * 1. Ждём CommandReceived/Timeout/Error
 * 2. Команда > RECOGNIZED_COMMAND, Timeout > TIMEOUT, Error > COMMAND_ERROR
 */
class ListeningCommandState(private val context: StateContext,
                            private var recognitionService: IRecognitionService,
                            private var configManager: ConfigManager,
                            private var nluEngine: INLUEngine,
                            private val vehicleCommandExecutor: IVehicleCommandExecutor,
                            private val phraseLog: PhraseLog)
    : BaseState() {

    companion object {
        const val TAG = "ListeningCommandState"
    }

    override suspend fun entering() {
        Log.i(TAG, "Waiting for command...")
        recognitionService.setMode(RecognitionService.Mode.COMMAND) // Ждём результат
        val result = recognitionService.results.first {
            it is RecognitionServiceResult.CommandReceived ||
            it is RecognitionServiceResult.Timeout ||
            it is RecognitionServiceResult.Error
        }

        when (result) {
            is RecognitionServiceResult.CommandReceived -> {
                val commandText = result.text
                val zone = result.zone

                if (commandText.isNotEmpty()) {
                    Log.i(TAG, "Command received: '$commandText' (zone=$zone)")
                    // Контекст команд из уточняющего вопроса (AmbiguousState)
                    val contextCmd = context.commandData?.contextCmd ?: emptyList()
                    // Зона: приоритет у зоны ключевой фразы (длиннее и громче), иначе — зона команды
                    val commandZone = context.zone ?: zone
                    val nlu = nluEngine.parseCommands(commandText, contextCmd)
                    // Зона из фразы ("пассажиру") важнее зоны говорящего
                    val commands = nlu.commands.map { it.copy(zone = it.zone ?: commandZone) }
                    phraseLog.note(nlu.status.name, commandZone, commandText, commands.map { it.data.id })
                    Log.i(TAG, "NLU: ${nlu.status} ${commands.map { it.data.id }}")

                    when (nlu.status) {
                        NluResult.Status.OK -> {
                            context.commandData = commands.first()
                            context.pendingCommands.clear()
                            context.pendingCommands.addAll(commands.drop(1))
                            val first = commands.first().data
                            // Переспрос только для команды, которую сейчас можно выполнить;
                            // иначе сразу в выполнение — там отказ с фразой (паркинг, место говорящего)
                            if (configManager.getCommandById(first.id)?.confirmation?.required == true &&
                                vehicleCommandExecutor.isAllowed(commands.first())) {
                                Log.i(TAG, "Confirmation required for: ${first.id}")
                                onComplite(StateResult(StateType.CONFIRMATION))
                            }
                            else {
                                onComplite(StateResult(StateType.EXECUTING_COMMAND))
                            }
                        }
                        NluResult.Status.AMBIGUOUS -> {
                            context.commandData = commands.first()
                            onComplite(StateResult(StateType.AMBIGUOUS))
                        }
                        NluResult.Status.NEGATION -> {
                            // "не открывай окно" — ничего не делаем
                            context.commandData = null
                            onComplite(StateResult(StateType.CANCEL))
                        }
                        NluResult.Status.UNSUPPORTED -> {
                            context.commandData = null
                            onComplite(StateResult(StateType.UNSUPPORTED))
                        }
                        NluResult.Status.CLARIFY, NluResult.Status.NONE -> {
                            context.commandData = null
                            if (nlu.status == NluResult.Status.CLARIFY) {
                                context.retryPhrase = ConfigManager.PhraseType.CLARIFY
                            }
                            retryOrFail(commandText)
                        }
                    }
                }
                else {
                    Log.w(TAG, "Empty command received")
                    onComplite(StateResult(StateType.TIMEOUT))
                }
            }

            is RecognitionServiceResult.Timeout -> {
                Log.w(TAG, "Command timeout")
                context.commandData = null
                onComplite(StateResult(StateType.TIMEOUT))
            }

            is RecognitionServiceResult.Error -> {
                Log.e(TAG, "Recognition error: ${result.message}")
                context.commandData = null
                onComplite(StateResult(StateType.COMMAND_ERROR))
            }

            else -> {
                Log.w(TAG, "Unexpected result: $result")
                context.commandData = null
                onComplite(StateResult(StateType.TIMEOUT))
            }
        }
    }

    private fun retryOrFail(commandText: String) {
        Log.w(TAG, "Unrecognized command: '$commandText'")
        val maxAttempts = configManager.getConfig().speech.offline.maxAttempts
        if (context.attemptsCount < maxAttempts - 1) {
            Log.i(TAG, "Retry attempt ${context.attemptsCount + 1}")
            onComplite(StateResult(StateType.RETRY_COMMAND))
        }
        else {
            context.retryPhrase = null
            onComplite(StateResult(StateType.COMMAND_ERROR))
        }
    }

    override suspend fun canceled() = onComplite(StateResult(StateType.CANCEL))
}

