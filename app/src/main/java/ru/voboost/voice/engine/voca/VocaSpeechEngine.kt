package ru.voboost.voice.engine.voca

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import ru.voboost.voice.config.OfflineTtsConfig
import ru.voboost.voice.engine.PcmSpeechEngine
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln

/**
 * Голос tiny-voca-ru на ONNX Runtime, модель лежит в APK (assets/tts)
 *
 * Модель: https://huggingface.co/egnch/tiny-voca-ru
 */
class VocaSpeechEngine(private val context: Context, private val config: OfflineTtsConfig)
    : PcmSpeechEngine(TAG, config.sentencePauseMs) {

    companion object {
        const val TAG = "VocaSynthesis"
        private const val THREADS = 2
        private const val PEAK = 0.99f
        private const val MAX_ACCENT_LETTERS = 58
        private const val FIRST_LETTER_ID = 12L
        private const val VOWELS = "аеёиоуыэюя"
    }

    override val sampleRate = 24000

    private val environment = OrtEnvironment.getEnvironment()
    private val voice = if (config.voice.equals("female", ignoreCase = true)) 0L else 1L
    private lateinit var accentNet: OrtSession
    private lateinit var voiceNet: OrtSession
    private lateinit var phonemizer: Phonemizer

    override fun load() {
        accentNet = session("accent.onnx", 1)
        voiceNet = session("voice.onnx", THREADS)
        val dictionary = context.assets.open("tts/stress.bin").use(::StressDictionary)
        phonemizer = Phonemizer(Accents(dictionary, config.pronunciation, ::predictAccent))
    }

    override fun synthesize(sentence: String): FloatArray {
        val phones = phonemizer.of(sentence) ?: return FloatArray(0)
        val samples = run(voiceNet, mapOf("tokens" to arrayOf(phones.ids),
                                          "stress" to arrayOf(phones.stress),
                                          "voice" to longArrayOf(voice),
                                          "speed" to floatArrayOf(rate),
                                          "pitch_shift" to floatArrayOf(ln(pitch)),
                                          "pitch_range" to floatArrayOf(config.intonation.coerceIn(0f, 3f)))) {
            (it[0].value as Array<*>)[0] as FloatArray
        }
        val loudest = samples.maxOfOrNull { abs(it) } ?: 0f
        if (loudest > PEAK) for (i in samples.indices) samples[i] *= PEAK / loudest
        return samples
    }

    override fun release() {
        if (::voiceNet.isInitialized) voiceNet.close()
        if (::accentNet.isInitialized) accentNet.close()
    }

    private fun predictAccent(word: String): String? {
        if (word.length > MAX_ACCENT_LETTERS || word.none { it in VOWELS }) return null
        val letters = word.map { Lexicon.ACCENT_ALPHABET.indexOf(it) }.map { if (it < 0) 1L else it + FIRST_LETTER_ID }
        val ids = longArrayOf(2L) + letters + 3L
        val logits = run(accentNet, mapOf("input_ids" to arrayOf(ids),
                                          "attention_mask" to arrayOf(LongArray(ids.size) { 1L }),
                                          "token_type_ids" to arrayOf(LongArray(ids.size)))) {
            @Suppress("UNCHECKED_CAST")
            (it[0].value as Array<Array<FloatArray>>)[0]
        }
        val stressed = word.indices.filter { word[it] in VOWELS }
            .minByOrNull { i -> logits[i + 1].sumOf { exp((it - logits[i + 1][1]).toDouble()) } } ?: return null
        return word.substring(0, stressed) + "+" + word.substring(stressed)
    }

    private fun session(name: String, threads: Int): OrtSession {
        val options = OrtSession.SessionOptions().apply { setIntraOpNumThreads(threads) }
        return environment.createSession(context.assets.open("tts/$name").use { it.readBytes() }, options)
    }

    private fun <T> run(session: OrtSession, inputs: Map<String, Any>, read: (OrtSession.Result) -> T): T {
        val tensors = inputs.mapValues { OnnxTensor.createTensor(environment, it.value) }
        try {
            return session.run(tensors).use(read)
        }
        finally {
            tensors.values.forEach { it.close() }
        }
    }
}
