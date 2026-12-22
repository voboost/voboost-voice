package ru.voboost.voice.executor.handlers

/**
 * Кнопочный сигнал климата (AC_RECIRC_AIR): каждое нажатие (значение 1) переключает режим по кругу
 * (циркуляция H97: 0 — внутренняя, 1 — внешняя, 2 — авто), а новое состояние приходит из CAN
 * с задержкой (кадр климата идёт примерно раз в секунду).
 *
 * Нажимаем и ждём, пока состояние сменится; нажимаем снова, только если оно сменилось, но не на нужное.
 * Нельзя нажимать повторно, пока состояние не обновилось: второе нажатие вернёт режим обратно.
 * Штатный VehicleAir (MM 7.3.1, VoiceAirConditionListener) так же: до 5 проверок по 500 мс.
 */
object AcButton {

    const val MAX_PRESSES = 3
    const val CHANGE_TIMEOUT_MS = 2500L
    const val POLL_MS = 100L

    enum class Result { ALREADY, REACHED, NO_RESPONSE, FAILED }

    /**
     * Довести режим до [target]: [read] — текущее значение (null — нет данных), [press] — нажать кнопку.
     */
    fun pressUntil(target: Int,
                   read: () -> Int?,
                   press: () -> Boolean,
                   maxPresses: Int = MAX_PRESSES,
                   timeoutMs: Long = CHANGE_TIMEOUT_MS,
                   pollMs: Long = POLL_MS,
                   sleep: (Long) -> Unit = { Thread.sleep(it) }): Result {
        var current = read() ?: return Result.FAILED
        if (current == target) return Result.ALREADY
        repeat(maxPresses) {
            if (!press()) return Result.FAILED
            var waited = 0L
            var next = current
            while (next == current && waited < timeoutMs) {
                sleep(pollMs)
                waited += pollMs
                next = read() ?: current
            }
            if (next == current) return Result.NO_RESPONSE
            current = next
            if (current == target) return Result.REACHED
        }
        return Result.FAILED
    }
}
