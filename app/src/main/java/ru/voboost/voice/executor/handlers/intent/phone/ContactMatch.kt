package ru.voboost.voice.executor.handlers.intent.phone

/**
 * Сопоставление имени контакта с распознанной фразой. Чистый Kotlin (без Android) — JVM-тест.
 *
 * Ищем вхождение контакта во фразе по основам слов (как записано в книге). Нормализуем регистр
 * и ё→е с обеих сторон: Vosk пишет «е», а в книге может быть «Тёща» — без этого «позвони теще»
 * не находило «Тёща».
 */
object ContactMatch {

    // Командные слова, удаляемые при расчете совпадений
    private val STOP_WORDS = setOf("позвони",
                                   "вызови",
                                   "набери",
                                   "звонок",
                                   "соедини",
                                   "номер",
                                   "телефону",
                                   "связаться",
                                   "дозвонись",
                                   "поговорить",
                                   "сделай",
                                   "вызов",
                                   "пожалуйста",
                                   "сейчас",
                                   "хочу",
                                   "с",
                                   "до",
                                   "по",
                                   "о")

    fun normalize(text: String): String = text.lowercase().replace('ё', 'е').trim()

    /**
     * Оценка совпадения имени контакта с фразой: сумма длин основ совпавших слов имени.
     * Если хотя бы одно слово имени не нашлось во фразе — 0 (защита от частичного совпадения).
     */
    fun score(bookName: String, phrase: String): Int {
        val bookWords = normalize(bookName).split(Regex("\\s+")).filter { it !in STOP_WORDS }
        val phraseWords = normalize(phrase).split(Regex("\\s+")).filter { it !in STOP_WORDS }

        var totalScore = 0

        for (bWord in bookWords) {
            val bStem = stem(bWord)

            val hasMatch = phraseWords.any { pWord ->
                val pStem = stem(pWord)
                bStem == pStem || pWord.contains(bStem) || bWord.contains(pStem)
            }

            if (hasMatch) {
                totalScore += bStem.length
            }
            else {
                return 0
            }
        }
        return totalScore
    }

    private fun stem(word: String): String {
        if (word.length <= 3) return word
        val endings = Regex("(а|е|и|о|у|ы|я|ем|ам|ов|ами|ями|ях|ею|ою|ий|ая|ое|на|не|ну|ей|у|ю)$")
        val stemmed = word.replace(endings, "")
        return if (stemmed.length >= 2) stemmed else word
    }
}
