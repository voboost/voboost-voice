package ru.voboost.voice

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * Прием широковещательных команд активации
 */
class VoiceCommandReceiver : BroadcastReceiver() {

    companion object {
        const val TAG = "VoiceCommandReceiver"
    }

    override fun onReceive(context: Context, intent: Intent) {
        Log.d(TAG, "onReceive: ${intent.action}")
        when (intent.action) {
            "ru.voboost.voice.ACTIVATE" -> {
                Log.i(TAG, "Activation request received") // Запускаем сервис если еще не запущен
                val serviceIntent = Intent(context, VoboostVoiceService::class.java)
                try {
                    context.startForegroundService(serviceIntent)
                    Log.i(TAG, "Service started")
                }
                catch (e: Exception) {
                    Log.e(TAG, "Failed to start service", e)
                }
            }
            "ru.voboost.voice.SPEAK" -> {
                val text = intent.getStringExtra(VoboostVoiceService.EXTRA_SPEAK_TEXT)
                if (text.isNullOrBlank()) {
                    Log.w(TAG, "Speak request without text")
                    return
                }
                val serviceIntent = Intent(context, VoboostVoiceService::class.java).apply {
                    action = VoboostVoiceService.ACTION_SPEAK
                    putExtra(VoboostVoiceService.EXTRA_SPEAK_TEXT, text)
                    putExtra(VoboostVoiceService.EXTRA_SPEAK_PRIORITY,
                             intent.getIntExtra(VoboostVoiceService.EXTRA_SPEAK_PRIORITY, 3))
                }
                try {
                    context.startForegroundService(serviceIntent)
                }
                catch (e: Exception) {
                    Log.e(TAG, "Failed to start service for speak", e)
                }
            }
        }
    }
}


