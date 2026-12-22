package ru.voboost.voice.engine.vosk

import android.util.Log
import ru.voboost.voice.engine.IRecognitionEngine
import ru.voboost.voice.engine.RecognitionEngineResult
import org.json.JSONObject
import org.vosk.Recognizer

/**
 * Поток распознавания речи Vosk
 * Отвечает ТОЛЬКО за преобразование PCM данных в текст
 *
 * Реализует IRecognitionEngine напрямую — без лишних обёрток
 *
 * НЕ управляет состоянием, НЕ работает с IAudioSource
 * Только PCM > Text
 *
 * [keywordRecognizer] — распознаватель с грамматикой из ключевых фраз для ожидания активации:
 * декодер в разы легче полного, полный [commandRecognizer] работает только для команд
 */
class VoskRecognitionEngine(private val commandRecognizer: Recognizer,
                            private val keywordRecognizer: Recognizer? = null)
    : IRecognitionEngine {

    companion object {
        const val TAG = "VoskStream"
    }

    // Активный распознаватель; меняется только под recognizerLock
    private var recognizer: Recognizer = commandRecognizer

    @Volatile
    private var needsRecreation = false
    // Блокировка для защиты от race condition между reset() и acceptWaveform()
    private val recognizerLock = Any()

    /**
     * Принять порцию PCM данных и распознать
     * @param pcm PCM данные (16-bit, mono, 16000 Hz)
     * @return Результат распознавания или null если ничего не распознано
     */
    override fun acceptWaveform(pcm: ByteArray, start: Int, end: Int): RecognitionEngineResult? {
        if (pcm.isEmpty()) return null

        // Синхронизация чтобы избежать race condition с reset()
        synchronized(recognizerLock) { // Если нужен сброс — выполняем его безопасно
            if (needsRecreation) {
                needsRecreation = false
                Log.d(TAG, "Resetting recognizer after reset() was called")
                try {
                    recognizer.reset()
                }
                catch (e: Exception) {
                    Log.w(TAG, "Reset during acceptWaveform failed (expected): ${e.message}")
                }
            }

            val chunkSize = end - start
            val chunk = pcm.copyOfRange(start, end)
            return try {
                if (recognizer.acceptWaveForm(chunk, chunkSize)) { // Финальный результат
                    val text = extractText(recognizer.result)
                    if (text.isNotEmpty()) {
                        Log.d(TAG, "Final result: $text")
                        RecognitionEngineResult(text = text, isFinal = true)
                    }
                    else null
                }
                else { // Частичный результат (для логов/UI)
                    val partialText = extractText(recognizer.partialResult)
                    if (partialText.isNotEmpty()) {
                        Log.v(TAG, "Partial result: $partialText")
                        RecognitionEngineResult(text = partialText, isPartial = true)
                    }
                    else null
                }
            }
            catch (e: Exception) {
                Log.e(TAG, "Error recognizing waveform", e)
                null
            }
        }
    }

    /**
     * Получить финальный результат (для завершения распознавания)
     */
    override fun getFinalResult(): RecognitionEngineResult? {
        synchronized(recognizerLock) {
            return try {
                val text = extractText(recognizer.finalResult)
                if (text.isNotEmpty()) {
                    RecognitionEngineResult(text = text, isFinal = true)
                }
                else null
            }
            catch (e: Exception) {
                Log.e(TAG, "Error getting final result", e)
                null
            }
        }
    }

    /**
     * Сбросить распознавание (начать заново)
     */
    override fun reset() { // НЕ вызываем reset() на активном декодере — это вызывает race condition в C++ коде Vosk!
        // Просто устанавливаем флаг — сброс произойдёт при следующем acceptWaveform
        synchronized(recognizerLock) {
            Log.d(TAG, "reset() called — will reset on next acceptWaveform")
            needsRecreation = true
        }
    }

    /**
     * Ожидание ключевой фразы: распознаватель с грамматикой (если есть), иначе полный
     */
    override fun setKeywordMode(enabled: Boolean) {
        synchronized(recognizerLock) {
            val next = if (enabled) keywordRecognizer ?: commandRecognizer else commandRecognizer
            if (next === recognizer) return
            recognizer = next
            needsRecreation = true // новый распознаватель начинает с чистого состояния
        }
    }

    /**
     * Освободить ресурсы
     */
    override fun release() {
        synchronized(recognizerLock) {
            try {
                commandRecognizer.close()
                keywordRecognizer?.close()
            }
            catch (e: Exception) {
                Log.e(TAG, "Error releasing recognizer", e)
            }
        }
    }

    private fun extractText(jsonResult: String): String {
        return try {
            val json = JSONObject(jsonResult)
            json.optString("text", "")
        }
        catch (e: Exception) {
            Log.w(TAG, "Failed to parse JSON result", e)
            ""
        }
    }
}


