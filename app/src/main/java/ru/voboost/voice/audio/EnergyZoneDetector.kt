package ru.voboost.voice.audio

import android.util.Log
import kotlin.math.log10

/**
 * Определение зоны говорящего по громкости микрофонов.
 *
 * В машине по микрофону на каждое место (как в штатной системе iFlytek: 4 луча = 4 зоны),
 * поэтому ближайший к говорящему микрофон — самый громкий.
 *
 * Алгоритм:
 * 1. Для каждого блока аудио считаем среднюю энергию каждого микрофона (с калибровочным множителем)
 * 2. Блоки тише [speechThresholdDb] (тишина, шум) не учитываются
 * 3. Энергии блоков с речью суммируются в скользящем окне [windowMs]
 * 4. Зона = микрофон с максимальной суммарной энергией
 *
 * Окно позволяет получить правильную зону и после окончания фразы (во время тишины),
 * когда RecognitionService фиксирует результат.
 */
class EnergyZoneDetector(private val micZones: List<String>,
                         micGains: List<Float>,
                         private val speechThresholdDb: Float,
                         private val windowMs: Long) {

    companion object {
        const val TAG = "EnergyZoneDetector"
        private const val FULL_SCALE_POWER = 32768.0 * 32768.0
    }

    private class Chunk(val timeMs: Long, val energies: DoubleArray)

    private val micCount = micZones.size
    private val gainsSquared = DoubleArray(micCount) { i -> micGains.getOrElse(i) { 1f }.toDouble().let { it * it } }
    private val chunks = ArrayDeque<Chunk>()
    private val sums = DoubleArray(micCount)

    @Volatile var currentZone: String = micZones.firstOrNull() ?: MultiChannelAudioSource.ZONE_FRONT_LEFT
        private set

    /**
     * @param sumSquares сумма квадратов сэмплов каждого микрофона за блок
     * @param frames количество сэмплов на канал в блоке
     */
    fun onChunk(sumSquares: DoubleArray, frames: Int, nowMs: Long = System.currentTimeMillis()) {
        if (frames <= 0) return
        dropOld(nowMs)

        val energies = DoubleArray(micCount) { i -> sumSquares[i] / frames * gainsSquared[i] }
        val maxDb = toDb(energies.max())
        if (maxDb < speechThresholdDb) return

        chunks.addLast(Chunk(nowMs, energies))
        for (i in 0 until micCount) sums[i] += energies[i]

        val best = sums.indices.maxBy { sums[it] }
        val zone = micZones[best]
        if (zone != currentZone) {
            Log.d(TAG, "Zone: $currentZone -> $zone, levels dB=${sums.map { "%.1f".format(toDb(it / chunks.size)) }}")
            currentZone = zone
        }
    }

    fun micIndexOf(zone: String): Int = micZones.indexOf(zone).coerceAtLeast(0)

    private fun dropOld(nowMs: Long) {
        while (chunks.isNotEmpty() && nowMs - chunks.first().timeMs > windowMs) {
            val old = chunks.removeFirst()
            for (i in 0 until micCount) sums[i] -= old.energies[i]
        }
        if (chunks.isEmpty()) sums.fill(0.0)
    }

    private fun toDb(power: Double): Double =
        if (power <= 0.0) -120.0 else 10 * log10(power / FULL_SCALE_POWER)
}
