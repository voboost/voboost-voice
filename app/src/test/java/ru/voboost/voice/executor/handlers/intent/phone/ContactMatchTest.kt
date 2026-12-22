package ru.voboost.voice.executor.handlers.intent.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Сопоставление имени контакта с фразой: реальные имена из книги пользователя.
 * Главное — нормализация ё→е (Vosk пишет «е», в книге «Тёща»/«Артём»).
 */
class ContactMatchTest {

    @Test
    fun yoNormalization() {
        assertEquals("теща", ContactMatch.normalize("Тёща"))
        assertEquals("артем", ContactMatch.normalize("Артём"))
        assertEquals("позвони", ContactMatch.normalize("  ПОЗВОНИ  "))
    }

    @Test
    fun yoContactFoundWhenVoskWritesYe() {
        assertTrue(ContactMatch.score("Тёща", "позвони теще") > 0)
        assertTrue(ContactMatch.score("Тёща", "позвони тёще") > 0)
        assertTrue(ContactMatch.score("Артём", "позвони артем") > 0)
        assertTrue(ContactMatch.score("Артём", "позвони артему") > 0)
    }

    @Test
    fun fullNameAsWritten() {
        assertTrue(ContactMatch.score("Коля Довыденко", "позвони коля довыденко") > 0)
        assertTrue(ContactMatch.score("Витя Гореликов", "позвони витя гореликов") > 0)
        assertTrue(ContactMatch.score("Любимая", "позвони любимая") > 0)
        assertTrue(ContactMatch.score("Папа", "позвони папа") > 0)
        assertTrue(ContactMatch.score("Сынок", "позвони сынок") > 0)
    }

    @Test
    fun caseInsensitive() {
        assertTrue(ContactMatch.score("Папа", "ПОЗВОНИ ПАПА") > 0)
        assertTrue(ContactMatch.score("Любимая", "Позвони Любимая") > 0)
    }

    @Test
    fun partialNameNotMatched() {
        // Защита от частичного совпадения сохранена: одно слово из двух не даёт зачёт
        assertEquals(0, ContactMatch.score("Коля Довыденко", "позвони коля"))
    }

    @Test
    fun noMatch() {
        assertEquals(0, ContactMatch.score("Папа", "позвони мама"))
        assertEquals(0, ContactMatch.score("Любимая", "позвони"))
        assertEquals(0, ContactMatch.score("Коля Довыденко", "позвони витя гореликов"))
    }

    @Test
    fun longerFullNameScoresHigher() {
        val full = ContactMatch.score("Коля Довыденко", "позвони коля довыденко")
        val single = ContactMatch.score("Коля", "позвони коля")
        assertTrue(full > single)
    }
}
