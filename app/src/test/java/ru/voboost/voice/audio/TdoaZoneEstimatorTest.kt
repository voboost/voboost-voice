package ru.voboost.voice.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.random.Random

class TdoaZoneEstimatorTest {

    private val zones = listOf("front_left", "front_right", "second_left", "second_right")

    private fun estimator() = TdoaZoneEstimator(zones, minLead = 5, windowMs = 2000, sampleRate = 16000)

    /**
     * 6-канальный поток: тишина, затем один и тот же шум ("голос") на 4 микрофонах с задержками [delays] отсчётов
     * плюс слабый независимый шум на каждом микрофоне.
     */
    private fun stream(delays: IntArray, quietSamples: Int = 16000, voiceSamples: Int = 32000,
                       fromSpeakers: Boolean = false): ByteArray {
        val rnd = Random(1)
        val total = quietSamples + voiceSamples
        val voice = DoubleArray(total + 100) { if (it >= quietSamples) rnd.nextDouble(-3000.0, 3000.0) else 0.0 }
        val out = ByteArray(total * 6 * 2)
        for (n in 0 until total) {
            for (ch in 0 until 6) {
                val v = if (ch < 4) {
                    val src = n - delays[ch]
                    (if (src >= 0) voice[src] else 0.0) + rnd.nextDouble(-30.0, 30.0)
                }
                else if (fromSpeakers) voice[n] / 4 // опорные каналы: тот же звук идёт из динамиков
                else 0.0
                val s = v.toInt().coerceIn(-32768, 32767)
                val i = (n * 6 + ch) * 2
                out[i] = s.toByte()
                out[i + 1] = (s shr 8).toByte()
            }
        }
        return out
    }

    private fun TdoaZoneEstimator.feed(data: ByteArray) {
        val block = 320 * 6 * 2
        var t = 0L
        for (offset in data.indices step block) {
            val chunk = data.copyOfRange(offset, minOf(data.size, offset + block))
            onData(chunk, chunk.size / 12, 6, nowMs = t)
            t += 20
        }
    }

    @Test
    fun nearestMicrophoneHearsFirst() {
        for ((nearest, delays) in listOf(0 to intArrayOf(0, 33, 48, 50),
                                         1 to intArrayOf(44, 0, 75, 31),
                                         2 to intArrayOf(36, 52, 0, 27),
                                         3 to intArrayOf(47, 34, 28, 0))) {
            val e = estimator()
            e.feed(stream(delays))
            assertEquals(zones[nearest], e.zone)
        }
    }

    @Test
    fun noConfidentZoneWhenTwoMicsHearAtOnce() {
        val e = estimator()
        e.feed(stream(intArrayOf(0, 2, 40, 45)))
        assertNull(e.zone)
    }

    @Test
    fun soundFromSpeakersIsIgnored() {
        val e = estimator()
        e.feed(stream(intArrayOf(44, 0, 75, 31), fromSpeakers = true))
        assertNull(e.zone)
    }

    @Test
    fun silenceGivesNoZone() {
        val e = estimator()
        e.feed(stream(intArrayOf(0, 33, 48, 50), quietSamples = 32000, voiceSamples = 0))
        assertNull(e.zone)
    }
}
