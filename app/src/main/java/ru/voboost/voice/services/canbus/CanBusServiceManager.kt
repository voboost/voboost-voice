package ru.voboost.voice.services.canbus

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.IBinder
import android.os.RemoteException
import android.util.Log
import com.qinggan.canbus.AirCondition
import com.qinggan.canbus.AirConditionState
import com.qinggan.canbus.ICanBusService
import com.qinggan.canbus.ICanBusServiceCallback
import com.qinggan.canbus.PhoneInfo
import com.qinggan.canbus.PhoneState
import com.qinggan.canbus.VehicleState
import com.qinggan.canbus.WindowStatus
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import ru.voboost.voice.audio.MultiChannelAudioSource

/**
 * Менеджер для работы с CanBusService через AIDL
 *
 * Инкапсулирует всю логику подключения и работы с AIDL интерфейсом
 * Предоставляет удобные типизированные методы для управления автомобилем
 *
 * @param context Context приложения
 */
class CanBusServiceManager(private val context: Context) {

    companion object {
        const val TAG = "CanBusServiceManager"
        private const val CANBUS_SERVICE_PACKAGE = "com.qinggan.canbus.service"
        private const val CANBUS_SERVICE_ACTION = "com.qinggan.canbus.CanBusService"
        // Время ожидания подключения к сервису (мс)
        private const val SERVICE_BIND_TIMEOUT_MS = 5000L
        // Константы для значений состояний
        const val VALUE_CLOSE = 2  // На этом авто 2=CLOSE (инвертировано)
        const val VALUE_OPEN = 1   // На этом авто 1=OPEN (проверено на бензобаке)
        const val VALUE_ACTIVE = 2
        // Окна (DFVehicleState.DRIVER_WINDOW_*): поле 3 бита, одинаково для всех окон и групп
        const val WINDOW_CLOSE = 1
        const val WINDOW_OPEN = 3
        const val WINDOW_STOP = 5
        const val WINDOW_VENT = 6
        // Диапазон температуры климата (штатный VehicleAir: 155..305 в CAN-единицах)
        const val TEMP_MIN = 15.5f
        const val TEMP_MAX = 30.5f
    }

    // Состояние подключения
    private var isBound = false
    private var isConnecting = false
    // AIDL интерфейс сервиса
    private var canBusService: ICanBusService? = null
    // Callback'и для уведомления о подключении
    private val connectionCallbacks = mutableListOf<ICanBusServiceConnectionCallback>()

    fun connect() {
        bindToService(context)
    }

