package ru.voboost.voice.config

import android.os.Environment
import java.io.File

/**
 * Пути к внешнему хранилищу: конфигурация, журналы
 *
 * Используем стандартный Android путь:
 * /storage/emulated/0/Android/data/ru.voboost.voice/files/
 *
 * Структура:
 * /storage/emulated/0/Android/data/ru.voboost.voice/files/
 * ├── config.json          # необязательный, поверх встроенного
 * └── homeassistant.json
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
    
    // Файл конфигурации
    val configFile: File
        get() = File(baseDir, "config.json")
}
