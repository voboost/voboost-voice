package ru.voboost.voice.nlu.slots

import ru.voboost.voice.config.CommandConfig

/**
 * Сравнение фразы с шаблонами команд по эмбеддингам (запасной вариант для идиом).
 * Оценка команды — максимум близости по её шаблонам; принимается, если
 * лучшая оценка >= threshold и отрыв от второй команды >= margin.
 *
 * @param embed функция векторизации, возвращает L2-нормализованный вектор
 */
class SlotPatternMatcher(commands: List<CommandConfig>,
                         private val threshold: Float,
                         private val margin: Float,
                         private val embed: (String) -> FloatArray) {

    private val ids = ArrayList<String>()
    private val vectors = ArrayList<FloatArray>()

    val patternCount: Int get() = ids.size

    init {
        for (command in commands.filter { it.enabled }) {
            for (pattern in command.patterns) {
                ids += command.id
                vectors += embed(SlotNlu.patternText(pattern))
            }
        }
    }

    fun match(text: String): String? {
        val ranked = rank(text)
        if (ranked.isEmpty()) return null
        val (bestId, best) = ranked[0]
        val second = ranked.getOrNull(1)?.second ?: 0f
        return bestId.takeIf { best >= threshold && best - second >= margin }
    }

    fun rank(text: String): List<Pair<String, Float>> {
        val query = embed(text)
        val best = HashMap<String, Float>()
        for (i in ids.indices) {
            val score = dot(query, vectors[i])
            if (score > (best[ids[i]] ?: -1f)) best[ids[i]] = score
        }
        return best.entries.sortedByDescending { it.value }.map { it.key to it.value }
    }

    private fun dot(a: FloatArray, b: FloatArray): Float {
        var sum = 0f
        for (i in a.indices) sum += a[i] * b[i]
        return sum
    }
}
