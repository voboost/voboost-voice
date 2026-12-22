package ru.voboost.voice.engine.vosk

import android.content.Context
import android.os.SystemClock
import android.util.Log
import org.vosk.Model
import java.io.File

/** Модель лежит в APK, но Vosk читает её с диска, поэтому при первом запуске она распаковывается */
class VoskModelLoader(private val context: Context) {

    companion object {
        const val TAG = "VoskModelLoader"
        private const val MODEL = "vosk-model-small-ru-0.22"
    }

    fun loadModel(): Model {
        val modelDir = File(context.filesDir, MODEL)
        if (!modelDir.exists()) unpack(modelDir)
        return Model(modelDir.absolutePath)
    }

    private fun unpack(modelDir: File) {
        val started = SystemClock.elapsedRealtime()
        val unfinished = File(context.filesDir, "$MODEL.tmp")
        unfinished.deleteRecursively()
        copy(MODEL, unfinished)
        check(unfinished.renameTo(modelDir)) { "Cannot move Vosk model to $modelDir" }
        Log.i(TAG, "Model unpacked in ${SystemClock.elapsedRealtime() - started} ms")
    }

    private fun copy(asset: String, target: File) {
        val children = context.assets.list(asset).orEmpty()
        if (children.isEmpty()) {
            context.assets.open(asset).use { input -> target.outputStream().use(input::copyTo) }
            return
        }
        target.mkdirs()
        for (child in children) copy("$asset/$child", File(target, child))
    }
}
