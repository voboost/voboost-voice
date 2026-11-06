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
    /** Шаблон по основам слов ("мы на мойки" = "мы на мойке"); null — основа у разных команд, не используется */
    private val stemmed = HashMap<String, String?>()

    init {
        for (command in commands.filter { it.enabled }) {
            for (pattern in command.patterns) {
                val key = key(patternText(pattern))
                exact.putIfAbsent(key, command.id)
                val stemKey = stemKey(key)
                if (stemKey !in stemmed) stemmed[stemKey] = command.id
                else if (stemmed[stemKey] != command.id) stemmed[stemKey] = null
            }
        }
    }

    /** @param seed контекст прошлой фразы; полная команда (точный шаблон) его не использует */
    fun parse(text: String, seed: SlotParser.State? = null): SlotParser.Result {
        val key = key(text)
        (exact[key] ?: stemmed[stemKey(key)])?.let { id ->
            val temp = if (id == "ac_set_temp") {
                TextNormalizer.normalize(text).firstOrNull { TextNormalizer.isNumber(it) }?.toDouble()
            } else null
            return SlotParser.Result(listOf(SlotParser.SlotCommand(id, temp, text)),
                                     SlotParser.Status.OK, true,
                                     if (key in exact) "exact" else "exact stem", parser.parse(text).state)
        }
        return parser.parse(text, seed)
    }

    private fun key(text: String): String =
        TextNormalizer.normalize(text).filter { it !in fillers }.joinToString(" ")

    companion object {
        private const val ENDINGS = "аеиоуыэюяйь"

        /** Основа слова: у слов длиннее 4 букв отбрасываются гласные окончания (мойке/мойки -> мойк) */
        fun stem(token: String): String {
            var end = token.length
            while (end > 4 && token[end - 1] in ENDINGS) end--
            return token.substring(0, end)
        }

        fun stemKey(key: String): String = key.split(' ').joinToString(" ") { stem(it) }

        fun patternText(pattern: String): String = pattern.lowercase().replace('ё', 'е')
            .replace("{temp}", "двадцать два")
            .replace("{contact}", "иван")
            .replace("{number}", "одиннадцать")
    }
}
