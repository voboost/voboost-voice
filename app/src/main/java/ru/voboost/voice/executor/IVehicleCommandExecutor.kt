package ru.voboost.voice.executor

import ru.voboost.voice.executor.handlers.CommandResult

/**
 * Интерфейс для выполнения команд автомобилю
 * Позволяет легко переключаться между разными способами отправки команд
 * (AIDL, Broadcast Intent, Shell)
 *
 * Все команды (включая телефонные) выполняются через единый executeByCommandId()
 */
interface IVehicleCommandExecutor {
    /**
     * Выполнить команду по ID
     *
     * @param commandId ID команды из config.json
     *                 Например: "window_open", "ac_set_temp", "phone_call_contact"
     * @param voiceParams Параметры, распознанные из голоса ({temp}, {contact}, {number})
     * @return true если команда успешно отправлена
     */
    fun executeByCommandId(commandData: CommandData): CommandResult

    /**
     * Проходит ли команда ограничения (requires, allowed_zones) — проверка до переспроса.
     * false — команду незачем подтверждать: при выполнении она будет отклонена с фразой отказа
     */
    fun isAllowed(commandData: CommandData): Boolean = true

    /**
     * Название метода выполнения (для логирования)
     */
    val executionMethod: String
}




