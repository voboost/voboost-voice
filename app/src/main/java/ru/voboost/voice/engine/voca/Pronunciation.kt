package ru.voboost.voice.engine.voca

internal class Phone(val symbol: String, val stressed: Boolean)

/** Правила русского произношения: слова одной фразы с ударениями → фонемы */
internal object Pronunciation {

    private const val VOWEL_LETTERS = "аеёиоуыэюя"
    private const val SOFTENING = "еёиюяь"
    private const val IOTATED = "яюеё"
    private const val HUSHING = "жшц"
    private val VOWEL_PHONES = mapOf('а' to "a", 'я' to "a", 'о' to "o", 'ё' to "o", 'у' to "u", 'ю' to "u", 'э' to "e",
                                     'е' to "e", 'ы' to "ɨ", 'и' to "i")
    private val CONSONANT_PHONES = mapOf('б' to "b", 'в' to "v", 'г' to "ɡ", 'д' to "d", 'ж' to "ʐ", 'з' to "z", 'й' to "j",
                                         'к' to "k", 'л' to "l", 'м' to "m", 'н' to "n", 'п' to "p", 'р' to "r", 'с' to "s",
                                         'т' to "t", 'ф' to "f", 'х' to "x", 'ц' to "ts", 'ч' to "tɕ", 'ш' to "ʂ", 'щ' to "ɕ")
    private val VOWELS = setOf("a", "o", "e", "i", "u", "ɨ", "ɐ", "ə")
    private val SOFT = listOf("p", "b", "t", "d", "k", "ɡ", "f", "v", "s", "z", "x", "m", "n", "l", "r").associateWith { it + "ʲ" }
    private val SOFT_PHONES = SOFT.values.toSet() + setOf("tɕ", "ɕ", "j")
    private val VOICED = mapOf("p" to "b", "pʲ" to "bʲ", "t" to "d", "tʲ" to "dʲ", "k" to "ɡ", "kʲ" to "ɡʲ", "f" to "v",
                               "fʲ" to "vʲ", "s" to "z", "sʲ" to "zʲ", "ʂ" to "ʐ")
    private val VOICELESS = VOICED.entries.associate { it.value to it.key }
    private val VOICELESS_PHONES = VOICED.keys + setOf("ɕ", "x", "xʲ", "ts", "tɕ")
    private val OBSTRUENTS = VOICELESS_PHONES + VOICELESS.keys

    private val CLUSTERS = listOf(Regex("ть?ся$") to "ца",
                                  Regex("вств") to "ств",
                                  Regex("стск") to "ск",
                                  Regex("н[тд](?=ск|ц)") to "н",
                                  Regex("нтг") to "нг",
                                  Regex("ндш") to "нш",
                                  Regex("стн") to "сн",
                                  Regex("здн") to "зн",
                                  Regex("стл") to "сл",
                                  Regex("лнц") to "нц",
                                  Regex("рдц") to "рц",
                                  Regex("[тд]ств") to "цтв",
                                  Regex("[тд]ск(?=(ий|ая|ое|ие|ого|ому|ом|ой|ую|их|им|ими|а|у|е)?$)") to "цк")
    private val NOT_LETTER = Regex("[^а-яё+]")
    private val STRAY_STRESS = Regex("\\+(?![$VOWEL_LETTERS])")
    private val HARD_E = Regex("[бвгджзклмнпрстфхц]\\+?э")

    private class Word(val text: String, val hyphen: Boolean) {
        val key = text.replace("+", "")
        val stressed = '+' in text || 'ё' in key
    }

    private class Segment(var phone: String,
                          val letter: Char? = null,
                          var context: String = "",
                          val stressed: Boolean = false,
                          var full: Boolean = false) {
        var last = false
        var initial = false
        var finalLetter = false
        var loan = false
        var word = 0
        val isVowel get() = phone in VOWELS
    }

    fun of(words: List<String>): List<List<Phone>> = groups(words.flatMap(::split))
        .map { group ->
            val segments = segments(group)
            velar(segments)
            voicing(segments)
            soften(segments)
            merge(segments).also(::reduce).map { Phone(it.phone, it.stressed) }
        }
        .filter { it.isNotEmpty() }

    private fun split(word: String): List<Word> = word.split('-')
        .mapIndexed { i, part -> Word(part.replace(NOT_LETTER, "").replace(STRAY_STRESS, ""), i > 0) }
        .filter { it.key.isNotEmpty() }

