package ru.voboost.voice.executor.handlers.config.actions

import android.os.Bundle
import android.util.Log
import com.qinggan.bus.QGBusEvent
import ru.voboost.voice.config.ActionConfig
import ru.voboost.voice.executor.handlers.config.ActionContext
import ru.voboost.voice.executor.handlers.config.ConfigActionHandler.Companion.TAG
import ru.voboost.voice.executor.handlers.config.IActionHandler
import ru.voboost.voice.executor.handlers.config.toBundle
import ru.voboost.voice.services.qgbus.QGBusServiceManager

class QgbusAction(private val sourcePackage: String,
                  private val qgbusManager: QGBusServiceManager) : IActionHandler {

    override val type = "qgbus"

    override fun execute(action: ActionConfig, context: ActionContext): Boolean {
        val eventType = action.eventType ?: return false.also { Log.e(TAG, "qgbus action without event_type") }
        val event = QGBusEvent().apply {
            mEventType = eventType
            mSource = sourcePackage
            mDestination = action.destination
            mData = action.extras?.toBundle() ?: Bundle()
        }
        val sent = qgbusManager.isConnected()
        if (sent) qgbusManager.publish(event)
        Log.i(TAG, "QGBus $eventType -> ${action.destination}: ${if (sent) "sent" else "bus not connected"}")
        return sent
    }
}
