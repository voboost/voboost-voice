package ru.voboost.voice.executor.handlers.config.actions

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import ru.voboost.voice.config.ActionConfig
import ru.voboost.voice.executor.handlers.config.ActionContext
import ru.voboost.voice.executor.handlers.config.ConfigActionHandler.Companion.TAG
import ru.voboost.voice.executor.handlers.config.IActionHandler
import ru.voboost.voice.executor.handlers.config.toBundle

class IntentAction(private val androidContext: Context) : IActionHandler {

    override val type = "intent"

    /** Параметры фразы — для {param} в data; они же уходят в ответ: "Ищу {place}" */
    override fun execute(action: ActionConfig, context: ActionContext): Boolean {
        val intent = Intent(action.intentAction ?: return false)
        action.packageName?.let { intent.setPackage(it) }
        action.data?.let { template ->
            val uri = fillTemplate(template, context.phraseParams) ?: return false
            intent.data = Uri.parse(uri)
            context.params.putAll(context.phraseParams)
        }
        action.extras?.let { intent.putExtras(it.toBundle()) }
        when (action.component ?: "service") {
            "service" -> androidContext.startService(intent)
            "activity" -> androidContext.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "broadcast" -> androidContext.sendBroadcast(intent)
            else -> return false
        }
        Log.d(TAG, "Intent sent: ${action.intentAction} ${intent.data ?: ""} (${action.component})")
        return true
    }

    /** "yandexmaps://maps.yandex.ru/?text={place}" -> подстановка в URL-кодировке; нет параметра — null */
    private fun fillTemplate(template: String, phraseParams: Map<String, String>): String? {
        var missing: String? = null
        val result = Regex("\\{([a-z_]+)\\}").replace(template) { m ->
            val value = phraseParams[m.groupValues[1]]
            if (value == null) missing = m.groupValues[1]
            Uri.encode(value ?: "")
        }
        if (missing != null) {
            Log.e(TAG, "Intent data needs parameter {$missing}: $template")
            return null
        }
        return result
    }
}
