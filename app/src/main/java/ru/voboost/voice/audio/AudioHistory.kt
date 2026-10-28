package ru.voboost.voice.audio

/**
 * Последние [seconds] секунд звука в памяти: сырой 6-канальный поток и моно, уходящее в распознавание.
 * Нужен, чтобы сохранить звук фразы уже после того, как её распознали (запись в лог фраз).
 */
class AudioHistory(seconds: Int, sampleRate: Int, rawFrameBytes: Int, monoFrameBytes: Int) {

    private val raw = Ring(seconds * sampleRate * rawFrameBytes)
    private val mono = Ring(seconds * sampleRate * monoFrameBytes)

    @Synchronized
    fun addRaw(data: ByteArray, length: Int) = raw.add(data, length)

    @Synchronized
    fun addMono(data: ByteArray, length: Int) = mono.add(data, length)

    /** Копия буферов в порядке времени: (сырой 6-канальный, моно) */
    @Synchronized
    fun snapshot(): Pair<ByteArray, ByteArray> = raw.copy() to mono.copy()

    private class Ring(size: Int) {
        private val buffer = ByteArray(size)
        private var pos = 0
        private var filled = false

        fun add(data: ByteArray, length: Int) {
            var offset = maxOf(0, length - buffer.size) // блок длиннее буфера — нужен только хвост
            while (offset < length) {
                val n = minOf(length - offset, buffer.size - pos)
                System.arraycopy(data, offset, buffer, pos, n)
                offset += n
                pos += n
                if (pos == buffer.size) {
                    pos = 0
                    filled = true
                }
            }
        }

        fun copy(): ByteArray {
            if (!filled) return buffer.copyOf(pos)
            val out = ByteArray(buffer.size)
            System.arraycopy(buffer, pos, out, 0, buffer.size - pos)
            System.arraycopy(buffer, 0, out, buffer.size - pos, pos)
            return out
        }
    }
}
