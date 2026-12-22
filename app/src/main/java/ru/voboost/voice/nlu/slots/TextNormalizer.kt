package ru.voboost.voice.nlu.slots

/**
 * Нормализация текста распознавания: регистр, ё, знаки, числа прописью -> цифры.
 * "двадцать два с половиной" -> "22.5"
 */
object TextNormalizer {

    private val UNITS = mapOf("ноль" to 0, "один" to 1, "два" to 2, "две" to 2, "три" to 3, "четыре" to 4,
                              "пять" to 5, "шесть" to 6, "семь" to 7, "восемь" to 8, "девять" to 9)
    private val TEENS = mapOf("десять" to 10, "одиннадцать" to 11, "одинадцать" to 11, "двенадцать" to 12,
                              "тринадцать" to 13, "четырнадцать" to 14, "пятнадцать" to 15, "шестнадцать" to 16,
                              "семнадцать" to 17, "восемнадцать" to 18, "девятнадцать" to 19)
    private val TENS = mapOf("двадцать" to 20, "тридцать" to 30, "сорок" to 40, "пятьдесят" to 50,
                             "шестьдесят" to 60, "семьдесят" to 70, "восемьдесят" to 80, "девяносто" to 90)

    private val NON_TEXT = Regex("[^a-zа-я0-9.,\\s]")
    private val DECIMAL_COMMA = Regex("(?<=\\d),(?=\\d)")
    private val WHITESPACE = Regex("\\s+")
    private val NUMBER = Regex("\\d+(\\.\\d+)?")

    fun normalize(text: String): List<String> {
        var s = text.lowercase().replace('ё', 'е').replace('-', ' ')
        s = NON_TEXT.replace(s, " ")
        s = DECIMAL_COMMA.replace(s, ".")
        s = s.replace(',', ' ')
        return numbers(s.split(WHITESPACE).filter { it.isNotEmpty() })
    }

    fun isNumber(token: String): Boolean = NUMBER.matches(token)

    /** 22.0 -> "22", 22.5 -> "22.5" (как "%g" в Python-стенде) */
    fun formatNumber(value: Double): String =
        if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()

    private fun numbers(tokens: List<String>): List<String> {
        val out = ArrayList<String>(tokens.size)
        var i = 0
        while (i < tokens.size) {
            val t = tokens[i]
            var value: Double? = when {
                t in TENS -> {
                    var v = TENS.getValue(t).toDouble()
                    if (i + 1 < tokens.size && tokens[i + 1] in UNITS) {
                        v += UNITS.getValue(tokens[i + 1])
                        i++
                    }
                    v
                }
                t in TEENS -> TEENS.getValue(t).toDouble()
                t in UNITS -> UNITS.getValue(t).toDouble()
                else -> null
            }
            if (value == null) {
                out += t
                i++
                continue
            }
            if (i + 2 < tokens.size && tokens[i + 1] == "с" && tokens[i + 2].startsWith("половин")) {
                value += 0.5
                i += 2
            }
            out += formatNumber(value)
            i++
        }
        return out
    }
}
