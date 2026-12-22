package ru.voboost.voice.audio

import android.content.Context
import android.util.Log
import ru.voboost.voice.config.AudioConfig

/**
 * Фабрика IAudioSource
 *
 * Источник выбирается в config.json (audio.source):
 * - "multichannel" — libSpeechRecord4Mic.so: 4 микрофона, зона говорящего по громкости
 * - "android" — стандартный AudioRecord (зона всегда front_left)
 *
 * Если многоканальный источник не инициализировался — используется AudioRecord.
 */
object AudioSourceFactory {

    const val TAG = "AudioSourceFactory"
    const val SOURCE_MULTICHANNEL = "multichannel"

    fun create(context: Context, config: AudioConfig): IAudioSource {
        if (config.source.equals(SOURCE_MULTICHANNEL, ignoreCase = true)) {
            val source = try {
                MultiChannelAudioSource(config).takeIf { it.initialize() }
            }
            catch (e: Throwable) { // NativeRecord: UnsatisfiedLinkError при загрузке библиотеки
                Log.e(TAG, "MultiChannelAudioSource unavailable", e)
                null
            }
            if (source != null) {
                Log.i(TAG, "Using MultiChannelAudioSource (4 mics, zone by mic energy)")
                return source
            }
            Log.w(TAG, "Falling back to AndroidAudioSource")
        }
        Log.i(TAG, "Using AndroidAudioSource (zone=front_left)")
        return createAndroidSource(context)
    }

    private fun createAndroidSource(context: Context): IAudioSource {
        return AndroidAudioSource(context).apply {
            if (!initialize()) {
                throw IllegalStateException("Failed to initialize AndroidAudioSource")
            }
        }
    }
}
