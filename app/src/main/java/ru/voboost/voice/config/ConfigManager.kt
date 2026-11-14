package ru.voboost.voice.config

import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonParser

/**
 * Менеджер конфигурации
 * Загружает и кэширует конфигурацию из:
 * /storage/emulated/0/Android/data/ru.voboost.voice/files/config.json (внешнее хранилище)
 * Если не найден — создаёт конфигурацию по умолчанию.
 *
 * Данные на внешнем хранилище не удаляются при перезагрузке или очистке данных приложения.
 */
class ConfigManager private constructor(private val context: Context) {
    private var config: AppConfig? = null
    private val gson = Gson()

    companion object {
        const val TAG = "ConfigManager"
        private const val ASSET_CONFIG = "config.json"
        private const val SCENARIOS_FILE = "scenarios.json"

        @SuppressLint("StaticFieldLeak")
        @Volatile
        private var instance: ConfigManager? = null

        fun getInstance(context: Context): ConfigManager {
            return instance ?: synchronized(this) {
                instance ?: ConfigManager(context.applicationContext).also {
                    instance = it
                }
            }
        }
    }

    /**
     * Загрузить конфигурацию.
     * База — config.json из APK (assets); внешний файл
     * /storage/emulated/0/Android/data/ru.voboost.voice/files/config.json — частичный override
     * (глубокий мерж поверх базы). Если assets недоступен — конфигурация по умолчанию.
     */
    fun loadConfig(): AppConfig {
        config?.let { return it }

        val loadedConfig = loadMergedConfig()
        if (loadedConfig != null) {
            // Сценарии первыми: при совпадении точных шаблонов побеждает первая команда, фраза сценария важнее
            val withScenarios = loadedConfig.copy(commands = loadScenarios(loadedConfig.commands) + loadedConfig.commands)
            config = withScenarios
            return withScenarios
        }
        return createDefaultConfig()
    }

    /**
     * Сценарии из scenarios.json (карта -> APK) как команды. Пропускаются: выключенные, с id существующей
     * команды; шаги со ссылкой на неизвестную команду — только предупреждение в лог.
     */
    private fun loadScenarios(commands: List<CommandConfig>): List<CommandConfig> {
        val file = try {
            gson.fromJson(readResource(SCENARIOS_FILE), ScenariosFile::class.java)
        }
        catch (e: Exception) {
            Log.w(TAG, "No scenarios loaded: ${e.message}")
            return emptyList()
        }
        val ids = commands.map { it.id }.toSet()
        val result = file.scenarios.filter { it.enabled }.mapNotNull { scenario ->
            if (scenario.id.isBlank() || scenario.id in ids) {
                Log.e(TAG, "Scenario skipped: id '${scenario.id}' is empty or used by a command")
                return@mapNotNull null
            }
            scenario.steps.mapNotNull { it.command }.filter { it !in ids }.forEach {
                Log.w(TAG, "Scenario '${scenario.id}': unknown command '$it'")
            }
            scenario.toCommand()
        }
        Log.i(TAG, "Scenarios loaded: ${result.map { it.id }}")
        return result
    }

    /**
     * Вшитый конфиг (assets) как база + частичный override с внешнего хранилища (глубокий мерж).
     * Внешний файл может содержать только часть полей — остальное берётся из билда.
     */
    private fun loadMergedConfig(): AppConfig? {
        val baseJson = try {
            val text = context.assets.open(ASSET_CONFIG).bufferedReader().use { it.readText() }
            JsonParser.parseString(text).asJsonObject
        }
        catch (e: Exception) {
            Log.e(TAG, "Failed to load config from assets", e)
            return null
        }

        val configFile = ExternalStoragePaths.configFile
        val mergedJson = if (configFile.exists()) {
            try {
                val override = JsonParser.parseString(configFile.readText()).asJsonObject
                Log.i(TAG, "Merging external config override: ${configFile.absolutePath}")
                ConfigMerge.merge(baseJson, override)
            }
            catch (e: Exception) {
                Log.e(TAG, "Failed to parse external config, using assets only", e)
                baseJson
            }
        }
        else {
            baseJson
        }

        return try {
            gson.fromJson(mergedJson, AppConfig::class.java).also {
                Log.i(TAG, "Config loaded (assets + override), version: ${it.version}")
            }
        }
        catch (e: Exception) {
            Log.e(TAG, "Failed to deserialize merged config", e)
            null
        }
    }

    /**
     * Текстовый ресурс: файл на карте (переопределение) или из APK.
     * Например lexicon.json: /storage/emulated/0/Android/data/ru.voboost.voice/files/lexicon.json -> assets/lexicon.json
     */
    fun readResource(name: String): String {
        val external = java.io.File(ExternalStoragePaths.baseDir, name)
        if (external.exists()) {
            Log.i(TAG, "Using external $name: ${external.absolutePath}")
            return external.readText()
        }
        return context.assets.open(name).bufferedReader().use { it.readText() }
    }

    fun openAsset(name: String): java.io.InputStream = context.assets.open(name)

