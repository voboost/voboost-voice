package ru.voboost.voice.engine.vosk

/**
 * Грамматика Vosk для ожидания ключевой фразы: JSON-массив фраз и "[unk]" (всё остальное).
 *
 * Слова вне словаря модели Vosk выбрасывает с предупреждением в логе: такая фраза не сработает
 * (как и при полном распознавании — точное совпадение текста с фразой)
 */
object KeywordGrammar {

    const val UNKNOWN = "[unk]"

    fun build(phrases: List<String>): String {
        val distinct = phrases.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct()
        return (distinct + UNKNOWN).joinToString(separator = ",", prefix = "[", postfix = "]") { quote(it) }
    }

    private fun quote(text: String): String = "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
}
