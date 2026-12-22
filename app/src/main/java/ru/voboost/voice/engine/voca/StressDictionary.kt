package ru.voboost.voice.engine.voca

import java.io.InputStream
import java.nio.charset.Charset
import java.util.zip.GZIPInputStream

/**
 * Словарь ударений: 400 тысяч строк, отсортированных по слову без ударения.
 * Хранится одним массивом байт с двоичным поиском — таблица строк заняла бы десятки мегабайт.
 */
internal class StressDictionary(stream: InputStream) {

    private val data = GZIPInputStream(stream).use { it.readBytes() }

    fun readings(key: String): List<String> {
        val target = key.toByteArray(CP1251)
        var low = 0
        var high = data.size
        while (low < high) {
            var start = (low + high) / 2
            while (start > low && data[start - 1] != NEW_LINE) start--
            var end = start
            while (data[end] != NEW_LINE) end++
            val order = compare(start, target)
            when {
                order == 0 -> return String(data, start, end - start, CP1251).split(' ')
                order < 0 -> low = end + 1
                else -> high = start
            }
        }
        return emptyList()
    }

    private fun compare(start: Int, target: ByteArray): Int {
        var position = start
        for (expected in target) {
            if (data[position] == PLUS) position++
            val actual = if (data[position] == YO) YE else data[position]
            if (actual == NEW_LINE || actual == SPACE) return -1
            val difference = (actual.toInt() and 0xFF) - (expected.toInt() and 0xFF)
            if (difference != 0) return difference
            position++
        }
        return if (data[position] == NEW_LINE || data[position] == SPACE) 0 else 1
    }

    private companion object {
        val CP1251: Charset = Charset.forName("windows-1251")
        val YO = "ё".toByteArray(CP1251)[0]
        val YE = "е".toByteArray(CP1251)[0]
        const val NEW_LINE = '\n'.code.toByte()
        const val SPACE = ' '.code.toByte()
        const val PLUS = '+'.code.toByte()
    }
}
