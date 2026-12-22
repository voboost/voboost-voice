package ru.voboost.voice.engine.voca

/** Числа, даты, телефоны и латиница словами */
internal object SpokenText {

    private val UNITS = listOf("ноль", "один", "два", "три", "четыре", "пять", "шесть", "семь", "восемь", "девять", "десять",
                               "одиннадцать", "двенадцать", "тринадцать", "четырнадцать", "пятнадцать", "шестнадцать",
                               "семнадцать", "восемнадцать", "девятнадцать")
    private val TENS = listOf("", "", "двадцать", "тридцать", "сорок", "пятьдесят", "шестьдесят", "семьдесят",
                              "восемьдесят", "девяносто")
    private val HUNDREDS = listOf("", "сто", "двести", "триста", "четыреста", "пятьсот", "шестьсот", "семьсот",
                                  "восемьсот", "девятьсот")
    private val DAYS = listOf("", "первое", "второе", "третье", "четвёртое", "пятое", "шестое", "седьмое", "восьмое",
                              "девятое", "десятое", "одиннадцатое", "двенадцатое", "тринадцатое", "четырнадцатое",
                              "пятнадцатое", "шестнадцатое", "семнадцатое", "восемнадцатое", "девятнадцатое", "двадцатое")
    private val FRACTIONS = mapOf(1 to "десят", 2 to "сот", 3 to "тысячн")
    private const val MAX_NUMBER_DIGITS = 6

    private val DATE = Regex("(?<!\\d)(\\d{1,2})(?=\\s+(?:января|февраля|марта|апреля|мая|июня|июля|августа|сентября|октября|ноября|декабря))")
    private val PHONE = Regex("\\+?\\d{${MAX_NUMBER_DIGITS + 1},}")
    private val DECIMAL = Regex("(\\d{1,$MAX_NUMBER_DIGITS})[.,](\\d{1,3})(?!\\d)")
    private val INTEGER = Regex("(\\d+)(?=\\s*([а-яё]*))")
    private val HOURS = Regex("(?<=(?:два|три|четыре) )часа(?![а-яё])")
    private val MINUS = Regex("(?<![\\d\\p{L}])[-−](?=\\d)")
    private val FEMININE = Regex("(?:минут|секунд|недел|ступен|зон|двер|машин|тысяч).*")
    private val NEUTER = Regex("(?:окно|окна|сообщени|мест|колес).*")

    private val LATIN = mapOf("sch" to "ш", "sh" to "ш", "ch" to "ч", "zh" to "ж", "kh" to "х", "ph" to "ф", "th" to "т",
                              "ts" to "ц", "ya" to "я", "yu" to "ю", "yo" to "ё", "oo" to "у", "ee" to "и", "ck" to "к",
                              "a" to "а", "b" to "б", "c" to "к", "d" to "д", "e" to "е", "f" to "ф", "g" to "г", "h" to "х",
                              "i" to "и", "j" to "дж", "k" to "к", "l" to "л", "m" to "м", "n" to "н", "o" to "о", "p" to "п",
                              "q" to "к", "r" to "р", "s" to "с", "t" to "т", "u" to "у", "v" to "в", "w" to "в", "x" to "кс",
                              "y" to "и", "z" to "з")
    private val LATIN_LETTERS = Regex(LATIN.keys.joinToString("|"))

    fun of(text: String): String = text
        .replace(PHONE) { phone(it.value) }
        .replace(MINUS, "минус ")
        .replace(DATE) { day(it.value.toInt()) }
        .replace(DECIMAL) { decimal(it.groupValues[1].toInt(), it.groupValues[2]) }
        .replace(INTEGER) { number(it.groupValues[1].toInt(), gender(it.groupValues[2])) }
        .replace(HOURS, "час+а")
        .replace("%", " процентов ")
        .replace("°", " градусов ")
        .replace(LATIN_LETTERS) { LATIN.getValue(it.value) }

    private enum class Gender(val one: String, val two: String) {
        MASCULINE("один", "два"), FEMININE("одна", "две"), NEUTER("одно", "два")
    }

    private fun gender(noun: String) = when {
        FEMININE.matches(noun) -> Gender.FEMININE
        NEUTER.matches(noun) -> Gender.NEUTER
        else -> Gender.MASCULINE
    }

    private fun number(value: Int, gender: Gender = Gender.MASCULINE): String {
        if (value == 0) return UNITS[0]
        val thousands = value / 1000
        val words = mutableListOf<String>()
        if (thousands > 0) {
            if (thousands > 1) words += number(thousands, Gender.FEMININE)
            words += plural(thousands, "тысяча", "тысячи", "тысяч")
        }
        words += HUNDREDS[value / 100 % 10]
        val rest = value % 100
        if (rest >= UNITS.size) words += TENS[rest / 10]
        when (val unit = if (rest >= UNITS.size) rest % 10 else rest) {
            0 -> Unit
            1 -> words += gender.one
            2 -> words += gender.two
            else -> words += UNITS[unit]
        }
        return words.filter { it.isNotEmpty() }.joinToString(" ")
    }

    private fun plural(value: Int, one: String, few: String, many: String) = when {
        value % 100 in 11..14 -> many
        value % 10 == 1 -> one
        value % 10 in 2..4 -> few
        else -> many
    }

    private fun decimal(whole: Int, fraction: String): String {
        if (fraction.all { it == '0' }) return number(whole)
        val part = fraction.toInt()
        val stem = FRACTIONS.getValue(fraction.length)
        return "${number(whole, Gender.FEMININE)} ${plural(whole, "целая", "целых", "целых")} " +
                "${number(part, Gender.FEMININE)} $stem${plural(part, "ая", "ых", "ых")}"
    }

    private fun day(value: Int): String = when {
        value < DAYS.size -> DAYS[value]
        value == 30 -> "тридц+атое"
        else -> "${TENS[value / 10]} ${DAYS[value % 10]}"
    }

    private fun phone(value: String): String {
        var rest = value.removePrefix("+")
        val groups = mutableListOf<String>()
        for (size in listOf(2, 2, 3, 3)) {
            groups.add(0, rest.takeLast(size))
            rest = rest.dropLast(size)
        }
        groups.addAll(0, rest.map { it.toString() })
        val spoken = groups.filter { it.isNotEmpty() }.joinToString(" ") { group ->
            val zeros = group.takeWhile { it == '0' }.map { UNITS[0] }
            val tail = group.trimStart('0')
            (zeros + listOfNotNull(tail.ifEmpty { null }?.let { number(it.toInt()) })).joinToString(" ")
        }
        return if (value.startsWith("+")) "плюс $spoken" else spoken
    }
}
