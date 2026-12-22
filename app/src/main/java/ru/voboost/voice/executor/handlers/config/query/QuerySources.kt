package ru.voboost.voice.executor.handlers.config.query

import com.qinggan.canbus.FuelLevel
import com.qinggan.canbus.Odometer
import com.qinggan.canbus.TPMSInfo
import ru.voboost.voice.executor.handlers.config.readAcStatus
import ru.voboost.voice.executor.handlers.config.vehicleStateOrNull
import ru.voboost.voice.services.canbus.CanBusServiceManager
import java.util.Calendar

internal val ODOMETER_READERS: Map<String, (Odometer) -> Number> = mapOf(
    "mCanTravelMileage" to { it.mCanTravelMileage },
    "mEVCruisingRang_real" to { it.mEVCruisingRang_real })

internal val TPMS_READERS: Map<String, (TPMSInfo) -> Number> = mapOf(
    "mLeftFrontTirePressureValue" to { it.mLeftFrontTirePressureValue },
    "mRightFrontTirePressureValue" to { it.mRightFrontTirePressureValue },
    "mLeftRearTirePressureValue" to { it.mLeftRearTirePressureValue },
    "mRightRearTirePressureValue" to { it.mRightRearTirePressureValue })

internal val FUEL_READERS: Map<String, (FuelLevel) -> Number> = mapOf(
    "mCapacity" to { it.mCapacity },
    "mRemain" to { it.mRemain },
    "mPercentage" to { it.mPercentage })

private val MONTHS = listOf("января", "февраля", "марта", "апреля", "мая", "июня", "июля",
                            "августа", "сентября", "октября", "ноября", "декабря")

fun createQuerySources(canBusManager: CanBusServiceManager): List<IQuerySource> = listOf(
    NumberSource("vehicle_state") { action ->
        vehicleStateOrNull(action.state)?.let { canBusManager.getVehicleState(it) }?.takeIf { it >= 0 }
    },
    NumberSource("ac") { action -> canBusManager.readAcStatus(action.status) },
    NumberSource("ambient_temperature") { canBusManager.getAmbientTemperature() },
    FieldsSource("odometer", ODOMETER_READERS) { canBusManager.getOdometer() },
    FieldsSource("tpms", TPMS_READERS) { canBusManager.getTPMSInfo() },
    FieldsSource("fuel_level", FUEL_READERS) { canBusManager.getFuelLevel() },
    TextSource("time") {
        val now = Calendar.getInstance()
        mapOf("hours" to now.get(Calendar.HOUR_OF_DAY).toString(),
              "minutes" to now.get(Calendar.MINUTE).toString())
    },
    TextSource("date") {
        val now = Calendar.getInstance()
        mapOf("day" to now.get(Calendar.DAY_OF_MONTH).toString(),
              "month" to MONTHS[now.get(Calendar.MONTH)])
    })
