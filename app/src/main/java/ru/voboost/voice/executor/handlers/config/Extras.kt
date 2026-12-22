package ru.voboost.voice.executor.handlers.config

import android.os.Bundle

internal fun Map<String, Any>.toBundle(): Bundle {
    val bundle = Bundle()
    for ((key, value) in this) {
        when (value) {
            is String -> bundle.putString(key, value)
            is Boolean -> bundle.putBoolean(key, value)
            // Gson парсит все числа как Double
            is Number -> if (value.toDouble() % 1.0 == 0.0) bundle.putInt(key, value.toInt())
                         else bundle.putDouble(key, value.toDouble())
        }
    }
    return bundle
}
