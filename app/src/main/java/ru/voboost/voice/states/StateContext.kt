package ru.voboost.voice.states

import ru.voboost.voice.config.ConfigManager
import ru.voboost.voice.executor.CommandData

/**
 * Контекст состояния голосового помощника
 *
 * Используется для передачи данных между стейтами:
 * - Распознанная команда
 * - Результат подтверждения
 * - Ошибки
 * - Контекст команд (список ID) для повышения вероятности правильной команды при неоднозначности
 *
 * Преимущества:
 * - ? Явная передача данных между стейтами
 * - ? Легко тестировать (мокаем контекст)
 * - ? IState Machine не знает о бизнес-логике
 */
data class StateContext(var commandData: CommandData? = null,
                        var attemptsCount: Int = 0,
                        // Зона говорящего, определённая при активации (по ключевой фразе)
                        var zone: String? = null,
                        // Следующие команды из той же фразы ("закрой окно и включи обдув")
                        val pendingCommands: ArrayDeque<CommandData> = ArrayDeque(),
                        // Фраза для повтора (null — "Не понял, повторите")
                        var retryPhrase: ConfigManager.PhraseType? = null,
                        // Ожидание следующей команды после ответа (без ключевой фразы)
                        var followUp: Boolean = false,
                        // Контекст последней команды: жив contextMs после выполнения, чтобы нажатие
                        // кнопки продолжило диалог без "Слушаю" (NLU получает бонус к недавней команде)
                        var lastContextCmd: List<String> = emptyList(),
                        var lastCommandTime: Long = 0L,
                        // Предложение ассистента (StateMachine.suggest): свой вопрос и ответ обратно
                        var suggestion: Suggestion? = null) {

    class Suggestion(val question: String, val onAnswer: (Boolean) -> Unit)
}



