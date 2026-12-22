package ru.voboost.voice.executor.handlers.aidl.airconditioner

import android.util.Log
import ru.voboost.voice.audio.MultiChannelAudioSource
import ru.voboost.voice.executor.CommandData
import ru.voboost.voice.executor.handlers.CommandResult
import ru.voboost.voice.executor.handlers.ICommandHandler
import ru.voboost.voice.services.canbus.CanBusServiceManager

/**
 * Установить температуру кондиционера
 *
 * Учитывает зону говорящего из voiceParams:
 * - front_left > только левая сторона
 * - front_right > только правая сторона
 * - center / all_location / second_* > обе стороны
 *
 * config.json:
 *   id: "ac_set_temp", classify: 5, command: 3
 *   params: temperature
 */
class AirConditionerSetTempHandler(private val canBusManager: CanBusServiceManager) :
        ICommandHandler {

    companion object {
        private const val TAG = "AirConditionerCmd"
        private const val PARAM_NAME = "temp"
        private const val ZONE_NAME = "_zone"

        // Оптимизированный словарь (только базовые числительные)
        private val RUSSIAN_NUMBERS = mapOf("ноль" to 0,
                                            "один" to 1,
                                            "два" to 2,
                                            "три" to 3,
                                            "четыре" to 4,
                                            "пять" to 5,
                                            "шесть" to 6,
                                            "семь" to 7,
                                            "восемь" to 8,
                                            "девять" to 9,
                                            "десять" to 10,
                                            "одиннадцать" to 11,
                                            "одинадцать" to 11, // Vosk может выдать оба варианта
                                            "двенадцать" to 12,
                                            "тринадцать" to 13,
                                            "четырнадцать" to 14,
                                            "пятнадцать" to 15,
                                            "шестнадцать" to 16,
                                            "семнадцать" to 17,
                                            "восемнадцать" to 18,
                                            "девятнадцать" to 19,
                                            "двадцать" to 20,
                                            "тридцать" to 30)
    }

    override fun execute(commandData: CommandData): CommandResult {
        if (!canBusManager.isConnected()) {
            Log.w(TAG, "Not connected to CanBusService")
            return ICommandHandler.NEGATIVE_RESULT
        }
        val zone = commandData.zone ?: MultiChannelAudioSource.ZONE_FRONT_LEFT
        val temperature = parseTemperature(commandData.phrase)
        if (temperature == null ||
            temperature < CanBusServiceManager.TEMP_MIN ||
            temperature > CanBusServiceManager.TEMP_MAX) {
            Log.w(TAG, "Temperature out of range or not found: '${commandData.phrase}' -> $temperature")
            return ICommandHandler.NEGATIVE_RESULT
        }
        Log.d(TAG, "Set temperature: $temperature°C (zone=$zone)")

        val result = canBusManager.setTemperatureByZone(zone, temperature)
        val params = mapOf(PARAM_NAME to formatTemperature(temperature), ZONE_NAME to zone)
        return CommandResult(result, params)
    }

    /**
     * Распознать температуру из текста: "22", "22.5", "двадцать два", "двадцать два с половиной".
     * Округляется до шага 0.5
     */
    private fun parseTemperature(phrase: String): Float? {
        val text = phrase.lowercase().trim()
        Regex("(\\d+)(?:[.,](\\d))?").find(text)?.let { match ->
            val whole = match.groupValues[1].toFloat()
            val fraction = match.groupValues[2].toFloatOrNull()?.div(10f) ?: 0f
            return roundToHalf(whole + fraction)
        }

        var sum = 0
        for (word in text.split(Regex("\\s+"))) {
            RUSSIAN_NUMBERS[word]?.let { sum += it }
        }
        if (sum == 0) return null
        val half = if (text.contains("половин")) 0.5f else 0f
        return sum + half
    }

    private fun roundToHalf(value: Float): Float = Math.round(value * 2) / 2f

    /** 22.0 -> "22", 22.5 -> "22 с половиной" (для TTS) */
    private fun formatTemperature(value: Float): String {
        val whole = value.toInt()
        return if (value - whole >= 0.5f) "$whole с половиной" else "$whole"
    }
}
