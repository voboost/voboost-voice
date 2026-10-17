package ru.voboost.voice.audio

import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Фиксированный кольцевой буфер для аудио + детектор тишины.
 *
 * Особенности:
 * - ❌ Нет аллокаций в hot path (фиксированный размер)
 * - ❌ Нет динамического расширения (предсказуемая память)
 * - ✅ Встроенный детектор тишины: пик чанка выше max(порог, шум * NOISE_MARGIN);
 *   уровень шума отслеживается (быстро вниз, медленно вверх) — для потоков без шумоподавления
 * - ✅ Thread-safe через ReentrantLock (быстрее synchronized для частых операций)
 */
class AudioBuffer(requestedCapacityBytes: Int = 256 * 1024, // 256KB ~ 8 сек @16kHz/16bit mono
                  private val sampleRate: Int = 16000,
                  private val bitsPerSample: Int = 16,
                  // Параметры детектора тишины
                  private var silenceThresholdDb: Float = -45f, // dBFS, типично -50..-40
                  private var minSilenceDurationMs: Int = 600,  // сколько тишины считать концом фразы
                  private val rmsWindowSizeMs: Int = 50 ) { // окно для расчёта RMS
    companion object {
        const val TAG = "AudioBuffer"
        private const val NOISE_MARGIN = 3.0   // речь — пик выше шума на ~10 дБ
        private const val NOISE_RISE = 0.002   // скорость роста оценки шума за чанк (~8 с при чанках 16 мс)
        private val LOCK = ReentrantLock()
    }

    // Ёмкость — степень двойки (индексы считаются маской capacityBytes - 1): 8 с = 256000 -> 262144
    val capacityBytes: Int = Integer.highestOneBit(maxOf(requestedCapacityBytes, 2) - 1) shl 1
    private val buffer = ByteArray(capacityBytes)
    private var head: Int = 0 // откуда читать
    private var tail: Int = 0 // куда писать
    private var size: Int = 0 // сколько данных доступно
    // Состояние детектора тишины
    private var lastSpeechTimeMs: Long = 0
    private var rmsSum: Long = 0
    private var rmsCount: Int = 0
    private val rmsWindowSamples: Int = (sampleRate * rmsWindowSizeMs) / 1000

    // Конверсия порога: dBFS → линейная амплитуда (для 16-bit PCM)
    private var silenceThresholdLinear = thresholdLinear(silenceThresholdDb)
    private var noiseFloor = -1.0 // пиковый уровень шума; < 0 — ещё не оценён

    private fun thresholdLinear(db: Float) = (Short.MAX_VALUE * Math.pow(10.0, db / 20.0)).toInt()

    /**
     * Добавить аудио-данные. Возвращает true, если обнаружен конец фразы (тишина).
     *
     * ⚠️ Вызывается из аудио-коллбэка — НЕ ДОЛЖЕН аллоцировать!
     */
    fun put(data: ByteArray, offset: Int, length: Int): Boolean {
        LOCK.lock()
        try {
            // 1. Записываем данные в кольцевой буфер
            var written = 0
            while (written < length) {
                val space = capacityBytes - tail
                val toWrite = minOf(length - written, space)
                System.arraycopy(data, offset + written, buffer, tail, toWrite)
                tail = (tail + toWrite) and (capacityBytes - 1) // быстрый mod для степени двойки
                size += toWrite
                if (size > capacityBytes) { // переполнение: самые старые данные перезаписаны
                    size = capacityBytes
                    head = tail
                }
                written += toWrite
            }
            // 2. Обновляем детектор тишины
            val now = System.currentTimeMillis()
            if (hasSpeechActivity(data, offset, length)) {
                lastSpeechTimeMs = now
            }
            // 3. Проверяем, не прошла ли тишина дольше порога
            val silenceDuration = now - lastSpeechTimeMs
            return silenceDuration >= minSilenceDurationMs && size > 0

        } finally {
            LOCK.unlock()
        }
    }

    /**
     * Проверить, есть ли активность речи в чанке: пик выше порога и выше уровня шума
     */
    private fun hasSpeechActivity(data: ByteArray, offset: Int, length: Int): Boolean {
        // Работаем только с 16-bit PCM (2 байта на сэмпл, little-endian)
        if (bitsPerSample != 16) return true // fallback

        var peak = 0
        val end = offset + length - 1

        var i = offset
        while (i < end) {
            // Читаем 16-bit sample (little-endian, со знаком)
            val sample = ((data[i].toInt() and 0xFF) or (data[i + 1].toInt() shl 8)).toShort().toInt()
            val amplitude = kotlin.math.abs(sample)
            if (amplitude > peak) peak = amplitude
            i += 2
        }

        val threshold = maxOf(silenceThresholdLinear.toDouble(), noiseFloor * NOISE_MARGIN)
        noiseFloor = when {
            noiseFloor < 0 || peak < noiseFloor -> peak.toDouble()
            else -> noiseFloor + (peak - noiseFloor) * NOISE_RISE
        }
        return peak > threshold
    }

    /**
     * Извлечь данные для обработки. Возвращает количество скопированных байт.
     *
     * @param destination буфер для копирования (должен быть достаточно большим)
     * @param maxSize максимальное количество байт для извлечения (оптимизация)
     */
    fun take(destination: ByteArray, maxSize: Int = destination.size): Int {
        LOCK.lock()
        try {
            if (size == 0) return 0

            val toCopy = minOf(size, destination.size, maxSize)
            var copied = 0
            var readPos = head

            while (copied < toCopy) {
                val available = capacityBytes - readPos
                val chunk = minOf(toCopy - copied, available)
                System.arraycopy(buffer, readPos, destination, copied, chunk)
                readPos = (readPos + chunk) and (capacityBytes - 1)
                copied += chunk
            }

            head = readPos
            size -= copied
            return copied

        } finally {
            LOCK.unlock()
        }
    }

    /**
     * Быстрая проверка: есть ли данные для обработки
     */
    fun hasData(minBytes: Int = 1): Boolean = LOCK.withLock { size >= minBytes }

    /**
     * Количество доступных байт
     */
    fun availableBytes(): Int = LOCK.withLock { size }

    /**
     * Сбросить буфер и детектор тишины
     */
    fun reset() {
        LOCK.lock()
        try {
            head = 0
            tail = 0
            size = 0
            lastSpeechTimeMs = 0
            rmsSum = 0
            rmsCount = 0
        } finally {
            LOCK.unlock()
        }
    }

    /**
     * Конфигурация детектора тишины "на лету"
     */
    fun updateSilenceParams(thresholdDb: Float? = null,
                            minDurationMs: Int? = null) {
        LOCK.lock()
        try {
            thresholdDb?.let {
                silenceThresholdDb = it
                silenceThresholdLinear = thresholdLinear(it)
            }
            minDurationMs?.let { minSilenceDurationMs = it }
        } finally {
            LOCK.unlock()
        }
    }
}

