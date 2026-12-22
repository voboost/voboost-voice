package ru.voboost.voice.engine.voca

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Эталон посчитан оригиналом на Python: scripts/tools/export_tiny_voca.py */
class PhonemizerTest {

    private val golden = File("src/test/resources/voca/golden.tsv").readLines().map { it.split('\t') }
    private val predicted = golden.filter { it[0] == "#" }.associate { it[1] to it[2] }
    private val dictionary by lazy { StressDictionary(File("src/main/assets/tts/stress.bin").inputStream()) }

    private fun phonemizer(pronunciation: Map<String, String> = emptyMap()) =
        Phonemizer(Accents(dictionary, pronunciation) { predicted[it] })

    private fun read(text: String, pronunciation: Map<String, String> = emptyMap()) =
        phonemizer(pronunciation).of(text)?.let { it.ids.joinToString(" ") + "|" + it.stress.joinToString(" ") }

    @Test
    fun `phonemes match the original implementation`() {
        val phonemizer = phonemizer()
        val lines = golden.filter { it[0] != "#" }
        assertTrue(lines.size > 700)
        val failures = lines.mapNotNull { (text, ids, stress) ->
            val actual = phonemizer.of(text)
            val got = actual?.ids?.joinToString(" ") + "|" + actual?.stress?.joinToString(" ")
            if (got == "$ids|$stress") null
            else "$text\n   ${symbols(ids)}\n   ${symbols(actual?.ids?.joinToString(" ") ?: "")}"
        }
        assertEquals("${failures.size} of ${lines.size}:\n" + failures.take(25).joinToString("\n"), 0, failures.size)
    }

    private fun symbols(ids: String) = ids.split(' ').filter { it.isNotEmpty() }.joinToString("") { Lexicon.SYMBOLS[it.toInt()] }

    @Test
    fun `numbers are spoken as words`() {
        assertEquals("плюс семь девятьсот девять ноль ноль два ноль ноль ноль пять", SpokenText.of("+79090020005"))
        assertEquals("два бар", SpokenText.of("2,0 бар"))
        assertEquals("двенадцать тысяч триста сорок пять", SpokenText.of("12345"))
        assertEquals("иван", SpokenText.of("ivan"))
    }

    @Test
    fun `pronunciation from config wins over the dictionary`() {
        assertEquals(read("закрываю стёкла"), read("Закрываю стекла", mapOf("стекла" to "стёкла")))
    }

    @Test
    fun `text without words is skipped`() = assertNull(read("... !"))
}
