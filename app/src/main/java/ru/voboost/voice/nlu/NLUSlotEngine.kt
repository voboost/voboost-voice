package ru.voboost.voice.nlu

import android.util.Log
import ru.voboost.voice.config.CommandConfig
import ru.voboost.voice.config.ConfigManager
import ru.voboost.voice.executor.CommandData
import ru.voboost.voice.nlu.slots.SlotLexicon
import ru.voboost.voice.nlu.slots.SlotNlu
import ru.voboost.voice.nlu.slots.SlotParser
import ru.voboost.voice.nlu.slots.SlotPatternMatcher
import ru.voboost.voice.nlu.slots.TextNormalizer

/**
 * NLU: точное совпадение -> разбор по слотам (lexicon.json) -> нейросеть для идиом.
 *
 * Нейросеть (rubert-tiny2, assets/nlu/encoder.onnx) используется только если слоты нашли слова
 * предметной области, но не собрали команду ("отвяжи коней"), и только при высокой уверенности.
 * Параметры подобраны на тестовом стенде scripts/nlu_bench.
 */
class NLUSlotEngine(configManager: ConfigManager) : BaseNluEngine(configManager) {

    companion object {
        const val TAG = "NLUSlotEngine"
        private const val LEXICON = "lexicon.json"
        private const val ENCODER_MODEL = "nlu/encoder.onnx"
        private const val ENCODER_TOKENIZER = "nlu/tokenizer.json"
    }

    private val commands: List<CommandConfig> = configManager.getConfig().commands
    private val slotNlu = SlotNlu(SlotLexicon(configManager.readResource(LEXICON)), commands)
    private var encoder: OnnxSentenceEncoder? = null
    private val matcher: SlotPatternMatcher? = createMatcher()

    private fun createMatcher(): SlotPatternMatcher? = try {
        val encoder = OnnxSentenceEncoder(configManager.openAsset(ENCODER_MODEL).use { it.readBytes() },
                                          configManager.openAsset(ENCODER_TOKENIZER))
        this.encoder = encoder
        val nluConfig = configManager.getConfig().nlu
        SlotPatternMatcher(commands, nluConfig.embeddingThreshold, nluConfig.embeddingMargin) { encoder.encode(it) }
            .also { Log.i(TAG, "Embedding fallback ready: ${it.patternCount} patterns") }
    }
    catch (e: Throwable) {
        Log.e(TAG, "Embedding fallback unavailable, slots only", e)
        null
    }

    override fun doParseCommand(text: String, contextCmd: List<String>): CommandData? =
        parseCommands(text, contextCmd).commands.firstOrNull()

    override fun parseCommands(text: String, contextCmd: List<String>): NluResult {
        val result = slotNlu.parse(text)
        Log.d(TAG, "'$text' -> ${result.status} ${result.commands.map { it.id }} | ${result.trace}")

        if (result.status == SlotParser.Status.OK) {
            return NluResult(result.commands.mapNotNull { toCommandData(it, text) }, NluResult.Status.OK)
        }
        // Нейросеть — только если правила нашли слова предметной области, но не собрали команду
        val fallbackAllowed = result.hasDomainWords &&
                              result.status in setOf(SlotParser.Status.CLARIFY, SlotParser.Status.NONE)
        if (fallbackAllowed && matcher != null) {
            val normalized = TextNormalizer.normalize(text).joinToString(" ")
            matcher.match(normalized)?.let { id ->
                Log.i(TAG, "Embedding fallback: '$text' -> $id")
                configManager.getCommandById(id)?.let {
                    return NluResult(listOf(CommandData(data = it, phrase = text)), NluResult.Status.OK)
                }
            }
        }
        val status = when (result.status) {
            SlotParser.Status.CLARIFY -> NluResult.Status.CLARIFY
            SlotParser.Status.NEGATION -> NluResult.Status.NEGATION
            SlotParser.Status.UNSUPPORTED -> NluResult.Status.UNSUPPORTED
            else -> NluResult.Status.NONE
        }
        return NluResult(emptyList(), status)
    }

    /** Часть фразы с командой передаётся handler'у: "включи кондиционер и поставь 22" -> "поставь 22" */
    private fun toCommandData(command: SlotParser.SlotCommand, fullText: String): CommandData? {
        val config = configManager.getCommandById(command.id) ?: run {
            Log.w(TAG, "Command not in config: ${command.id}")
            return null
        }
        if (!config.enabled) return null
        return CommandData(data = config, phrase = command.segment.ifEmpty { fullText })
    }

    override fun release() {
        encoder?.close()
        encoder = null
    }
}
