package ru.voboost.voice.audio

import android.util.Log
import kotlin.math.log10

/**
 * Определение зоны говорящего по громкости микрофонов.
 *
 * В машине по микрофону на каждое место (как в штатной системе iFlytek: 4 луча = 4 зоны),
 * поэтому ближайший к говорящему микрофон — самый громкий. Калибровка телефоном на каждом месте (2026-10-28):
 * перевес своего микрофона — водитель 5–8 dB, пассажир 3–4 dB, задние места 0,5–1,5 dB.
 *
 * Алгоритм:
 * 1. Для каждого блока аудио считаем среднюю энергию каждого микрофона (с калибровочным множителем)
 * 2. Шум каждого микрофона отслеживается сам: быстро вниз, медленно вверх (речь не успевает поднять оценку)
 * 3. Блок — речь, если сглаженная за [SMOOTH_MS] громкость хоть одного микрофона выше его шума на [speechMarginDb].
 *    Порог относительно шума работает и на стоянке (шум ≈ −50 dBFS), и на трассе (≈ −30 dBFS).
 *    Пока звучат динамики (ответ ассистента, музыка) — блоки не учитываются: звук идёт не с места говорящего
 * 4. Энергии блоков с речью суммируются в скользящем окне [windowMs]
 * 5. Зона = микрофон с максимальной суммарной энергией, но смена — только при перевесе [hysteresisDb];
 *    окно опустело (нет речи [windowMs]) — зона снова водитель
 *
 * Окно позволяет получить правильную зону и после окончания фразы (во время тишины),
 * когда RecognitionService фиксирует результат.
 */
class EnergyZoneDetector(private val micZones: List<String>,
                         micGains: List<Float>,
                         private val speechMarginDb: Float,
                         private val hysteresisDb: Float,
                         private val windowMs: Long) {

    companion object {
        const val TAG = "EnergyZoneDetector"
        private const val FULL_SCALE_POWER = 32768.0 * 32768.0
        private const val SMOOTH_MS = 100L
        // Скорость слежения за шумом: доля разницы (в dB) за 20 мс
        private const val NOISE_RISE_PER_20MS = 0.005 // вверх — секунды
        private const val NOISE_FALL_PER_20MS = 0.2   // вниз — ~100 мс
        private const val SAMPLES_PER_20MS = 320.0
    }

    private class Chunk(val timeMs: Long, val energies: DoubleArray)

    private val micCount = micZones.size
    private val gainsSquared = DoubleArray(micCount) { i -> micGains.getOrElse(i) { 1f }.toDouble().let { it * it } }
    private val chunks = ArrayDeque<Chunk>()
    private val sums = DoubleArray(micCount)
    private val recent = ArrayDeque<Chunk>() // все блоки за SMOOTH_MS — для решения "речь или нет"
    private val recentSums = DoubleArray(micCount)
    private var noiseDb: DoubleArray? = null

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
        val chunk = Chunk(nowMs, energies)
        recent.addLast(chunk)
        for (i in 0 until micCount) recentSums[i] += energies[i]
        if (!isSpeech(frames) || isRefActive(sumSquares, frames)) return

        chunks.addLast(chunk)
        for (i in 0 until micCount) sums[i] += energies[i]

        val best = sums.indices.maxBy { sums[it] }
        val current = micIndexOf(currentZone)
        if (best == current || toDb(sums[best]) - toDb(sums[current]) < hysteresisDb) return
        val zone = micZones[best]
        Log.d(TAG, "Zone: $currentZone -> $zone, levels dB=${sums.map { "%.1f".format(toDb(it / chunks.size)) }}, " +
                   "noise dB=${noiseDb?.map { "%.1f".format(it) }}")
        currentZone = zone
    }

    fun micIndexOf(zone: String): Int = micZones.indexOf(zone).coerceAtLeast(0)

    // Обновляет шум по сглаженной громкости и решает, есть ли в ней речь
    private fun isSpeech(frames: Int): Boolean {
        val levels = DoubleArray(micCount) { i -> toDb(recentSums[i] / recent.size) }
        val noise = noiseDb ?: levels.copyOf().also { noiseDb = it }
        val scale = frames / SAMPLES_PER_20MS
        var speech = false
        for (i in 0 until micCount) {
            val rate = if (levels[i] < noise[i]) NOISE_FALL_PER_20MS else NOISE_RISE_PER_20MS
            noise[i] += minOf(1.0, rate * scale) * (levels[i] - noise[i])
            if (levels[i] - noise[i] >= speechMarginDb) speech = true
        }
        return speech
    }

    // Звук из динамиков (ответ ассистента, музыка) — опорные каналы после микрофонов в sumSquares
    private fun isRefActive(sumSquares: DoubleArray, frames: Int): Boolean {
        val refChannels = sumSquares.size - micCount
        if (refChannels <= 0) return false
        var power = 0.0
        for (ch in micCount until sumSquares.size) power += sumSquares[ch] / frames / refChannels
        return toDb(power) > TdoaZoneEstimator.REF_ACTIVE_DBFS
    }

    private fun dropOld(nowMs: Long) {
        while (chunks.isNotEmpty() && nowMs - chunks.first().timeMs > windowMs) {
            val old = chunks.removeFirst()
            for (i in 0 until micCount) sums[i] -= old.energies[i]
        }
        if (chunks.isEmpty()) {
            sums.fill(0.0)
            // Новая фраза начинается с водителя: другое место должно перевесить его на hysteresisDb
            // (водитель, сместившийся к центру, перевешивает пассажира всего на ~1 dB)
            currentZone = micZones.firstOrNull() ?: MultiChannelAudioSource.ZONE_FRONT_LEFT
        }
        while (recent.isNotEmpty() && nowMs - recent.first().timeMs >= SMOOTH_MS) {
            val old = recent.removeFirst()
            for (i in 0 until micCount) recentSums[i] -= old.energies[i]
        }
        if (recent.isEmpty()) recentSums.fill(0.0)
    }

    private fun toDb(power: Double): Double =
        if (power <= 0.0) -120.0 else 10 * log10(power / FULL_SCALE_POWER)
}
