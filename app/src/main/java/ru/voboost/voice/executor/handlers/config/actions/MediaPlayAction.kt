package ru.voboost.voice.executor.handlers.config.actions

import android.util.Log
import ru.voboost.voice.config.ActionConfig
import ru.voboost.voice.executor.handlers.config.ActionContext
import ru.voboost.voice.executor.handlers.config.ConfigActionHandler.Companion.TAG
import ru.voboost.voice.executor.handlers.config.IActionHandler
import ru.voboost.voice.executor.handlers.config.MediaPlayback

class MediaPlayAction(private val mediaPlayback: MediaPlayback) : IActionHandler {

    override val type = "media_play"

    override fun execute(action: ActionConfig, context: ActionContext): Boolean {
        val pkg = action.packageName
        val service = action.mediaService
        if (pkg == null || service == null) {
            Log.e(TAG, "media_play needs package and media_service")
            return false
        }
        return mediaPlayback.play(pkg, service)
    }
}
