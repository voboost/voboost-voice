package ru.voboost.voice.engine.voca

/** Расставляет ударения: «+» перед гласной */
internal class Accents(private val dictionary: StressDictionary,
                       private val pronunciation: Map<String, String>,
                       private val predict: (String) -> String?) {

    fun apply(text: String): String {
        val matches = WORD.findAll(text).toList()
        val words = matches.map { finish(stress(it.value)) }.toMutableList()
        for (i in 1 until words.size) {
            val between = text.substring(matches[i - 1].range.last + 1, matches[i].range.first)
            if (matches[i - 1].value == "не" && matches[i].value in AFTER_STRESSED_NE && between.isBlank()) {
                words[i - 1] = "н+е"
                words[i] = words[i].replace("+", "")
            }
        }
        var index = 0
        return WORD.replace(text) { words[index++] }
    }

    private fun stress(word: String): String {
        pronunciation[word]?.let { return it }
        if ('+' in word) return word
        if ('-' in word) dictionary.readings(fold(word)).firstOrNull()?.let { return it }
        return word.split('-').zip(stressedParts(word)).joinToString("-") { (part, stressed) ->
            if (!stressed) part
            else pronunciation[part] ?: known(part) ?: predict(part)?.takeIf { fold(it) == fold(part) } ?: part
        }
    }

    private fun known(word: String): String? {
        val readings = dictionary.readings(fold(word))
        val exact = if ('ё' in word) readings.filter { it.replace("+", "") == word } else readings
        return exact.firstOrNull() ?: implied(word)
    }

    private fun implied(word: String): String? {
        if ('ё' in word) return word
        val vowel = word.indices.singleOrNull { word[it] in VOWELS } ?: return null
        return word.substring(0, vowel) + "+" + word.substring(vowel)
    }

    private fun stressedParts(word: String): List<Boolean> {
        val parts = word.split('-')
        return parts.mapIndexed { i, part ->
            part.isNotEmpty() && part !in Lexicon.UNSTRESSED &&
                    !(i > 0 && part in Lexicon.HYPHEN_ENDINGS) &&
                    !(i < parts.lastIndex && part in Lexicon.HYPHEN_STARTS)
        }
    }

    private fun finish(word: String): String =
        word.split('-').zip(stressedParts(word.replace("+", ""))).joinToString("-") { (part, stressed) ->
            if (stressed) part.replace("+ё", "ё") else part.replace("+", "")
        }

    private fun fold(word: String) = word.replace("+", "").replace('ё', 'е')

    private companion object {
        const val VOWELS = "аеёиоуыэюя"
        val WORD = Regex("[а-яё+]+(?:-[а-яё+]+)*")
        val AFTER_STRESSED_NE = setOf("был", "было", "были")
    }
}
