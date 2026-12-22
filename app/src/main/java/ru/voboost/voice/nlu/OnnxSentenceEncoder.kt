package ru.voboost.voice.nlu

import ai.djl.huggingface.tokenizers.HuggingFaceTokenizer
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.InputStream
import java.nio.LongBuffer
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.sqrt

/**
 * Векторизация предложений ONNX-моделью (scripts/nlu_bench/export_onnx.py).
 *
 * Поддерживаются выходы:
 *  - [1, dim] — модель уже отдаёт вектор предложения (rubert-tiny2 из export_onnx.py)
 *  - [1, seq, dim] — эмбеддинги токенов, усредняются по attention mask
 * Результат всегда L2-нормализован, близость = скалярное произведение.
 */
class OnnxSentenceEncoder(modelBytes: ByteArray, tokenizerStream: InputStream) : AutoCloseable {

    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession = env.createSession(modelBytes, OrtSession.SessionOptions())
    private val tokenizer: HuggingFaceTokenizer = tokenizerStream.use { HuggingFaceTokenizer.newInstance(it, mapOf()) }
    private val lock = ReentrantLock()

    fun encode(text: String): FloatArray = lock.withLock {
        val encoding = tokenizer.encode(text)
        val ids = encoding.ids
        val mask = encoding.attentionMask
        val types = encoding.typeIds
        val shape = longArrayOf(1, ids.size.toLong())

        OnnxTensor.createTensor(env, LongBuffer.wrap(ids), shape).use { idsTensor ->
            OnnxTensor.createTensor(env, LongBuffer.wrap(mask), shape).use { maskTensor ->
                OnnxTensor.createTensor(env, LongBuffer.wrap(types), shape).use { typesTensor ->
                    val inputs = mapOf("input_ids" to idsTensor,
                                       "attention_mask" to maskTensor,
                                       "token_type_ids" to typesTensor)
                    session.run(inputs).use { result ->
                        normalize(extract(result[0].value, mask))
                    }
                }
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun extract(output: Any, mask: LongArray): FloatArray = when (output) {
        is Array<*> -> when (val first = output[0]) {
            is FloatArray -> first.copyOf()                       // [1, dim]
            is Array<*> -> meanPool(first as Array<FloatArray>, mask) // [1, seq, dim]
            else -> error("Unexpected output type: ${first?.javaClass}")
        }
        else -> error("Unexpected output type: ${output.javaClass}")
    }

    private fun meanPool(tokens: Array<FloatArray>, mask: LongArray): FloatArray {
        val result = FloatArray(tokens[0].size)
        var count = 0
        for (i in tokens.indices) {
            if (i < mask.size && mask[i] == 1L) {
                count++
                for (d in result.indices) result[d] += tokens[i][d]
            }
        }
        if (count > 0) for (d in result.indices) result[d] /= count
        return result
    }

    private fun normalize(v: FloatArray): FloatArray {
        val norm = sqrt(v.sumOf { (it * it).toDouble() }).toFloat()
        if (norm > 0) for (i in v.indices) v[i] /= norm
        return v
    }

    override fun close() {
        session.close()
        tokenizer.close()
    }
}
