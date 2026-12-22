package ru.voboost.voice.executor.handlers.config.actions

import android.util.Log
import ru.voboost.voice.config.ActionConfig
import ru.voboost.voice.executor.handlers.config.ActionContext
import ru.voboost.voice.executor.handlers.config.ConfigActionHandler.Companion.TAG
import ru.voboost.voice.executor.handlers.config.IActionHandler
import ru.voboost.voice.services.homeassistant.HomeAssistantClient

class HaServiceAction(private val homeAssistant: HomeAssistantClient) : IActionHandler {

    override val type = "ha_service"

    override fun execute(action: ActionConfig, context: ActionContext): Boolean {
        val alias = action.entity ?: run {
            Log.e(TAG, "ha_service needs entity alias")
            return false
        }
        val service = action.service ?: run {
            Log.e(TAG, "ha_service needs service")
            return false
        }
        return homeAssistant.callService(alias, action.domain, service)
    }
}
