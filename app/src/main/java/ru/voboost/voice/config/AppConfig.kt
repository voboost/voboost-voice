package ru.voboost.voice.config

import com.google.gson.annotations.SerializedName

/**
 * Основная конфигурация приложения
 * ? Все поля имеют значения по умолчанию
 */
data class AppConfig(@SerializedName("version") val version: String = "1.0",
                     @SerializedName("language") val language: String = "ru-RU",
                     @SerializedName("activation") val activation: ActivationConfig = ActivationConfig(),
                     @SerializedName("speech") val speech: SpeechConfig = SpeechConfig(),
                     @SerializedName("tts") val tts: TtsConfig = TtsConfig(),
                     @SerializedName("nlu") val nlu: NLUConfig = NLUConfig(),
                     @SerializedName("confirmation") val confirmation: ConfirmationConfig = ConfirmationConfig(),
                     @SerializedName("phrases") val phrases: DefaultPhrases = DefaultPhrases(),
                     @SerializedName("audio") val audio: AudioConfig = AudioConfig(),
                     @SerializedName("warnings") val warnings: WarningsConfig = WarningsConfig(),
                     @SerializedName("recorder") val recorder: RecorderConfig = RecorderConfig(),
                     @SerializedName("commands") val commands: List<CommandConfig> = emptyList())

/**
 * Источник звука и определение зоны говорящего
 *
 * source: "android" — AudioRecord (моно, зона всегда front_left)
 *         "multichannel" — libSpeechRecord4Mic.so: 6 каналов (4 микрофона + 2 опорных),
 *                          зона — по громкости микрофонов
 * mic_zones: зона для каждого из 4 микрофонных каналов (порядок каналов в потоке)
 * mic_gains: калибровочные множители громкости каналов
 * output_channel: канал для распознавания (0..3), -1 — канал зоны говорящего, -2 — среднее всех микрофонов
 * output_gain_db: усиление канала для распознавания (сырой поток HOTWORD без AGC очень тихий)
 * speech_margin_db: кадр — речь, если громче шума своего микрофона на столько dB (шум отслеживается сам)
 * zone_hysteresis_db: зона меняется, только если новый микрофон громче текущего на столько dB
 * zone_window_ms: окно усреднения громкости для выбора зоны
 * zone_tdoa_min_lead: зона по времени прихода (TdoaZoneEstimator), если ближайший микрофон опередил следующий
 *                     на столько отсчётов (1/16000 с); иначе по громкости. 0 — только громкость
 * apm: обработка WebRTC (только multichannel), см. [ApmConfig]
 */
data class AudioConfig(@SerializedName("source") val source: String = "android",
                       @SerializedName("mic_zones") val micZones: List<String> = listOf("front_left",
                                                                                        "front_right",
                                                                                        "second_left",
                                                                                        "second_right"),
                       @SerializedName("mic_gains") val micGains: List<Float> = listOf(1f, 1f, 1f, 1f),
                       @SerializedName("output_channel") val outputChannel: Int = -1,
                       @SerializedName("output_gain_db") val outputGainDb: Float = 0f,
                       @SerializedName("speech_margin_db") val speechMarginDb: Float = 12f,
                       @SerializedName("zone_hysteresis_db") val zoneHysteresisDb: Float = 1.5f,
                       @SerializedName("zone_window_ms") val zoneWindowMs: Long = 2000,
                       @SerializedName("zone_tdoa_min_lead") val zoneTdoaMinLead: Int = 5,
                       @SerializedName("apm") val apm: ApmConfig = ApmConfig())

/**
 * WebRTC Audio Processing для многоканального источника
 *
 * enabled: включить обработку (output_gain_db тогда применяется после неё, с ограничителем)
 * echo_cancel: AEC3 по опорным каналам ch4/ch5 (сигнал динамиков)
 * noise_suppression: -1 — выкл, 0..3 — слабое, умеренное, сильное, очень сильное
 * high_pass: фильтр низких частот (гул двигателя и дороги)
 */
data class ApmConfig(@SerializedName("enabled") val enabled: Boolean = false,
                     @SerializedName("echo_cancel") val echoCancel: Boolean = true,
                     @SerializedName("noise_suppression") val noiseSuppression: Int = 2,
                     @SerializedName("high_pass") val highPass: Boolean = true)

/**
 * Конфигурация активации
 */
data class ActivationConfig(
    @SerializedName("keyword") val keyword: String = "привет машина",
    @SerializedName("alternative_keywords") val alternativeKeywords: List<String> = listOf("окей вобуст",
                                                                                           "привет вобуст"),
    @SerializedName("button_keycode") val buttonKeycode: Int = 16,
    // Только кнопка: в простое микрофон и распознавание выключены (ключевая фраза не слушается)
    @SerializedName("button_only") val buttonOnly: Boolean = false,
    // Ключевая фраза полным распознаванием вместо грамматики из фраз: дороже по CPU
    @SerializedName("keyword_full_asr") val keywordFullAsr: Boolean = false,
    // Ожидание следующей команды без ключевой фразы после ответа, мс (0 — выключено);
    // в нём принимается только распознанная команда, остальное молча завершает диалог
    @SerializedName("follow_up_ms") val followUpMs: Long = 6000,
    // Приглушать музыку в ожидании; false — громкость возвращается, а ожидание есть и после команд музыки
    @SerializedName("follow_up_duck") val followUpDuck: Boolean = true,
    // Сколько после команды жив контекст: на нажатие кнопки в этом окне отвечает listening_continue.
    // Меньше nlu.continuation_ttl_sec: на ответ и новую фразу тоже уходит время
    @SerializedName("context_ms") val contextMs: Long = 20000,
                           )

