package ru.voboost.voice.executor.handlers.config.actions

import ru.voboost.voice.config.ActionConfig
import ru.voboost.voice.executor.handlers.config.ActionContext
import ru.voboost.voice.executor.handlers.config.IActionHandler
import ru.voboost.voice.executor.handlers.config.MediaPlayback

class MediaKeyAction(private val mediaPlayback: MediaPlayback) : IActionHandler {

    override val type = "media_key"

    override fun execute(action: ActionConfig, context: ActionContext): Boolean = mediaPlayback.sendKey(action.key)
}
