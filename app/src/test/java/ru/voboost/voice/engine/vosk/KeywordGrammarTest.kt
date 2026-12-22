package ru.voboost.voice.engine.vosk

import org.junit.Assert.assertEquals
import org.junit.Test

class KeywordGrammarTest {

    @Test
    fun phrasesAreNormalizedAndUnknownIsLast() {
        val grammar = KeywordGrammar.build(listOf("Привет машина", "привет машина ", "", "голосовой помощник"))
        assertEquals("[\"привет машина\",\"голосовой помощник\",\"[unk]\"]", grammar)
    }

    @Test
    fun quotesAreEscaped() {
        assertEquals("[\"a\\\"b\",\"[unk]\"]", KeywordGrammar.build(listOf("a\"b")))
    }
}
