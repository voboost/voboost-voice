package ru.voboost.voice.executor

import org.junit.Assert.assertEquals
import org.junit.Test
import ru.voboost.voice.executor.handlers.AcButton
import ru.voboost.voice.executor.handlers.AcButton.Result

class AcButtonTest {

    /**
     * Имитация климата: нажатие переключает режим по кругу [cycle], а прочитать новое значение
     * можно только через [lagMs] (кадр CAN приходит с задержкой).
     */
    private class FakeAc(var mode: Int, private val cycle: List<Int>, private val lagMs: Long) {
        var clock = 0L
        var presses = 0
        private var pending: Pair<Long, Int>? = null

        fun press(): Boolean {
            presses++
            val base = pending?.second ?: mode
            pending = clock + lagMs to cycle[(cycle.indexOf(base) + 1) % cycle.size]
            return true
        }

        fun read(): Int {
            pending?.let { (at, value) -> if (clock >= at) { mode = value; pending = null } }
            return mode
        }

        fun run(target: Int) = AcButton.pressUntil(target, ::read, ::press, sleep = { clock += it })
    }

    @Test
    fun slowStateDoesNotCausePressBack() {
        // внешняя (1) -> внутренняя (0), состояние обновляется через секунду
        val ac = FakeAc(mode = 1, cycle = listOf(1, 0), lagMs = 1000)
        assertEquals(Result.REACHED, ac.run(0))
        assertEquals(1, ac.presses)
        assertEquals(0, ac.mode)
    }

    @Test
    fun threeStateCyclePressesUntilTarget() {
        // внутренняя (0) -> внешняя (1) -> авто (2) -> внутренняя
        val ac = FakeAc(mode = 1, cycle = listOf(0, 1, 2), lagMs = 600)
        assertEquals(Result.REACHED, ac.run(0))
        assertEquals(2, ac.presses)
    }

    @Test
    fun alreadyInTarget() {
        val ac = FakeAc(mode = 0, cycle = listOf(1, 0), lagMs = 100)
        assertEquals(Result.ALREADY, ac.run(0))
        assertEquals(0, ac.presses)
    }

    @Test
    fun noResponseStopsWithoutExtraPresses() {
        val ac = FakeAc(mode = 1, cycle = listOf(1, 0), lagMs = 60_000)
        assertEquals(Result.NO_RESPONSE, ac.run(0))
        assertEquals(1, ac.presses)
    }
}