    /**
     * Создать конфигурацию по умолчанию (если config.json не найден)
     */
    private fun createDefaultConfig(): AppConfig {
        Log.w(TAG, "Using default configuration")
        return AppConfig(version = "1.0",
                         language = "ru-RU",
                         activation = ActivationConfig(
                             keyword = "привет машина",
                             alternativeKeywords = listOf("окей вобуст", "привет вобуст"),
                             buttonKeycode = 16,
                         ),
                         speech = SpeechConfig(offline = OfflineSpeechConfig(enabled = true,
                                                                             engine = "vosk"),
                                               online = OnlineSpeechConfig(enabled = false,
                                                                           engine = "yandex",
                                                                           apiKey = "",
                                                                           folderId = "")),
                         tts = TtsConfig(offline = OfflineTtsConfig(enabled = true,
                                                                    engine = "system",
                                                                    voice = "",
                                                                    rate = 1.0f,
                                                                    pitch = 1.0f),
                                         online = OnlineTtsConfig(enabled = false,
                                                                  engine = "yandex",
                                                                  apiKey = "")),
                         confirmation = ConfirmationConfig(),
                         phrases = DefaultPhrases(listening = "Слушаю вас",
                                                  success = "Выполнено",
                                                  failure = "Произошла ошибка",
                                                  notUnderstood = "Не понял команду",
                                                  confirmQuestion = "Вы уверены?",
                                                  yesPatterns = listOf("да", "ага", "угу"),
                                                  noPatterns = listOf("нет", "отмена")),
                         commands = emptyList())
    }

    /**
     * Получить конфигурацию (кэшированную)
     */
    fun getConfig(): AppConfig {
        return config ?: loadConfig()
    }

    /**
     * Получить команду по ID
     */
    fun getCommandById(id: String): CommandConfig? {
        return getConfig().commands.find { it.id == id }
    }

    /**
     * Получить список антонимов из конфига
     * @return Map<word, opposite>
     */
    fun getAntonyms(): Map<String, String> {
        val config = getConfig()
        return config.nlu.antonyms.associate { it.word to it.opposite }
    }

    /**
     * Проверить, является ли текст кодовой фразой
     */
    fun isActivationKeyword(text: String): Boolean {
        try {
            val config = getConfig()
            val normalizedText = text.lowercase().trim()

            // Проверка основной фразы
            if (normalizedText == config.activation.keyword.lowercase()) {
                return true
            }

            // Проверка альтернативных фраз
            return config.activation.alternativeKeywords.any {
                normalizedText == it.lowercase()
            }
        }
        catch (e: Exception) {
            Log.e(TAG, "Error checking activation keyword", e)
            return false
        }
    }

    /**
     * Получить фразу по умолчанию
     * ВСЕГДА возвращает строку (никогда null)
     */
    fun getDefaultPhrase(type: PhraseType): String {
        return try {
            val config = getConfig()
            val phrases = config.phrases

            when (type) {
                PhraseType.SUCCESS -> phrases.success.takeUnless { it.isNullOrEmpty() }
                    ?: "Выполнено"
                PhraseType.FAILURE -> phrases.failure.takeUnless { it.isNullOrEmpty() }
                    ?: "Произошла ошибка"
                PhraseType.NOT_UNDERSTOOD -> phrases.notUnderstood.takeUnless { it.isNullOrEmpty() }
                    ?: "Не понял"
                PhraseType.NOT_UNDERSTOOD_RETRY -> phrases.notUnderstoodRetry.takeUnless { it.isNullOrEmpty() }
                    ?: "Не понял, повторите"
                PhraseType.CONFIRM_QUESTION -> phrases.confirmQuestion.takeUnless { it.isNullOrEmpty() }
                    ?: "Вы уверены?"
                PhraseType.LISTENING -> phrases.listening.takeUnless { it.isNullOrEmpty() }
                    ?: "Слушаю"
                PhraseType.CANCEL -> phrases.cancel.takeUnless { it.isNullOrEmpty() } ?: "Отмена"
                PhraseType.CLARIFY -> phrases.clarify.takeUnless { it.isNullOrEmpty() } ?: "Уточните, что сделать?"
                PhraseType.UNSUPPORTED -> phrases.unsupported.takeUnless { it.isNullOrEmpty() }
                    ?: "Этого я пока не умею"
            }
        }
        catch (e: Exception) {
            Log.e(TAG,
                  "Error getting default phrase for $type",
                  e) // Возвращаем значение по умолчанию при любой ошибке
            when (type) {
                PhraseType.SUCCESS -> "Выполнено"
                PhraseType.FAILURE -> "Произошла ошибка"
                PhraseType.NOT_UNDERSTOOD -> "Не понял"
                PhraseType.NOT_UNDERSTOOD_RETRY -> "Не понял, повторите команду"
                PhraseType.CONFIRM_QUESTION -> "Вы уверены?"
                PhraseType.LISTENING -> "Слушаю"
                PhraseType.CANCEL -> "Отмена"
                PhraseType.CLARIFY -> "Уточните, что сделать?"
                PhraseType.UNSUPPORTED -> "Этого я пока не умею"
            }
        }
    }

    /**
     * Получить паттерны для подтверждения "Да" (из конфига или дефолтные)
     */
    fun getYesPatterns(): List<String> {
        return try {
            val config = getConfig()
            if (config.phrases.yesPatterns.isNotEmpty()) {
                config.phrases.yesPatterns
            } else {
                listOf("да", "ага", "угу")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error getting yes patterns", e)
            listOf("да", "ага", "угу")
        }
    }

    /**
     * Получить паттерны для подтверждения "Нет" (из конфига или дефолтные)
     */
    fun getNoPatterns(): List<String> {
        return try {
            val config = getConfig()
            if (config.phrases.noPatterns.isNotEmpty()) {
                config.phrases.noPatterns
            } else {
                listOf("нет", "отмена")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error getting no patterns", e)
            listOf("нет", "отмена")
        }
    }

    enum class PhraseType {
        SUCCESS,
        FAILURE,
        NOT_UNDERSTOOD,
        NOT_UNDERSTOOD_RETRY,
        CONFIRM_QUESTION,
        LISTENING,
        CANCEL,
        CLARIFY,
        UNSUPPORTED
    }
}


