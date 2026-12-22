package ru.voboost.voice.nlu

import ru.voboost.voice.config.CommandConfig

/**
 * Команды со свободным текстом в шаблоне: "проложи маршрут до {place}" -> place = "улица ленина 5".
 *
 * Проверяется до разбора по слотам: слова из адреса не должны превращаться в другие команды
 * ("проложи маршрут до автомойки" — не режим мойки). Параметры — [FREE_TEXT_PARAMS];
 * {temp}, {contact}, {number} разбирают слоты и handler'ы.
 * Шаблоны пробуются от длинного к короткому: "маршрут до {place}" раньше "маршрут {place}".
 */
class FreeTextMatcher(commands: List<CommandConfig>) {

    companion object {
        val FREE_TEXT_PARAMS = setOf("place")
        private val PARAM = Regex("\\{([a-z_]+)\\}")
        private const val MIN_TEXT_LENGTH = 2

        fun normalize(text: String): String =
            text.lowercase().replace('ё', 'е').replace(Regex("[^\\p{L}\\p{N}\\s-]"), " ")
                .replace(Regex("\\s+"), " ").trim()
    }

    data class Match(val command: CommandConfig, val params: Map<String, String>)

    private class Template(val command: CommandConfig, val regex: Regex, val names: List<String>, val weight: Int)

    private val templates: List<Template> = commands.filter { it.enabled }.flatMap { command ->
        command.patterns.mapNotNull { pattern -> template(command, pattern) }
    }.sortedByDescending { it.weight }

    val isEmpty: Boolean get() = templates.isEmpty()

    fun match(text: String): Match? {
        val normalized = normalize(text)
        for (t in templates) {
            val m = t.regex.matchEntire(normalized) ?: continue
            val params = t.names.zip(m.groupValues.drop(1)) { name, value -> name to value.trim() }.toMap()
            if (params.values.any { it.length < MIN_TEXT_LENGTH }) continue
            return Match(t.command, params)
        }
        return null
    }

    private fun template(command: CommandConfig, pattern: String): Template? {
        val names = PARAM.findAll(pattern).map { it.groupValues[1] }.toList()
        if (names.isEmpty() || names.any { it !in FREE_TEXT_PARAMS }) return null
        // Текст между параметрами -> слова шаблона, параметр -> (.+); склейка через пробел
        val tokens = mutableListOf<String>()
        PARAM.split(pattern).forEachIndexed { i, part ->
            normalize(part).split(" ").filter { it.isNotEmpty() }.mapTo(tokens) { Regex.escape(it) }
            if (i < names.size) tokens += "(.+)"
        }
        val literalLength = normalize(PARAM.replace(pattern, " ")).length
        return Template(command, Regex("^" + tokens.joinToString(" ") + "$"), names, literalLength)
    }
}