/**
 * Конфигурация распознавания речи
 */
data class SpeechConfig(@SerializedName("offline") val offline: OfflineSpeechConfig = OfflineSpeechConfig(),
                        @SerializedName("online") val online: OnlineSpeechConfig = OnlineSpeechConfig())

data class OfflineSpeechConfig(@SerializedName("enabled") val enabled: Boolean = true,
                               @SerializedName("engine") val engine: String = "vosk",
                               @SerializedName("max_attempts") val maxAttempts: Int = 3)

data class OnlineSpeechConfig(@SerializedName("enabled") val enabled: Boolean = false,
                              @SerializedName("engine") val engine: String = "yandex",
                              @SerializedName("api_key") val apiKey: String = "",
                              @SerializedName("folder_id") val folderId: String = "")

/**
 * Конфигурация TTS
 */
data class TtsConfig(@SerializedName("offline") val offline: OfflineTtsConfig = OfflineTtsConfig(),
                     @SerializedName("online") val online: OnlineTtsConfig = OnlineTtsConfig())

/**
 * Конфигурация NLU
 */
data class NLUConfig(
    // "slots" — разбор по слотам + нейросеть для идиом; "parser" — regex
    @SerializedName("engine") val engine: String = "slots",
    // Порог близости для нейросети (если слоты не собрали команду), подобран на scripts/nlu_bench
    @SerializedName("embedding_threshold") val embeddingThreshold: Float = 0.85f,
    @SerializedName("embedding_margin") val embeddingMargin: Float = 0.03f,
    // Контекст между фразами: продолжение ("и руля") и отмена ("ой не надо")
    @SerializedName("continuation_ttl_sec") val continuationTtlSec: Int = 30,
    @SerializedName("undo_ttl_sec") val undoTtlSec: Int = 60
)


data class OfflineTtsConfig(@SerializedName("enabled") val enabled: Boolean = true,
                            // "voca" — голос в APK, "system" — системный Android
                            @SerializedName("engine") val engine: String = "voca",
                            // Голос voca: "male" или "female"
                            @SerializedName("voice") val voice: String = "male",
                            @SerializedName("rate") val rate: Float = 1.0f,
                            @SerializedName("pitch") val pitch: Float = 1.0f,
                            // Живость интонации voca: 0 — монотонно, 1 — обычно, до 3
                            @SerializedName("intonation") val intonation: Float = 1.0f,
                            // Как читать слово: "замок" → "зам+ок"
                            @SerializedName("pronunciation") val pronunciation: Map<String, String> = emptyMap(),
                            @SerializedName("sentence_pause_ms") val sentencePauseMs: Int = 300)

data class OnlineTtsConfig(@SerializedName("enabled") val enabled: Boolean = false,
                           @SerializedName("engine") val engine: String = "yandex",
                           @SerializedName("api_key") val apiKey: String = "")

/**
 * Конфигурация подтверждения
 */
data class ConfirmationConfig(@SerializedName("default_timeout_sec") val defaultTimeoutSec: Int = 5,
                              @SerializedName("require_confirmation") val requireConfirmation: Boolean = false)

/**
 * Фразы по умолчанию
 * ? Все фразы имеют значения по умолчанию (никогда не null)
 */
data class DefaultPhrases(@SerializedName("success") val success: String = "Выполнено",
                          @SerializedName("failure") val failure: String = "Произошла ошибка",
                          @SerializedName("not_understood") val notUnderstood: String = "Не понял",
                          @SerializedName("not_understood_retry") val notUnderstoodRetry: String = "Не понял, повторите",
                          @SerializedName("confirm_question") val confirmQuestion: String = "Вы уверены?",
                          // Паттерны подтверждения (массивы для гибкости)
                          @SerializedName("yes_patterns") val yesPatterns: List<String> = listOf("да", "ага", "угу"),
                          @SerializedName("no_patterns") val noPatterns: List<String> = listOf("нет", "отмена"),
                          @SerializedName("clarify") val clarify: String = "Уточните, что сделать?",
                          @SerializedName("unsupported") val unsupported: String = "Этого я пока не умею",
                          @SerializedName("undo") val undo: String = "Отменяю",
                          @SerializedName("undo_nothing") val undoNothing: String = "Нечего отменять",
                          @SerializedName("listening") val listening: String = "Слушаю",
                          // Кнопка сразу после команды: ассистент помнит её и ждёт продолжения
                          @SerializedName("listening_continue") val listeningContinue: String = "Да?",
                          @SerializedName("cancel") val cancel: String = "Отмена")

