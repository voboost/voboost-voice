package ru.voboost.voice.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioBufferTest {

    private fun buffer() = AudioBuffer(requestedCapacityBytes = 64, silenceThresholdDb = -20f)

    // 16-bit PCM little-endian, все сэмплы = value
    private fun pcm(samples: Int, value: Int): ByteArray =
        ByteArray(samples * 2).also { for (i in 0 until samples) { it[i * 2] = value.toByte(); it[i * 2 + 1] = (value shr 8).toByte() } }

    private fun AudioBuffer.chunk(value: Int) = put(pcm(4, value), 0, 8)

    @Test
    fun sustainedLoudnessIsSpeechUntilReset() {
        val buffer = buffer()
        buffer.chunk(0)
        repeat(3) { buffer.chunk(20000) }
        assertFalse(buffer.hasSpeech())
        buffer.chunk(20000)
        assertTrue(buffer.hasSpeech())
        buffer.reset()
        assertFalse(buffer.hasSpeech())
    }

    @Test
    fun isolatedSpikesAreNotSpeech() {
        val buffer = buffer()
        repeat(20) {
            buffer.chunk(20000)
            repeat(3) { buffer.chunk(0) }
        }
        assertFalse(buffer.hasSpeech())
    }

    @Test
    fun keepLastDropsOldestData() {
        val buffer = buffer()
        val data = ByteArray(10) { it.toByte() }
        buffer.put(data, 0, data.size)
        buffer.keepLast(4)
        assertEquals(4, buffer.availableBytes())
        val out = ByteArray(4)
        buffer.take(out)
        assertArrayEquals(byteArrayOf(6, 7, 8, 9), out)
    }

    @Test
    fun keepLastKeepsWholeSamplesAndShortData() {
        val buffer = buffer()
        buffer.put(ByteArray(10), 0, 10)
        buffer.keepLast(5)
        assertEquals(4, buffer.availableBytes())
        buffer.keepLast(32)
        assertEquals(4, buffer.availableBytes())
    }

    @Test
    fun keepLastWorksAcrossWrap() {
        val buffer = buffer()
        buffer.put(ByteArray(60), 0, 60)
        buffer.take(ByteArray(60))
        val data = ByteArray(10) { (it + 1).toByte() }
        buffer.put(data, 0, data.size) // запись переходит через конец кольца
        buffer.keepLast(6)
        val out = ByteArray(6)
        buffer.take(out)
        assertArrayEquals(byteArrayOf(5, 6, 7, 8, 9, 10), out)
    }
}