    private fun groups(words: List<Word>): List<List<Word>> {
        val groups = mutableListOf<MutableList<Word>>()
        var pending = mutableListOf<Word>()
        for (word in words) {
            val host = groups.lastOrNull()?.last()
            when {
                word.stressed -> {
                    groups += pending.apply { add(word) }
                    pending = mutableListOf()
                }
                host != null && pending.isEmpty() &&
                        (word.hyphen || word.key in Lexicon.ENCLITICS || (host.stressed && host.key in Lexicon.PROCLITICS)) ->
                    groups.last() += word
                else -> pending += word
            }
        }
        if (pending.isNotEmpty()) {
            if (groups.isEmpty()) groups += pending else groups.last() += pending
        }
        return groups
    }

    private fun segments(group: List<Word>): MutableList<Segment> {
        val segments = mutableListOf<Segment>()
        group.forEachIndexed { number, word ->
            val text = respell(word.text)
            val spelled = spell(text)
            val full = word.key in Lexicon.NONREDUCING && !word.hyphen
            val loan = HARD_E.containsMatchIn(text)
            for (segment in spelled) {
                segment.word = number
                segment.loan = loan
                segment.full = segment.full || (full && segment.phone == "o")
            }
            val first = spelled.firstOrNull()
            val previous = segments.lastOrNull()
            if (first != null && previous != null && first.isVowel && !previous.isVowel && previous.phone !in SOFT_PHONES) {
                first.context = "hard"
                if (first.phone == "i") first.phone = "ɨ"
            }
            segments += spelled
        }
        return segments
    }

    private fun respell(word: String): String {
        val plain = word.replace("+", "")
        var spelled = Lexicon.WORDS[plain] ?: respellStem(plain) ?: plain
        for ((pattern, replacement) in CLUSTERS) spelled = spelled.replace(pattern, replacement)
        if ((spelled.endsWith("ого") || spelled.endsWith("его")) && plain !in Lexicon.KEEP_G) {
            spelled = spelled.dropLast(2) + "во"
        }
        return if (spelled == plain) word else restress(word, spelled)
    }

    private fun respellStem(plain: String): String? {
        for (cut in plain.length downTo 1) {
            val stem = plain.substring(0, cut)
            val ending = plain.substring(cut)
            Lexicon.NOUN_STEMS[stem]?.takeIf { ending in Lexicon.NOUN_ENDINGS }?.let { return it + ending }
            Lexicon.ADJECTIVE_STEMS[stem]?.takeIf { ending in Lexicon.ADJECTIVE_ENDINGS }?.let { return it + ending }
        }
        return null
    }

    private fun restress(source: String, target: String): String {
        val marks = mutableSetOf<Int>()
        var count = 0
        source.forEachIndexed { i, char ->
            if (char in VOWEL_LETTERS) {
                if (i > 0 && source[i - 1] == '+') marks += count
                count++
            }
        }
        count = 0
        return buildString {
            for (char in target) {
                if (char in VOWEL_LETTERS && count++ in marks) append('+')
                append(char)
            }
        }
    }

    private fun spell(word: String): List<Segment> {
        val letters = StringBuilder()
        val stressed = mutableSetOf<Int>()
        for (char in word) if (char == '+') stressed += letters.length else letters.append(char)
        if (stressed.isEmpty()) stressed += letters.indices.filter { letters[it] == 'ё' }

        val out = mutableListOf<Segment>()
        letters.forEachIndexed { i, char ->
            val before = letters.getOrNull(i - 1)
            val after = letters.getOrNull(i + 1)
            val consonant = CONSONANT_PHONES[char]
            if (consonant != null) {
                out += Segment(SOFT[consonant]?.takeIf { after != null && after in SOFTENING } ?: consonant, char)
            }
            else if (char in VOWEL_LETTERS) {
                var quality = VOWEL_PHONES.getValue(char)
                val context: String
                if (before != null && before in CONSONANT_PHONES) {
                    if (before in HUSHING) {
                        context = if (char == 'э') "hard" else "hush"
                        if (char == 'и') quality = "ɨ"
                    }
                    else context = if (out.last().phone in SOFT_PHONES) "soft" else "hard"
                }
                else if (char in IOTATED || ((before == 'ь' || before == 'ъ') && (char == 'и' || char == 'о'))) {
                    out += Segment("j")
                    context = "soft"
                }
                else context = ""
                out += Segment(quality, char, context, i in stressed, char == 'ё' && i !in stressed)
            }
        }
        out.lastOrNull { it.isVowel }?.last = true
        out.firstOrNull()?.initial = true
        out.lastOrNull()?.finalLetter = true
        return out
    }

