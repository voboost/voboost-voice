package ru.voboost.voice.nlu.slots

/**
 * Контекст между фразами. Каждая фраза — после кнопки или слова активации (микрофон между ними выключен).
 *
 *   отмена:      "ой не надо", "отмени", "верни как было"   -> undo
 *   исправление: "нет пассажирское"                       -> undo + window_passenger_open
 *   повтор:      "еще", "повтори"                         -> последние команды ещё раз
 *   продолжение: "и руля", "а теперь закрой", "и сзади"   -> недостающее берётся из памяти
 *
 * Полная команда память не использует. Порт DialogEngine из scripts/nlu_bench/nlu.py.
 *
 * @param parse разбор фразы с контекстом (SlotNlu.parse или он же + нейросеть)
 */
class SlotDialog(private val lex: SlotLexicon,
                 private val continuationTtlMs: Long,
                 private val undoTtlMs: Long,
                 private val parse: (String, SlotParser.State?) -> SlotParser.Result) {

    data class Turn(val commands: List<SlotParser.SlotCommand>,
                    val status: SlotParser.Status,
                    /** перед командами нужно отменить предыдущую фразу */
                    val undo: Boolean,
                    val hasDomainWords: Boolean,
                    val trace: String)

    private class Memory(val commands: List<SlotParser.SlotCommand>, val state: SlotParser.State?, var timeMs: Long)

    private var memory: Memory? = null
    private val dialog = lex.dialog

    fun reset() {
        memory = null
    }

    fun turn(text: String, nowMs: Long): Turn {
        val mem = memory
        val age = if (mem != null) nowMs - mem.timeMs else Long.MAX_VALUE
        val canUndo = mem != null && age <= undoTtlMs
        val canContinue = mem != null && age <= continuationTtlMs
        val tokens = TextNormalizer.normalize(text)
        val words = tokens.filter { it !in lex.fillers || it in dialog.undoAllowed || it in dialog.repeatAllowed }
        val wordSet = words.toSet()

        // отмена: фраза только из слов отмены
        if (words.isNotEmpty() && dialog.undoAllowed.containsAll(wordSet) && wordSet.any { it in dialog.undoTriggers }) {
            if (canUndo) {
                memory = null
                return Turn(emptyList(), SlotParser.Status.OK, undo = true, hasDomainWords = true, trace = "undo")
            }
            // нечего отменять — это просто "отмена" (как отрицание: ничего не делаем)
            return Turn(emptyList(), SlotParser.Status.NEGATION, undo = false, hasDomainWords = false,
                        trace = "undo: nothing to undo")
        }

        // повтор: "еще", "еще раз", "повтори"
        if (words.isNotEmpty() && dialog.repeatAllowed.containsAll(wordSet) && wordSet.any { it in dialog.repeatTriggers }) {
            if (canContinue && mem != null) {
                mem.timeMs = nowMs
                return Turn(mem.commands, SlotParser.Status.OK, undo = false, hasDomainWords = true, trace = "repeat")
            }
            return Turn(emptyList(), SlotParser.Status.CLARIFY, undo = false, hasDomainWords = true,
                        trace = "repeat: no context")
        }

        // исправление: "нет пассажирское"
        if (words.size > 1 && words[0] in dialog.correctionWords && canUndo && mem != null) {
            val rest = tokens.drop(tokens.indexOf(words[0]) + 1).joinToString(" ")
            val res = parse(rest, mem.state)
            if (res.status == SlotParser.Status.OK && res.commands.map { it.id } != mem.commands.map { it.id }) {
                remember(res, nowMs)
                return Turn(res.commands, res.status, undo = true, hasDomainWords = true, trace = "correction | ${res.trace}")
            }
        }

        val res = parse(text, if (canContinue) mem?.state else null)
        if (res.status == SlotParser.Status.OK) remember(res, nowMs)
        return Turn(res.commands, res.status, undo = false, hasDomainWords = res.hasDomainWords, trace = res.trace)
    }

    private fun remember(res: SlotParser.Result, nowMs: Long) {
        memory = Memory(res.commands, res.state, nowMs)
    }
}
