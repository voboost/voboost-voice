package ru.voboost.voice.config

import android.os.Environment
import java.io.File

/**
 * Пути к внешнему хранилищу для моделей и конфигурации
 *
 * Используем стандартный Android путь:
 * /storage/emulated/0/Android/data/ru.voboost.voice/files/
 *
 * Структура:
 * /storage/emulated/0/Android/data/ru.voboost.voice/files/
 * ├── config.json
 * └── models/
 *     ├── vosk/
 *     │   └── vosk-model-small-ru-0.22/
 *     ├── sherpa/
 *         ├── <голос>/            # Голос из config.json (tts.offline.model), например vits-piper-ru_RU-dmitri-medium
 *         └── tts-ru-model/       # Sherpa TTS модель (запасная)

 */
object ExternalStoragePaths {
    
    // Имя пакета приложения
    private const val PACKAGE_NAME = "ru.voboost.voice"
    
    // Базовая директория на внешнем хранилище (стандартный Android путь)
    // /storage/emulated/0/Android/data/ru.voboost.voice/files/
    val baseDir: File
        get() {
            val externalStorage = Environment.getExternalStorageDirectory()
            return File(externalStorage, "Android/data/$PACKAGE_NAME/files")
        }
    
    // Директория моделей
    val modelsDir: File
        get() = File(baseDir, "models")
    
    // Vosk модель
    val voskModelDir: File
        get() = File(modelsDir, "vosk/vosk-model-small-ru-0.22")
    
    // Sherpa TTS модель
    val sherpaTtsModelDir: File
        get() = File(modelsDir, "sherpa/tts-ru-model")

    // Папка голосов: голос выбирается в config.json (tts.offline.model)
    val sherpaDir: File
        get() = File(modelsDir, "sherpa")
    
    // Файл конфигурации
    val configFile: File
        get() = File(baseDir, "config.json")

    /**
     * Проверить существование всех необходимых файлов
     */
    fun checkAllPaths(): Map<String, Boolean> {
        return mapOf(
            "baseDir" to baseDir.exists(),
            "config.json" to configFile.exists(),
            "vosk-model" to voskModelDir.exists(),
            "sherpa-tts" to sherpaTtsModelDir.exists()
        )
    }
    
    /**
     * Создать все необходимые директории
     */
    fun createDirectories(): Boolean {
        return try {
            baseDir.mkdirs()
            modelsDir.mkdirs()
            File(modelsDir, "vosk").mkdirs()
            File(modelsDir, "sherpa").mkdirs()
            true
        } catch (e: Exception) {
            android.util.Log.e("ExternalStoragePaths", "Failed to create directories", e)
            false
        }
    }
}


