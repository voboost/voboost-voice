package ru.voboost.voice.executor.handlers.config

import android.util.Log
import ru.voboost.voice.config.ActionConfig
import ru.voboost.voice.config.ActionRequires
import ru.voboost.voice.services.canbus.CanBusServiceManager
import ru.voboost.voice.services.homeassistant.HomeAssistantClient

class ActionRestrictions(private val canBusManager: CanBusServiceManager,
                         private val homeAssistant: HomeAssistantClient) {

    /** Сначала состояние машины (requires), затем место говорящего (allowed_zones); причина отказа — в params */
    fun check(action: ActionConfig, zone: String, params: MutableMap<String, String>): Boolean {
        action.requires?.let { requires ->
            val (failed, phrase) = failedRequirement(requires) ?: return@let
            Log.w(ConfigActionHandler.TAG, "Requirement not met: $failed")
            params[ConfigActionHandler.PARAM_REASON] = ConfigActionHandler.REASON_REQUIRES_DENIED
            phrase?.let { params[ConfigActionHandler.PARAM_DENIED_PHRASE] = it }
            return false
        }
        if (action.allowedZones != null && zone !in action.allowedZones) {
            Log.w(ConfigActionHandler.TAG, "Zone '$zone' is not allowed (allowed=${action.allowedZones})")
            params[ConfigActionHandler.PARAM_REASON] = ConfigActionHandler.REASON_ZONE_DENIED
            return false
        }
        return true
    }

    /**
     * Первое невыполненное условие: (описание для лога, фраза отказа) или null, если все выполнены.
     * Нет данных — не выполнено.
     */
    private fun failedRequirement(requires: ActionRequires): Pair<String, String?>? {
        requires.gear?.let { allowed ->
            val gear = canBusManager.getGearStatus()
            if (gear == null || gear.name !in allowed) return "gear=$gear, allowed=$allowed" to requires.phrase
        }
        requires.maxSpeed?.let { max ->
            val speed = canBusManager.getVehicleSpeed()
            if (speed > max) return "speed=$speed > $max" to requires.phrase
        }
        requires.states?.forEach { (name, allowed) ->
            val state = vehicleStateOrNull(name) ?: return "unknown state $name" to requires.phrase
            val value = canBusManager.getVehicleState(state)
            if (value !in allowed) return "$name=$value, allowed=$allowed" to requires.phrase
        }
        requires.minStates?.forEach { (name, min) ->
            val phrase = requires.minStatesPhrase ?: requires.phrase
            val state = vehicleStateOrNull(name) ?: return "unknown state $name" to phrase
            val value = canBusManager.getVehicleState(state)
            if (value < min) return "$name=$value < $min" to phrase
        }
        requires.haStates?.forEach { (alias, allowed) ->
            // Нет связи с HA/неизвестный алиас — условие не выполнено (fail-safe)
            val state = homeAssistant.state(alias)
            if (state == null || state !in allowed) return "ha.$alias=$state, allowed=$allowed" to requires.phrase
        }
        return null
    }
}
