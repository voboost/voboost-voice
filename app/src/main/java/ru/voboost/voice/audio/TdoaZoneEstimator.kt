package ru.voboost.voice.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Зона говорящего по времени прихода звука (TDOA): ближайший микрофон слышит голос первым,
 * куда бы ни была повёрнута голова. Громкость ([EnergyZoneDetector]) от поворота головы зависит сильнее.
 *
 * Микрофоны разнесены по салону (по одному над местом): опережение ближайшего — 2–3 мс (30–50 отсчётов).
 * Калибровка колонкой на 4 местах × 3 поворота (2026-10-28): 57/60 отрезков по 3 с верно,
 * вместе с громкостью при неуверенном TDOA — 79/82 на всех записях.
 *
 * Алгоритм (GCC-PHAT):
 * 1. Окна по [WINDOW] сэмплов; окно — речь, если громче шума на [SPEECH_MARGIN_DB] (шум — быстро вниз, медленно вверх)
 *    и динамики молчат (опорные каналы тише [REF_ACTIVE_DBFS]): голос ассистента из колонок сбивал зону
 * 2. Для каждой пары микрофонов копится нормированный взаимный спектр в полосе речи 300–3400 Гц
 * 3. Задержка пары — пик взаимной корреляции в пределах ±[MAX_LAG]; время прихода каждого микрофона —
 *    среднее его задержек относительно остальных (МНК для полного графа пар)
 * 4. Зона — микрофон, услышавший первым, если он опередил следующий на [minLead] отсчётов; иначе null
 * Нет речи [windowMs] — накопленное сбрасывается (новая фраза); в речи старое затухает ([DECAY]).
 */
