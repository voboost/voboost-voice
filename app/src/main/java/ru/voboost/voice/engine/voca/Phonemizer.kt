package ru.voboost.voice.engine.voca

import java.text.Normalizer

class PhoneSequence(val ids: LongArray, val stress: LongArray)

/** Предложение → номера фонем и ударения для сети tiny-voca-ru */
internal class Phonemizer(private val accents: Accents) {

    fun of(sentence: String): PhoneSequence? {
        val text = accents.apply(clean(SpokenText.of(unify(sentence))))
        val pieces = pieces(text)
        val lastSpeech = pieces.indexOfLast { it is Piece.Speech }
        if (lastSpeech < 0) return null

        val out = Output()
        pieces.forEachIndexed { i, piece ->
            when (piece) {
                is Piece.Speech -> piece.words.forEach(out::word)
                is Piece.Mark -> mark(piece.value, i < lastSpeech, out) {
                    pieces.drop(i + 1).any { it is Piece.Mark && it.value in "!?" }
                }
            }
        }
        if (out.symbols.last() !in TERMINAL) out.end(".")
        out.add("<eos>")
        return PhoneSequence(LongArray(out.symbols.size) { IDS.getValue(out.symbols[it]) }, out.stress.toLongArray())
    }

    private sealed interface Piece {
        class Speech(val words: List<List<Phone>>) : Piece
        class Mark(val value: String) : Piece
    }

    private class Output {
        val symbols = mutableListOf("<bos>")
        val stress = mutableListOf(0L)
        val hasSpeech get() = symbols.size > 1
        val lastMeaningful get() = symbols.last { it != "\"" }

        fun add(symbol: String, stressed: Boolean = false) {
            symbols += symbol
            stress += if (stressed) 1L else 0L
        }

        fun word(phones: List<Phone>) {
            if (symbols.last() in PHONES) add("<sp>")
            for (phone in phones) add(phone.symbol, phone.stressed)
        }

        fun pause(symbol: String) {
            if ((symbol == ";" || symbol == ":") && symbols.last() == ",") dropLast()
            if (lastMeaningful !in PAUSE && lastMeaningful !in TERMINAL) add(symbol)
        }

        fun end(symbol: String) {
            while (symbols.last() in PAUSE) dropLast()
            if (lastMeaningful !in TERMINAL) add(symbol)
        }

        private fun dropLast() {
            symbols.removeAt(symbols.lastIndex)
            stress.removeAt(stress.lastIndex)
        }
    }

    private fun mark(value: String, speechFollows: Boolean, out: Output, laterTerminal: () -> Boolean) {
        when (value) {
            "'" -> Unit
            "\"" -> if (out.symbols.last() != value) out.add(value)
            "(", ")", "—" -> if (speechFollows && out.hasSpeech) out.pause(",")
            "…" -> when {
                speechFollows -> if (out.hasSpeech) out.pause(",")
                !laterTerminal() -> out.end(".")
            }
            in TERMINAL -> if (!speechFollows) out.end(value) else if (out.hasSpeech) out.pause(",")
            else -> if (out.hasSpeech) out.pause(value)
        }
    }

    private fun pieces(text: String): List<Piece> {
        val pieces = mutableListOf<Piece>()
        val words = mutableListOf<String>()
        fun flush() {
            val phones = Pronunciation.of(words)
            if (phones.isNotEmpty()) pieces += Piece.Speech(phones)
            words.clear()
        }
        for (token in TOKEN.findAll(text).map { it.value }) {
            if (token in PUNCTUATION) {
                flush()
                pieces += Piece.Mark(token)
            }
            else words += token
        }
        flush()
        return pieces
    }

    private fun unify(text: String): String = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFC)
        .replace(Regex("[«»„“”]"), "\"")
        .replace(Regex("[‘’`´]"), "'")
        .replace(Regex("[\\u00a0\\u2009\\u202f]"), " ")
        .replace(Regex("[‐‑−]"), "-")
        .replace(Regex("\\.{3,}"), "…")

    private fun clean(text: String): String = text
        .replace(Regex("-{2,}|–"), "—")
        .replace(Regex("(?<![а-яё+])-|-(?![а-яё+])"), " — ")
        .replace(Regex("[^\\sа-яё+\\-,.?!;:\"'()—…]"), " ")
        .replace("—", " — ")
        .replace(Regex("\\s+"), " ")
        .trim()

    private companion object {
        val IDS = Lexicon.SYMBOLS.withIndex().associate { it.value to it.index.toLong() }
        val PUNCTUATION = setOf(",", ".", "?", "!", ";", ":", "\"", "'", "(", ")", "—", "…")
        val PHONES = Lexicon.SYMBOLS.filter { it !in PUNCTUATION && !it.startsWith("<") }.toSet()
        val PAUSE = setOf(",", ";", ":")
        val TERMINAL = setOf(".", "!", "?")
        val TOKEN = Regex("[,.?!;:\"'()—…]|[^\\s,.?!;:\"'()—…]+")
    }
}
