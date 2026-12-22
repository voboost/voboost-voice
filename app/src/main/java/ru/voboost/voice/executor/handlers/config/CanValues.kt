package ru.voboost.voice.executor.handlers.config

import android.util.Log
import com.qinggan.canbus.AirCondition
import com.qinggan.canbus.AirConditionState
import com.qinggan.canbus.LightStatus
import com.qinggan.canbus.VehicleState
import ru.voboost.voice.config.ActionConfig
import ru.voboost.voice.services.canbus.CanBusServiceManager

/** Значения AirCondition, доступные в config.json по имени (поле "status") */
internal val AIR_CONDITION_READERS: Map<String, (AirCondition) -> Int> = mapOf(
    "getAcAirCleanerMode" to { it.acAirCleanerMode },
    "getAirCirculationMode" to { it.airCirculationMode },
    "getAirDUALStatus" to { it.airDUALStatus },
    "getAirFrontWindowDefogger" to { it.airFrontWindowDefogger },
    "getAirMode" to { it.airMode },
    "getAirTempInCar" to { it.airTempInCar },
    "getAirTempOutCar" to { it.airTempOutCar },
    "getAirWindSpeed" to { it.airWindSpeed })

/** Значения LightStatus, доступные в config.json по имени (status_source = "light_status") */
internal val LIGHT_STATUS_READERS: Map<String, (LightStatus) -> Int> = mapOf(
    "getFogRear" to { it.fogRear })

internal fun vehicleStateOrNull(name: String?): VehicleState? =
    name?.let { runCatching { VehicleState.valueOf(it) }.getOrNull() }
        .also { if (it == null) Log.e(ConfigActionHandler.TAG, "Unknown VehicleState: $name") }

internal fun acStateOrNull(name: String?): AirConditionState? =
    name?.let { runCatching { AirConditionState.valueOf(it) }.getOrNull() }
        .also { if (it == null) Log.e(ConfigActionHandler.TAG, "Unknown AirConditionState: $name") }

internal fun CanBusServiceManager.readAcStatus(name: String?): Int? {
    val reader = AIR_CONDITION_READERS[name]
                 ?: return null.also { Log.e(ConfigActionHandler.TAG, "Unknown AirCondition value: $name") }
    return getAirCondition()?.let(reader)
}

internal fun CanBusServiceManager.readLightStatus(name: String?): Int? {
    val reader = LIGHT_STATUS_READERS[name]
                 ?: return null.also { Log.e(ConfigActionHandler.TAG, "Unknown LightStatus value: $name") }
    return getLightStatus()?.let(reader)
}

/** Значение действия: из параметра фразы (value_param, например "level") или фиксированное */
internal fun ActionConfig.valueFrom(phraseParams: Map<String, String>): Int? =
    valueParam?.let { phraseParams[it]?.toIntOrNull() } ?: value
