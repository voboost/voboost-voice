package ru.voboost.voice.audio

import android.util.Log
import ru.voboost.voice.config.ApmConfig

/**
 * Обработка звука WebRTC Audio Processing (libvoboost_apm.so, сборка — scripts/native/webrtc-apm/build.sh).
 *
 * Цепочка: фильтр низких частот -> AEC3 по опорным каналам ch4/ch5 (музыка, голос ассистента) ->
 * шумоподавление -> фиксированное усиление с ограничителем. Работает кадрами по 10 мс:
 * выход отстаёт от входа на 10 мс, длина выхода равна длине входа.
 */
class WebRtcApm private constructor(private var handle: Long) {

    companion object {
        private const val TAG = "WebRtcApm"

        /** null — библиотека не загрузилась или APM не создан (тогда звук идёт без обработки) */
        fun create(config: ApmConfig, sampleRate: Int, gainDb: Float): WebRtcApm? = try {
            System.loadLibrary("voboost_apm")
            val handle = nativeCreate(sampleRate, config.echoCancel, config.noiseSuppression, config.highPass, gainDb)
            if (handle == 0L) null else WebRtcApm(handle)
        }
        catch (e: Throwable) { // UnsatisfiedLinkError
            Log.e(TAG, "Failed to create APM", e)
            null
        }

        @JvmStatic private external fun nativeCreate(sampleRate: Int, echoCancel: Boolean, noiseLevel: Int,
                                                     highPass: Boolean, gainDb: Float): Long
        @JvmStatic private external fun nativeProcess(handle: Long, source: ByteArray, frames: Int, mono: ByteArray): Int
        @JvmStatic private external fun nativeStats(handle: Long): FloatArray
        @JvmStatic private external fun nativeRelease(handle: Long)
    }

    /**
     * source — блок 6-канального потока (опорные каналы ch4/ch5), mono — моно микрофонов того же блока
     * (16 бит LE, frames сэмплов); результат пишется в mono.
     */
    @Synchronized
    fun process(source: ByteArray, frames: Int, mono: ByteArray) {
        if (handle != 0L) nativeProcess(handle, source, frames, mono)
    }

    /** Строка для лога: ERL/ERLE (dB), задержка эха (мс), вероятность остаточного эха */
    @Synchronized
    fun statsLine(): String {
        if (handle == 0L) return "released"
        val s = nativeStats(handle)
        return "ERL=%.1f ERLE=%.1f delay=%.0fms residual=%.2f".format(s[0], s[1], s[2], s[3])
    }

    @Synchronized
    fun release() {
        if (handle == 0L) return
        nativeRelease(handle)
        handle = 0L
    }
}