class TdoaZoneEstimator(private val micZones: List<String>,
                        private val minLead: Int,
                        private val windowMs: Long,
                        sampleRate: Int,
                        private val speechMarginDb: Double = SPEECH_MARGIN_DB) {

    companion object {
        private const val WINDOW = 1024
        private const val FFT_SIZE = 2 * WINDOW
        private const val MAX_LAG = 80 // ±5 мс ≈ 1,7 м разницы пути
        private const val MIN_SPEECH_WINDOWS = 3
        private const val DECAY = 0.97 // память ~3 с речи: в непрерывном разговоре старые фразы забываются
        private const val SPEECH_MARGIN_DB = 9.0 // 6 — шум обдува и музыка без голоса давали ложные зоны
        private const val NOISE_RISE = 0.02 // доля разницы (dB) за окно 64 мс
        private const val NOISE_FALL = 0.5
        private const val BAND_LOW_HZ = 300.0
        private const val BAND_HIGH_HZ = 3400.0
        // Опорные каналы (ch4/ch5): молчат −75…−90 dBFS, ответ ассистента/музыка −47…−58
        const val REF_ACTIVE_DBFS = -65.0
        const val FULL_SCALE_DB = 90.31 // 20·log10(32768)
    }

    private val micCount = micZones.size
    private val pairs = (0 until micCount).flatMap { a -> (a + 1 until micCount).map { b -> a to b } }
    private val bins = FFT_SIZE / 2 + 1
    private val binLow = (BAND_LOW_HZ * FFT_SIZE / sampleRate).toInt()
    private val binHigh = (BAND_HIGH_HZ * FFT_SIZE / sampleRate).toInt().coerceAtMost(bins - 1)
    private val hann = DoubleArray(WINDOW) { 0.5 - 0.5 * cos(2 * PI * it / (WINDOW - 1)) }
    private val fft = Fft(FFT_SIZE)

    private val samples = Array(micCount) { DoubleArray(WINDOW) }
    private var fill = 0
    private var refPower = 0.0 // сумма квадратов опорных каналов за окно
    private val re = Array(micCount) { DoubleArray(FFT_SIZE) }
    private val im = Array(micCount) { DoubleArray(FFT_SIZE) }
    private val accRe = Array(pairs.size) { DoubleArray(bins) }
    private val accIm = Array(pairs.size) { DoubleArray(bins) }
    private val corrRe = DoubleArray(FFT_SIZE)
    private val corrIm = DoubleArray(FFT_SIZE)
    private var speechWindows = 0
    private var lastSpeechMs = 0L
    private var noiseDb = Double.NaN

    /** Зона последней фразы; null — нет речи или TDOA не уверен */
    @Volatile var zone: String? = null
        private set

    /**
     * @param data блок потока: [channels] каналов interleaved, 16 бит LE; микрофоны — первые [micCount] каналов
     */
    fun onData(data: ByteArray, frames: Int, channels: Int, nowMs: Long = System.currentTimeMillis()) {
        if (speechWindows > 0 && nowMs - lastSpeechMs > windowMs) reset()
        for (frame in 0 until frames) {
            val base = frame * channels * 2
            for (mic in 0 until micCount) {
                val offset = base + mic * 2
                samples[mic][fill] = ((data[offset].toInt() and 0xFF) or (data[offset + 1].toInt() shl 8)).toShort().toDouble()
            }
            for (ch in micCount until channels) {
                val offset = base + ch * 2
                val s = ((data[offset].toInt() and 0xFF) or (data[offset + 1].toInt() shl 8)).toShort().toDouble()
                refPower += s * s / (channels - micCount)
            }
            if (++fill == WINDOW) {
                fill = 0
                onWindow(nowMs)
            }
        }
    }

    private fun onWindow(nowMs: Long) {
        var maxPower = 0.0
        for (mic in 0 until micCount) {
            var sum = 0.0
            for (x in samples[mic]) sum += x * x
            maxPower = maxOf(maxPower, sum / WINDOW)
        }
        val levelDb = 10 * log10(maxPower + 1e-9)
        if (noiseDb.isNaN()) noiseDb = levelDb
        noiseDb += (if (levelDb < noiseDb) NOISE_FALL else NOISE_RISE) * (levelDb - noiseDb)
        val refDb = 10 * log10(refPower / WINDOW + 1e-9) - FULL_SCALE_DB
        refPower = 0.0
        if (levelDb - noiseDb < speechMarginDb) return
        // Звук из динамиков (ответ ассистента, музыка) приходит не с места говорящего — сбивает зону
        if (refDb > REF_ACTIVE_DBFS) return

        for (mic in 0 until micCount) {
            val r = re[mic]
            val i = im[mic]
            for (n in 0 until WINDOW) r[n] = samples[mic][n] * hann[n]
            r.fill(0.0, WINDOW, FFT_SIZE)
            i.fill(0.0)
            fft.transform(r, i, inverse = false)
        }
        // PHAT: взаимный спектр с единичной амплитудой — остаётся только фаза (задержка)
        for ((p, pair) in pairs.withIndex()) {
            val (a, b) = pair
            for (k in binLow..binHigh) {
                accRe[p][k] *= DECAY
                accIm[p][k] *= DECAY
                val xr = re[a][k] * re[b][k] + im[a][k] * im[b][k]
                val xi = im[a][k] * re[b][k] - re[a][k] * im[b][k]
                val mag = sqrt(xr * xr + xi * xi) + 1e-9
                accRe[p][k] += xr / mag
                accIm[p][k] += xi / mag
            }
        }
        speechWindows++
        lastSpeechMs = nowMs
        if (speechWindows >= MIN_SPEECH_WINDOWS) zone = decide()
    }

    private fun decide(): String? {
        // arrival[i] — время прихода микрофона i относительно среднего (МНК по всем парам)
        val arrival = DoubleArray(micCount)
        for ((p, pair) in pairs.withIndex()) {
            val (a, b) = pair
            val lag = pairLag(p) // > 0 — b услышал позже a
            arrival[b] += lag.toDouble() / micCount
            arrival[a] -= lag.toDouble() / micCount
        }
        val order = arrival.indices.sortedBy { arrival[it] }
        val lead = arrival[order[1]] - arrival[order[0]]
        return if (lead >= minLead) micZones[order[0]] else null
    }

    private fun pairLag(p: Int): Int {
        // Обратное преобразование эрмитова спектра: восстанавливаем отрицательные частоты
        corrRe.fill(0.0)
        corrIm.fill(0.0)
        for (k in binLow..binHigh) {
            corrRe[k] = accRe[p][k]
            corrIm[k] = accIm[p][k]
            if (k in 1 until FFT_SIZE / 2) {
                corrRe[FFT_SIZE - k] = accRe[p][k]
                corrIm[FFT_SIZE - k] = -accIm[p][k]
            }
        }
        fft.transform(corrRe, corrIm, inverse = true)
        // corr[τ] = Σ a[n+τ]·b[n]: пик при τ < 0 — a раньше b
        var bestLag = 0
        var best = Double.NEGATIVE_INFINITY
        for (tau in -MAX_LAG..MAX_LAG) {
            val v = corrRe[(tau + FFT_SIZE) % FFT_SIZE]
            if (v > best) {
                best = v
                bestLag = tau
            }
        }
        return -bestLag
    }

    private fun reset() {
        for (a in accRe) a.fill(0.0)
        for (a in accIm) a.fill(0.0)
        speechWindows = 0
        zone = null
    }

    /** Комплексное БПФ по основанию 2 (на месте) */
    private class Fft(private val n: Int) {
        private val levels = Integer.numberOfTrailingZeros(n)
        private val cosTable = DoubleArray(n / 2) { cos(2 * PI * it / n) }
        private val sinTable = DoubleArray(n / 2) { sin(2 * PI * it / n) }

        fun transform(re: DoubleArray, im: DoubleArray, inverse: Boolean) {
            for (i in 0 until n) {
                val j = Integer.reverse(i) ushr (32 - levels)
                if (j > i) {
                    var t = re[i]; re[i] = re[j]; re[j] = t
                    t = im[i]; im[i] = im[j]; im[j] = t
                }
            }
            val sign = if (inverse) 1.0 else -1.0
            var size = 2
            while (size <= n) {
                val half = size / 2
                val step = n / size
                for (start in 0 until n step size) {
                    for (k in 0 until half) {
                        val c = cosTable[k * step]
                        val s = sign * sinTable[k * step]
                        val l = start + k + half
                        val tr = re[l] * c - im[l] * s
                        val ti = re[l] * s + im[l] * c
                        re[l] = re[start + k] - tr
                        im[l] = im[start + k] - ti
                        re[start + k] += tr
                        im[start + k] += ti
                    }
                }
                size *= 2
            }
        }
    }
}
