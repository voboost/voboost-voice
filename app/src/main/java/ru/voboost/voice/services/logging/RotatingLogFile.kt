package ru.voboost.voice.services.logging

import android.util.Log
import ru.voboost.voice.config.ExternalStoragePaths
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Текстовый лог с ротацией в /storage/emulated/0/Android/data/ru.voboost.voice/files/<dirName>/:
 * файлы <prefix><время>.log до maxFileBytes, хранятся последние maxFiles.
 * Каждая строка — "ЧЧ:ММ:СС.мс<TAB>текст", сразу сбрасывается на диск (логи снимаются без остановки записи).
 * Запись — в своём потоке; файл, writer и счётчик размера — только в нём.
 */
class RotatingLogFile(private val dirName: String,
                      private val prefix: String,
                      private val maxFileBytes: Long,
                      private val maxFiles: Int,
                      private val tag: String) {

    companion object {
        private const val FILE_SUFFIX = ".log"
    }

    private val executor = Executors.newSingleThreadExecutor()
    @Volatile private var opened = false
    private var writer: BufferedWriter? = null
    private var fileBytes = 0L
    private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    private val logDir: File get() = File(ExternalStoragePaths.baseDir, dirName)

    val isOpen: Boolean get() = opened

    /** Начать новый файл */
    fun open() {
        opened = true
        executor.execute { openNewFile() }
    }

    fun close() {
        opened = false
        executor.execute { closeFile() }
    }

    fun write(line: String) {
        if (!opened) return
        val time = System.currentTimeMillis()
        executor.execute {
            val w = writer ?: return@execute
            val stamped = "${timeFormat.format(Date(time))}\t$line\n"
            runCatching {
                w.write(stamped)
                w.flush()
                fileBytes += stamped.toByteArray().size
                if (fileBytes >= maxFileBytes) openNewFile()
            }.onFailure { Log.e(tag, "Write error", it) }
        }
    }

    // --- Только поток executor ---

    private fun openNewFile() {
        closeFile()
        if (!opened) return
        val dir = logDir.apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        val file = File(dir, "$prefix$stamp$FILE_SUFFIX")
        writer = runCatching { BufferedWriter(FileWriter(file)) }
            .onFailure { Log.e(tag, "Open error: ${file.absolutePath}", it) }
            .getOrNull()
        fileBytes = 0
        deleteOldFiles()
        Log.i(tag, "Recording to ${file.absolutePath}")
    }

    private fun closeFile() {
        val w = writer ?: return
        writer = null
        runCatching { w.flush(); w.close() }
    }

    // Имена <prefix><время>.log сортируются по времени: оставляем последние maxFiles
    private fun deleteOldFiles() {
        val files = logDir.listFiles { f -> f.name.startsWith(prefix) && f.name.endsWith(FILE_SUFFIX) } ?: return
        files.sortedBy { it.name }.dropLast(maxFiles).forEach { f ->
            if (f.delete()) Log.i(tag, "Deleted old log ${f.name}")
        }
    }
}
