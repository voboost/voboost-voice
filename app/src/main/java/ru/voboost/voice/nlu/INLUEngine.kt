package ru.voboost.voice.nlu

import ru.voboost.voice.config.CommandConfig
import ru.voboost.voice.executor.CommandData

interface INLUEngine {

    fun parseCommand(text: String, contextCmd: List<String> = emptyList()): CommandData?

    /**
     * Разобрать фразу, которая может содержать несколько команд ("закрой окно и включи обдув").
     * По умолчанию — обёртка над parseCommand.
     */
    fun parseCommands(text: String, contextCmd: List<String> = emptyList()): NluResult {
        val command = parseCommand(text, contextCmd) ?: return NluResult(emptyList(), NluResult.Status.NONE)
        val status = if (command.contextCmd.size > 1) NluResult.Status.AMBIGUOUS else NluResult.Status.OK
        return NluResult(listOf(command), status)
    }
    fun isConfirmationYes(text: String, commandConfig: CommandConfig?): Boolean
    fun isConfirmationNo(text: String, commandConfig: CommandConfig): Boolean
    fun requiresConfirmation(commandConfig: CommandConfig): Boolean
    fun getConfirmationQuestion(commandConfig: CommandConfig?): String
    fun getConfirmationTimeout(commandConfig: CommandConfig): Int

    /**
     * Освободить ресурсы движка (для ONNX/LLM моделей)
     */
    fun release()
}


/**
 * Результат разбора фразы.
 * OK — команды по порядку; AMBIGUOUS — commands[0].contextCmd содержит варианты для уточнения;
 * CLARIFY — неполная команда ("окно", "включи"); NEGATION — "не открывай окно";
 * UNSUPPORTED — команда для того, чего ассистент не умеет ("включи музыку"); NONE — не понял
 */
data class NluResult(val commands: List<CommandData>, val status: Status) {
    companion object {
        /** Служебная команда отмены предыдущей фразы ("ой не надо"); выполняет VehicleCommandExecutor */
        const val UNDO_COMMAND_ID = "!undo"
    }

    enum class Status { OK, AMBIGUOUS, CLARIFY, NEGATION, UNSUPPORTED, NONE }
}
