package ru.voboost.voice.executor.handlers.config.actions

import ru.voboost.voice.config.ActionConfig
import ru.voboost.voice.executor.handlers.config.ActionContext
import ru.voboost.voice.executor.handlers.config.IActionHandler
import ru.voboost.voice.services.canbus.CanBusServiceManager

class BundleAction(private val canBusManager: CanBusServiceManager) : IActionHandler {

    override val type = "bundle"

    override fun execute(action: ActionConfig, context: ActionContext): Boolean =
        canBusManager.setBundleState(action.air ?: emptyMap(), action.vehicle ?: emptyMap())
}
