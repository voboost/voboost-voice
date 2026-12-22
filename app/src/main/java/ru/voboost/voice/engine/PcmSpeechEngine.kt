package ru.voboost.voice.engine

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import java.util.concurrent.atomic.AtomicBoolean

/** Общее для голосов, которые сами считают звук: деление на предложения, паузы, воспроизведение */
abstract class PcmSpeechEngine(private val tag: String, private val sentencePauseMs: Int) : BaseSpeechEngine() {

    private companion object {
        val SENTENCE_END = Regex("(?<=[.!?…])\\s+")
    }

    @Volatile protected var isInitialized = false
    @Volatile protected var rate = 1.0f
    @Volatile protected var pitch = 1.0f
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val isPlaying = AtomicBoolean(false)
    private var currentJob: Job? = null

    protected abstract val sampleRate: Int
    protected abstract fun load()
    protected abstract fun synthesize(sentence: String): FloatArray
    protected abstract fun release()

    override suspend fun initialize(rate: Float, pitch: Float) {
        this.rate = rate.coerceIn(0.5f, 2.0f)
        this.pitch = pitch.coerceIn(0.5f, 2.0f)
        withContext(Dispatchers.IO) {
            val started = SystemClock.elapsedRealtime()
            load()
            isInitialized = true
            Log.i(tag, "Voice loaded in ${SystemClock.elapsedRealtime() - started} ms (sample rate: $sampleRate)")
        }
    }

    override fun isReady(): Boolean = isInitialized

    override fun speak(text: String) {
        if (text.isBlank()) {
            Log.w(tag, "Empty text, skipping TTS")
            onSpeechFinish()
            return
        }

        if (!isInitialized) {
            Log.w(tag, "TTS not initialized")
            onSpeechFinish()
            return
        }

        Log.d(tag, "Speaking: $text")

        // Запустить воспроизведение если не играет
        if (!isPlaying.get()) {
            currentJob = scope.launch {
                playSpeech(text)
            }
        }
    }

    override fun stop() {
        Log.d(tag, "Stopping TTS playback")
        currentJob?.cancel()
        isPlaying.set(false)
    }

    override fun isAvailable(): Boolean = isInitialized

    override fun shutdown() {
        Log.i(tag, "Shutting down...")
        stop()
        scope.cancel()
        release()
        isInitialized = false
        Log.i(tag, "Shutdown complete")
    }

    private suspend fun playSpeech(text: String) {
        try {
            coroutineScope {
                // Следующее предложение считается, пока звучит текущее
                val sentences = Channel<FloatArray>(Channel.UNLIMITED)
                launch {
                    try {
                        for (sentence in text.split(SENTENCE_END).filter { it.isNotBlank() }) {
                            ensureActive()
                            sentences.send(measured(sentence))
                        }
                    }
                    finally {
                        sentences.close()
                    }
                }
                playAudioData(sentences, sampleRate)
            }
        }
        catch (e: Exception) {
            Log.e(tag, "Error playing speech", e)
        }
        finally {
            onSpeechFinish()
        }
    }

    private fun measured(sentence: String): FloatArray {
        val started = SystemClock.elapsedRealtime()
        val samples = synthesize(sentence)
        val spent = SystemClock.elapsedRealtime() - started
        Log.i(tag, "Synthesis: $spent ms for ${samples.size * 1000L / sampleRate} ms of audio")
        return samples
    }

    @SuppressLint("MissingPermission")
    private suspend fun playAudioData(sentences: Channel<FloatArray>, sampleRate: Int) {
        val bufferSize = AudioTrack.getMinBufferSize(sampleRate,
                                                     AudioFormat.CHANNEL_OUT_MONO,
                                                     AudioFormat.ENCODING_PCM_FLOAT)
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val audioFormat = AudioFormat.Builder()
            .setSampleRate(sampleRate)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
            .build()
        val audioTrack = AudioTrack(audioAttributes,
                                    audioFormat,
                                    bufferSize,
                                    AudioTrack.MODE_STREAM,
                                    AudioManager.AUDIO_SESSION_ID_GENERATE)
        try {
            audioTrack.play()
            var first = true
            for (samples in sentences) {
                if (!first) audioTrack.writeAll(FloatArray(sampleRate * sentencePauseMs / 1000), bufferSize)
                first = false
                audioTrack.writeAll(samples, bufferSize)
            }
            // Тишина длиной в буфер: иначе flush обрежет конец последнего слова
            audioTrack.writeAll(FloatArray(bufferSize / Float.SIZE_BYTES), bufferSize)
            audioTrack.stop()
            audioTrack.flush()
            Log.d(tag, "Audio playback completed")
        }
        finally {
            audioTrack.release()
        }
    }

    private suspend fun AudioTrack.writeAll(audio: FloatArray, bufferSize: Int) {
        val chunkSize = bufferSize / Float.SIZE_BYTES
        var offset = 0
        while (offset < audio.size && currentCoroutineContext().isActive) {
            val written = write(audio, offset, minOf(chunkSize, audio.size - offset), AudioTrack.WRITE_BLOCKING)
            if (written <= 0) throw IllegalStateException("AudioTrack write failed: $written")
            offset += written
        }
    }
}
