package ru.voboost.voice.executor

import ru.voboost.voice.config.CommandConfig

/**
 * Распознанная команда
 */
data class CommandData(val data: CommandConfig,
                       val phrase: String,
                       val contextCmd: List<String> = emptyList(),
                       val zone: String? = null,
                       // Команды одной фразы (для отмены всей фразы целиком)
                       val batchId: Long = 0,
                       // Параметры из фразы: "level" — уровень 1..3 ("подогрев на максимум")
                       val params: Map<String, String> = emptyMap())


