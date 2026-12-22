package ru.voboost.voice

import android.app.Activity
import android.os.Bundle

/**
 * Обработчик ACTION_ASSIST — нужен только чтобы пакет подходил под роль android.app.role.ASSISTANT.
 *
 * Держатель роли ASSISTANT (при наличии CAPTURE_AUDIO_HOTWORD) — assistant uid для AudioPolicyService:
 * только ему не глушится (silenced) запись с источника HOTWORD в фоне. Роль выдаётся при установке:
 * cmd role add-role-holder android.app.role.ASSISTANT ru.voboost.voice
 */
class AssistActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        finish()
    }
}
