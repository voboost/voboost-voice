package ru.voboost.voice.config

import com.google.gson.JsonObject

/**
 * Глубокий мерж конфигов: вшитый (assets) — база, внешний файл — частичный override.
 * Чистый Kotlin (без Android) — JVM-тест.
 *
 * Правила:
 * - вложенные объекты мержатся рекурсивно;
 * - массивы и примитивы из override заменяют базовые целиком;
 * - null в override пропускается (базовое значение сохраняется).
 */
object ConfigMerge {

    fun merge(base: JsonObject, override: JsonObject): JsonObject {
        val result = base.deepCopy()
        for ((key, value) in override.entrySet()) {
            if (value.isJsonNull) continue
            val baseValue = result.get(key)
            if (baseValue is JsonObject && value is JsonObject) {
                result.add(key, merge(baseValue, value))
            }
            else {
                result.add(key, value)
            }
        }
        return result
    }
}
