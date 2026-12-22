package ru.voboost.voice.executor.handlers.config.actions

import android.util.Log
import ru.voboost.voice.config.ActionConfig
import ru.voboost.voice.executor.handlers.config.ActionContext
import ru.voboost.voice.executor.handlers.config.ConfigActionHandler.Companion.TAG
import ru.voboost.voice.executor.handlers.config.IActionHandler
import ru.voboost.voice.services.homeassistant.HomeAssistantClient

/**
 * Состояние сущности HA в параметр ответа {param} (по умолчанию "value").
 * value_map переводит состояние (open/closed/on/off/unavailable) в текст для фразы.
 */
class HaQueryAction(private val homeAssistant: HomeAssistantClient) : IActionHandler {

    override val type = "ha_query"

    override fun execute(action: ActionConfig, context: ActionContext): Boolean {
        val alias = action.entity ?: run {
            Log.e(TAG, "ha_query needs entity alias")
            return false
        }
        val state = homeAssistant.state(alias) ?: return false
        val param = action.param ?: "value"
        context.params[param] = action.valueMap?.get(state) ?: state
        Log.d(TAG, "ha_query $alias -> $state (param $param)")
        return true
    }
}