    private fun velar(segments: List<Segment>) {
        for ((segment, next) in segments.zipWithNext()) {
            if (segment.word != next.word || next.phone !in setOf("k", "kʲ", "tɕ")) continue
            if (segment.phone == "ɡ") segment.phone = "x"
            else if (segment.phone == "ɡʲ") segment.phone = "xʲ"
        }
    }

    private fun voicing(segments: List<Segment>) {
        var voiced: Boolean? = false
        for (segment in segments.asReversed()) {
            if (segment.phone !in OBSTRUENTS) {
                voiced = null
                continue
            }
            if (voiced == false) segment.phone = VOICELESS[segment.phone] ?: segment.phone
            else if (voiced == true) segment.phone = VOICED[segment.phone] ?: segment.phone
            if (segment.letter != 'в') voiced = segment.phone !in VOICELESS_PHONES
        }
    }

    private fun soften(segments: List<Segment>) {
        for (i in segments.size - 2 downTo 0) {
            val segment = segments[i]
            val next = segments[i + 1]
            val soft = SOFT[segment.phone] ?: continue
            val beforeHushing = segment.phone == "n" && next.phone in setOf("tɕ", "ɕ")
            val beforeDental = segment.phone in setOf("s", "z") && next.phone in setOf("tʲ", "dʲ", "nʲ") &&
                    !segment.initial && !segment.loan
            if (next.phone == soft || (segment.word == next.word && (beforeHushing || beforeDental))) segment.phone = soft
        }
    }

    private fun merge(segments: List<Segment>): List<Segment> {
        val out = mutableListOf<Segment>()
        for (segment in segments) {
            val previous = out.lastOrNull()
            if (previous == null || previous.isVowel || segment.isVowel) {
                out += segment
                continue
            }
            val left = previous.phone
            val phone = segment.phone
            val hissing = left in setOf("s", "sʲ", "ʂ")
            val toSh = left in setOf("s", "sʲ") && phone == "ʂ"
            val toZh = left in setOf("z", "zʲ") && phone == "ʐ"
            if (previous.word == segment.word) {
                if (phone == left) continue
                val affricate = left in setOf("t", "tʲ", "d", "dʲ") && phone in setOf("ts", "tɕ")
                if ((hissing && phone in setOf("tɕ", "ɕ")) || toSh || toZh || affricate) {
                    previous.phone = if (phone == "tɕ" && hissing) "ɕ" else phone
                }
                else out += segment
            }
            else {
                if (toSh || toZh || (hissing && phone == "ɕ")) previous.phone = phone
                else if (hissing && phone == "tɕ") previous.phone = "ɕ"
                out += segment
            }
        }
        return out
    }

    private fun reduce(segments: List<Segment>) {
        val vowels = segments.indices.filter { segments[it].isVowel }
        val stress = vowels.firstOrNull { segments[it].stressed } ?: return
        vowels.forEachIndexed { k, i ->
            val segment = segments[i]
            if (segment.stressed || segment.full) return@forEachIndexed
            val after = i > stress
            val rightBefore = !after && vowels.getOrNull(k + 1) == stress
            val next = segments.getOrNull(i + 1)
            val afterNext = segments.getOrNull(i + 2)
            val beforeFinalJe = next?.phone == "j" && afterNext != null && afterNext.finalLetter &&
                    afterNext.letter == 'е' && afterNext.word == segment.word
            segment.phone = reduced(segment, after, rightBefore, next?.phone in SOFT_PHONES, beforeFinalJe)
        }
    }

    private fun reduced(segment: Segment, after: Boolean, rightBefore: Boolean, beforeSoft: Boolean, beforeFinalJe: Boolean): String {
        val quality = segment.phone
        val context = segment.context
        return when {
            quality in setOf("u", "i", "ɨ") -> quality
            quality == "e" && after && ((segment.finalLetter && context == "hush") ||
                    (beforeFinalJe && context in setOf("soft", "hush"))) -> "ə"
            context == "soft" -> if (quality == "a" && after && segment.last && !beforeSoft) "ə" else "i"
            quality == "e" -> if (context == "hush") "ɨ" else "e"
            rightBefore || (!after && context == "") -> "ɐ"
            else -> "ə"
        }
    }
}
