package ru.voboost.voice.nlu.slots

import ru.voboost.voice.config.CommandConfig

/**
 * Ядро понимания фраз без нейросети: точное совпадение с шаблоном config.json -> разбор по слотам.
 * Чистый Kotlin (без Android) — проверяется JVM-тестом на совпадение с Python-стендом.
 */
class SlotNlu(lexicon: SlotLexicon, commands: List<CommandConfig>) {

    val parser = SlotParser(lexicon)
    private val fillers = lexicon.fillers
    private val exact = LinkedHashMap<String, String>()

    init {
        for (command in commands.filter { it.enabled }) {
            for (pattern in command.patterns) {
                exact.putIfAbsent(key(patternText(pattern)), command.id)
            }
        }
    }

    /** @param seed контекст прошлой фразы; полная команда (точный шаблон) его не использует */
    fun parse(text: String, seed: SlotParser.State? = null): SlotParser.Result {
        exact[key(text)]?.let { id ->
            val temp = if (id == "ac_set_temp") {
                TextNormalizer.normalize(text).firstOrNull { TextNormalizer.isNumber(it) }?.toDouble()
            } else null
            return SlotParser.Result(listOf(SlotParser.SlotCommand(id, temp, text)),
                                     SlotParser.Status.OK, true, "exact", parser.parse(text).state)
        }
        return parser.parse(text, seed)
    }

    private fun key(text: String): String =
        TextNormalizer.normalize(text).filter { it !in fillers }.joinToString(" ")

    companion object {
        fun patternText(pattern: String): String = pattern.lowercase().replace('ё', 'е')
            .replace("{temp}", "двадцать два")
            .replace("{contact}", "иван")
            .replace("{number}", "одиннадцать")
    }
}
