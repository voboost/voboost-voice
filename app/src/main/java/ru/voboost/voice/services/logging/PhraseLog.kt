package ru.voboost.voice.services.logging

/**
 * Лог распознанных команд — материал для пополнения шаблонов NLU на реальных фразах.
 *
 * Пишет в /storage/emulated/0/Android/data/ru.voboost.voice/files/phraselog/phrases_<время>.log строки:
 *   время  СТАТУС  зона  текст  команды
 * СТАТУС — результат NLU: OK, AMBIGUOUS, NEGATION, UNSUPPORTED, CLARIFY, NONE (не понял).
 * Включается в config.json: "recorder": { "phrases": true }.
 * [onNote] — вызывается на каждую строку со статусом (сохранение звука фразы, "recorder": { "phrase_audio": true }).
 */
class PhraseLog {

    companion object {
        const val TAG = "PhraseLog"
        private const val MAX_FILE_BYTES = 1L * 1024 * 1024
        private const val MAX_FILES = 5
    }

    private val log = RotatingLogFile("phraselog", "phrases_", MAX_FILE_BYTES, MAX_FILES, TAG)

    var onNote: ((status: String) -> Unit)? = null

    fun start() {
        if (!log.isOpen) log.open()
    }

    fun stop() {
        if (log.isOpen) log.close()
    }

    fun note(status: String, zone: String?, text: String, commandIds: List<String>) {
        val cleanText = text.replace('\t', ' ').replace('\n', ' ')
        log.write("$status\t${zone ?: "-"}\t$cleanText\t${commandIds.joinToString(",")}")
        if (log.isOpen) onNote?.invoke(status)
    }
}
