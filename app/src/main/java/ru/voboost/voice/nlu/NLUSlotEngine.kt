package ru.voboost.voice.nlu

import android.os.SystemClock
import android.util.Log
import ru.voboost.voice.config.CommandConfig
import ru.voboost.voice.config.CommandPhrases
import ru.voboost.voice.config.ConfigManager
import ru.voboost.voice.executor.CommandData
import ru.voboost.voice.nlu.slots.SlotDialog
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
    private val lexicon = SlotLexicon(configManager.readResource(LEXICON))
    private val slotNlu = SlotNlu(lexicon, commands)
    private val freeText = FreeTextMatcher(commands)
    private var encoder: OnnxSentenceEncoder? = null
    private val matcher: SlotPatternMatcher? = createMatcher()
    private val dialog = configManager.getConfig().nlu.let { nlu ->
        SlotDialog(lexicon, nlu.continuationTtlSec * 1000L, nlu.undoTtlSec * 1000L, ::parseWithFallback)
    }

    /** Служебная команда отмены — выполняет VehicleCommandExecutor */
    private val undoCommand: CommandConfig = configManager.getConfig().phrases.let { phrases ->
        CommandConfig(id = NluResult.UNDO_COMMAND_ID,
                      enabled = true,
                      patterns = emptyList(),
                      confirmation = null,
                      phrases = CommandPhrases(success = phrases.undo, failure = phrases.undoNothing))
    }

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
        // Свободный текст ("проложи маршрут до {place}") — раньше слотов: адрес не разбирается на команды
        freeText.match(text)?.let { m ->
            Log.d(TAG, "'$text' -> free text ${m.command.id} ${m.params}")
            return NluResult(listOf(CommandData(data = m.command, phrase = text,
                                                batchId = SystemClock.elapsedRealtime(), params = m.params)),
                             NluResult.Status.OK)
        }
        val turn = dialog.turn(text, SystemClock.elapsedRealtime())
        Log.d(TAG, "'$text' -> ${turn.status} undo=${turn.undo} ${turn.commands.map { it.id }} | ${turn.trace}")

        // Все команды одной фразы — одна "партия" для отмены
        val batchId = SystemClock.elapsedRealtime()
        val commandData = mutableListOf<CommandData>()
        if (turn.undo) commandData += CommandData(data = undoCommand, phrase = text, batchId = batchId)
        turn.commands.mapNotNullTo(commandData) { toCommandData(it, text, batchId) }

        if (commandData.isNotEmpty()) return NluResult(commandData, NluResult.Status.OK)
        val status = when (turn.status) {
            SlotParser.Status.CLARIFY -> NluResult.Status.CLARIFY
            SlotParser.Status.NEGATION -> NluResult.Status.NEGATION
            SlotParser.Status.UNSUPPORTED -> NluResult.Status.UNSUPPORTED
            else -> NluResult.Status.NONE
        }
        return NluResult(emptyList(), status)
    }

    /** Слоты с контекстом; нейросеть — только если правила нашли слова предметной области, но не собрали команду */
    private fun parseWithFallback(text: String, seed: SlotParser.State?): SlotParser.Result {
        val result = slotNlu.parse(text, seed)
        val fallbackAllowed = result.hasDomainWords &&
                              result.status in setOf(SlotParser.Status.CLARIFY, SlotParser.Status.NONE)
        if (!fallbackAllowed || matcher == null) return result
        val normalized = TextNormalizer.normalize(text).joinToString(" ")
        val id = matcher.match(normalized) ?: return result
        Log.i(TAG, "Embedding fallback: '$text' -> $id")
        return SlotParser.Result(listOf(SlotParser.SlotCommand(id, null, text)), SlotParser.Status.OK,
                                 true, "embedding $id", result.state)
    }

    /** Часть фразы с командой передаётся handler'у: "включи кондиционер и поставь 22" -> "поставь 22" */
    private fun toCommandData(command: SlotParser.SlotCommand, fullText: String, batchId: Long): CommandData? {
        val config = configManager.getCommandById(command.id) ?: run {
            Log.w(TAG, "Command not in config: ${command.id}")
            return null
        }
        if (!config.enabled) return null
        // Место из фразы ("подогрей пассажиру") важнее зоны говорящего
        return CommandData(data = config,
                           phrase = command.segment.ifEmpty { fullText },
                           zone = command.params["zone"],
                           batchId = batchId,
                           params = command.params)
    }

    override fun release() {
        encoder?.close()
        encoder = null
    }
}
