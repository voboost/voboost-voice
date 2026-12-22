package ru.voboost.voice.executor.handlers.config.actions

import android.content.Context
import android.content.Intent
import android.util.Log
import ru.voboost.voice.config.ActionConfig
import ru.voboost.voice.executor.handlers.config.ActionContext
import ru.voboost.voice.executor.handlers.config.ConfigActionHandler.Companion.TAG
import ru.voboost.voice.executor.handlers.config.IActionHandler

/** Запуск приложения из "package" через его launcher-activity (как с иконки) */
class LaunchAppAction(private val androidContext: Context) : IActionHandler {

    override val type = "launch_app"

    override fun execute(action: ActionConfig, context: ActionContext): Boolean {
        val pkg = action.packageName ?: run {
            Log.e(TAG, "launch_app needs package")
            return false
        }
        val intent = androidContext.packageManager.getLaunchIntentForPackage(pkg) ?: run {
            Log.e(TAG, "launch_app: no launcher activity for $pkg")
            return false
        }
        androidContext.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        Log.d(TAG, "App launched: $pkg")
        return true
    }
}