    // ServiceConnection для подключения к CanBusService
    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) =
            this@CanBusServiceManager.onServiceConnected(name, service)

        override fun onServiceDisconnected(name: ComponentName?) =
            this@CanBusServiceManager.onServiceDisconnected(name)

        override fun onBindingDied(name: ComponentName?) =
            this@CanBusServiceManager.onBindingDied(name)
    }

    /**
     * Подключиться к CanBusService
     */
    private fun bindToService(context: Context) {
        if (isBound || isConnecting) {
            Log.d(TAG, "Already bound or connecting to CanBusService")
            return
        }

        try {
            isConnecting = true
            val intent = Intent(CANBUS_SERVICE_ACTION).apply {
                setPackage(CANBUS_SERVICE_PACKAGE)
            }
            val result = context.bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
            Log.d(TAG, "bindService result: $result")

            if (!result) {
                Log.e(TAG, "Failed to bind to CanBusService - bindService returned false")
                isConnecting = false
                onConnectionFailed("bindService returned false")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to bind to CanBusService", e)
            isConnecting = false
            onConnectionFailed(e.message ?: "Unknown error")
        }
    }

    private fun onServiceConnected(name: ComponentName?, service: IBinder?) {
        Log.i(TAG, "Connected to CanBusService")
        canBusService = ICanBusService.Stub.asInterface(service)
        isBound = true
        isConnecting = false
        // Уведомляем callback'и
        onConnected()
    }

    private fun onServiceDisconnected(name: ComponentName?) {
        Log.w(TAG, "Disconnected from CanBusService")
        canBusService = null
        isBound = false
        // Уведомляем callback'и
        onDisconnected()
    }

    private fun onBindingDied(name: ComponentName?) {
        Log.e(TAG, "Binding died for CanBusService")
        isBound = false
        isConnecting = false
        canBusService = null
    }

    /**
     * Зарегистрировать callback подключения
     */
    fun registerConnectionCallback(callback: ICanBusServiceConnectionCallback) {
        connectionCallbacks.add(callback)
    }

    /**
     * Удалить callback подключения
     */
    fun unregisterConnectionCallback(callback: ICanBusServiceConnectionCallback) {
        connectionCallbacks.remove(callback)
    }

    /**
     * Проверить подключение к сервису
     */
    fun isConnected(): Boolean = isBound && canBusService != null

    /**
     * Дождаться подключения к сервису (suspend-friendly)
     */
    suspend fun waitForConnection(timeoutMs: Long = SERVICE_BIND_TIMEOUT_MS): Boolean {
        if (isConnected()) return true

        return try {
            withTimeout(timeoutMs) {
                while (!isConnected()) {
                    delay(100)
                }
                true
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Timeout waiting for CanBusService connection")
            false
        }
    }

    /**
     * Установить состояние автомобиля
     *
     * @param IState Состояние автомобиля (VehicleState)
     * @param value Значение (1=CLOSE, 2=OPEN, и т.д.)
     * @return true если успешно
     */
    fun setVehicleState(state: VehicleState, value: Int): Boolean {
        if (!ensureConnected()) return false

        return try {
            canBusService?.setVehicleState(state, value)
            Log.d(TAG, "setVehicleState: $state = $value")
            true
        } catch (e: RemoteException) {
            Log.e(TAG, "Failed to set vehicle IState", e)
            false
        }
    }

    /**
     * Получить состояние автомобиля
     *
     * @param IState Состояние автомобиля
     * @return Значение или -1 если ошибка
     */
    fun getVehicleState(state: VehicleState): Int {
        if (!ensureConnected()) return -1

        return try {
            canBusService?.getVehicleState(state) ?: -1
        } catch (e: RemoteException) {
            Log.e(TAG, "Failed to get vehicle IState", e)
            -1
        }
    }

    /**
     * Установить режим автомобиля (сцену)
     *
     * @param mode ID режима (6=romantic, 18=leisure, 22=child, и т.д.)
     * @return true если успешно
     */
    fun setVehicleSceneMode(mode: Int): Boolean {
        if (!ensureConnected()) return false

        return try {
            val result = canBusService?.setVehicleSceneMode(mode)
            Log.d(TAG, "setVehicleSceneMode: mode=$mode, result=$result")
            result == 0 || result == 1
        } catch (e: RemoteException) {
            Log.e(TAG, "Failed to set vehicle scene mode", e)
            false
        }
    }

    /**
     * Получить скорость автомобиля
     *
     * @return Скорость в км/ч или 0 если ошибка
     */
    fun getVehicleSpeed(): Int {
        if (!ensureConnected()) return 0

        return try {
            canBusService?.getVehicleSpeed() ?: 0
        } catch (e: RemoteException) {
            Log.e(TAG, "Failed to get vehicle speed", e)
            0
        }
    }

    /** Передача (P/R/N/D); null — сервис недоступен */
    fun getGearStatus(): com.qinggan.canbus.GearState? {
        if (!ensureConnected()) return null

        return try {
            canBusService?.getGearStatus()
        } catch (e: RemoteException) {
            Log.e(TAG, "Failed to get gear status", e)
            null
        }
    }

    /** Двери и капот (1 — открыто) */
    fun getDoorStatus(): com.qinggan.canbus.DoorStatus? {
        if (!ensureConnected()) return null
        return try {
            canBusService?.getDoorStatus()
        } catch (e: RemoteException) {
            Log.e(TAG, "Failed to get door status", e)
            null
        }
    }

    /** Состояние внешнего света (противотуманные, габариты, ближний) */
    fun getLightStatus(): com.qinggan.canbus.LightStatus? {
        if (!ensureConnected()) return null
        return try {
            canBusService?.getLightStatus()
        } catch (e: RemoteException) {
            Log.e(TAG, "Failed to get light status", e)
            null
        }
    }

    /** Пробег и запас хода (Odometer.mCanTravelMileage — запас хода в км) */
    fun getOdometer(): com.qinggan.canbus.Odometer? {
        if (!ensureConnected()) return null
        return try {
            canBusService?.getOdometer()
        } catch (e: RemoteException) {
            Log.e(TAG, "Failed to get odometer", e)
            null
        }
    }

    /** Топливо: объём бака (mCapacity), остаток (mRemain), процент (mPercentage) */
    fun getFuelLevel(): com.qinggan.canbus.FuelLevel? {
        if (!ensureConnected()) return null
        return try {
            canBusService?.getFuelLevel()
        } catch (e: RemoteException) {
            Log.e(TAG, "Failed to get fuel level", e)
            null
        }
    }

    /** Давление в шинах */
    fun getTPMSInfo(): com.qinggan.canbus.TPMSInfo? {
        if (!ensureConnected()) return null
        return try {
            canBusService?.getTPMSInfo()
        } catch (e: RemoteException) {
            Log.e(TAG, "Failed to get TPMS info", e)
            null
        }
    }

    /**
     * Температура за бортом (сырое значение CanBusService)
     */
    fun getAmbientTemperature(): Int? {
        if (!ensureConnected()) return null

        return try {
            canBusService?.getAmbientTemperature()
        } catch (e: RemoteException) {
            Log.e(TAG, "Failed to get ambient temperature", e)
            null
        }
    }

    /**
     * Установить состояние кондиционера
     *
     * @param IState Состояние кондиционера (AirConditionState)
     * @param value Значение (1=CLOSE, 2=OPEN, 3=ACTIVE, и т.д.)
     * @return true если успешно
     */
    fun setAirConditionState(state: AirConditionState, value: Int): Boolean {
        if (!ensureConnected()) return false

        return try {
            canBusService?.setAirConditionState(state, value)
            Log.d(TAG, "setAirConditionState: $state = $value")
            true
        } catch (e: RemoteException) {
            Log.e(TAG, "Failed to set air condition IState", e)
            false
        }
    }

    /**
     * Отправить несколько значений одним вызовом (как штатный VehicleAir).
     * Ключи — имена enum (AirConditionState.name / VehicleState.name), значения — int.
     */
    fun setBundleState(air: Map<String, Int>, vehicle: Map<String, Int>): Boolean {
        if (!ensureConnected()) return false

        val airBundle = Bundle().apply { air.forEach { (key, value) -> putInt(key, value) } }
        val vehicleBundle = Bundle().apply { vehicle.forEach { (key, value) -> putInt(key, value) } }
        return try {
            val result = canBusService?.setVehicleAndAirConditionBundleState(airBundle, vehicleBundle)
            Log.d(TAG, "setBundleState: air=$air, vehicle=$vehicle, result=$result")
            true
        } catch (e: RemoteException) {
            Log.e(TAG, "Failed to set bundle state", e)
            false
        }
    }

    /**
     * Установить температуру по зоне говорящего
     * CAN-bus принимает температуру * 10 (Ivoka: (int)(10.0f * state))
     * Например: 24°C > 240, 22.5°C > 225. Допустимый диапазон 15.5..30.5 с шагом 0.5
     */
    fun setTemperatureByZone(zone: String?, temperature: Float): Boolean {
        if (!ensureConnected()) return false
        // Ivoka умножает на 10 перед отправкой: (int)(10.0f * state)
        val canValue = (temperature.coerceIn(TEMP_MIN, TEMP_MAX) * 10).toInt()

        return try {
            when (zone) {
                MultiChannelAudioSource.ZONE_FRONT_LEFT -> {
                    canBusService?.setAirConditionState(AirConditionState.AC_LEFT_TEMP, canValue)
                    Log.d(TAG, "setTemperatureByZone: LEFT ${temperature}°C > CAN=$canValue")
                }
                MultiChannelAudioSource.ZONE_FRONT_RIGHT -> {
                    canBusService?.setAirConditionState(AirConditionState.AC_RIGHT_TEMP, canValue)
                    Log.d(TAG, "setTemperatureByZone: RIGHT ${temperature}°C > CAN=$canValue")
                }
                else -> {
                    // center, all_location, second_left, second_right — обе стороны
                    canBusService?.setAirConditionState(AirConditionState.AC_LEFT_TEMP, canValue)
                    canBusService?.setAirConditionState(AirConditionState.AC_RIGHT_TEMP, canValue)
                    Log.d(TAG, "setTemperatureByZone: BOTH ${temperature}°C > CAN=$canValue (zone=$zone)")
                }
            }
            true
        } catch (e: RemoteException) {
            Log.e(TAG, "Failed to set temperature by zone", e)
            false
        }
    }

    /**
     * Получить состояние кондиционера
     *
     * @return AirCondition или null если ошибка
     */
    fun getAirCondition(): AirCondition? {
        if (!ensureConnected()) return null

        return try {
            canBusService?.getAirCondition()
        } catch (e: RemoteException) {
            Log.e(TAG, "Failed to get air condition", e)
            null
        }
    }

    /**
     * Включить кондиционер
     */
    fun turnOnAirConditioner(): Boolean {
        return setAirConditionState(AirConditionState.AC_POWER_SWITCH, AirConditionState.OPEN)
    }

    /**
     * Выключить кондиционер
     */
    fun turnOffAirConditioner(): Boolean {
        return setAirConditionState(AirConditionState.AC_POWER_SWITCH, AirConditionState.CLOSE)
    }

    /**
     * Получить состояние окон
     *
     * @return WindowStatus или null если ошибка
     */
    fun getWindowStatus(): WindowStatus? {
        if (!ensureConnected()) return null

        return try {
            canBusService?.getWindowStatus()
        } catch (e: RemoteException) {
            Log.e(TAG, "Failed to get window status", e)
            null
        }
    }

    /**
     * Открыть все окна
     */
    fun openAllWindows(): Boolean {
        return setVehicleState(VehicleState.ALL_WINDOW_CONTROL, WINDOW_OPEN)
    }

    /**
     * Закрыть все окна
     */
    fun closeAllWindows(): Boolean {
        return setVehicleState(VehicleState.ALL_WINDOW_CONTROL, WINDOW_CLOSE)
    }

    /**
     * Обновить информацию о телефоне (для звонков)
     *
     * @param phoneInfo Информация о телефоне
     * @return true если успешно
     */
    fun updatePhoneInfo(phoneInfo: PhoneInfo): Boolean {
        if (!ensureConnected()) return false

        return try {
            canBusService?.updatePhoneInfo(phoneInfo)
            Log.d(TAG, "updatePhoneInfo: $phoneInfo")
            true
        } catch (e: RemoteException) {
            Log.e(TAG, "Failed to update phone info", e)
            false
        }
    }

    /**
     * Позвонить по контакту
     *
     * @param contactName Имя контакта
     * @return true если успешно
     */
    fun callContact(contactName: String): Boolean {
        val phoneInfo = createPhoneInfoForCall(contact = contactName)
        return updatePhoneInfo(phoneInfo)
    }

    /**
     * Позвонить по номеру
     *
     * @param phoneNumber Номер телефона
     * @return true если успешно
     */
    fun callNumber(phoneNumber: String): Boolean {
        val phoneInfo = createPhoneInfoForCall(number = phoneNumber)
        return updatePhoneInfo(phoneInfo)
    }

    /**
     * Создать PhoneInfo для звонка
     */
    private fun createPhoneInfoForCall(contact: String? = null,
                                       number: String? = null): PhoneInfo {
        return PhoneInfo().apply {
            this.name = contact ?: ""
            this.phoneNum = number ?: ""
            this.phoneState = PhoneState.GOING_CALL  // Исходящий звонок
            this.duration = 0
            this.connectedStatus = 1  // connected
            this.isVehicleCall = 1    // vehicle call
        }
    }

    /**
     * Зарегистрировать callback для получения событий от CanBus
     *
     * @param callback Callback для регистрации
     * @return true если успешно
     */
    fun registerCallback(callback: ICanBusServiceCallback): Boolean {
        if (!ensureConnected()) return false
        return try {
            canBusService?.addCallback(callback) == true
            Log.i(TAG, "Callback registered: ${callback.javaClass.simpleName}")
            true
        } catch (e: RemoteException) {
            Log.e(TAG, "Failed to register callback", e)
            false
        }
    }

    /**
     * Отрегистрировать callback
     *
     * @param callback Callback для удаления
     * @return true если успешно
     */
    fun unregisterCallback(callback: ICanBusServiceCallback): Boolean {
        if (!ensureConnected()) return false

        return try {
            canBusService?.removeCallback(callback) == true
            Log.i(TAG, "Callback unregistered: ${callback.javaClass.simpleName}")
            true
        } catch (e: RemoteException) {
            Log.e(TAG, "Failed to unregister callback", e)
            false
        }
    }

    private fun onConnected()
    {
        connectionCallbacks.forEach {
            it.handlerConnected(this)
        }
    }

    fun onDisconnected()
    {
        connectionCallbacks.forEach {
            it.handlerDisconnected(this)
        }
    }

    private fun onConnectionFailed(error: String)
    {
        connectionCallbacks.forEach {
            it.handlerConnectionFailed(this, error)
        }
    }

    /**
     * Отключиться от сервиса
     */
    fun unbind(context: Context) {
        if (isBound) {
            try {
                context.unbindService(serviceConnection)
                Log.i(TAG, "Unbound from CanBusService")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to unbind from CanBusService", e)
            } finally {
                isBound = false
                isConnecting = false
                canBusService = null
            }
        }
    }

    /**
     * Проверить подключение и попытаться подключиться если не подключено
     */
    private fun ensureConnected(): Boolean {
        if (isConnected()) return true
        Log.w(TAG, "Not connected to CanBusService, attempting to use anyway")
        return false
    }
}



