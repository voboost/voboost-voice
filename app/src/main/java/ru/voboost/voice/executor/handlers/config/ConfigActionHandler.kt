package ru.voboost.voice.executor.handlers.config

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import com.qinggan.bus.QGBusEvent
import com.qinggan.canbus.AirCondition
import com.qinggan.canbus.AirConditionState
import com.qinggan.canbus.VehicleState
import ru.voboost.voice.audio.MultiChannelAudioSource
import ru.voboost.voice.config.ActionConfig
import ru.voboost.voice.config.ActionRequires
import ru.voboost.voice.executor.CommandData
import ru.voboost.voice.executor.handlers.AcButton
import ru.voboost.voice.executor.handlers.CommandResult
import ru.voboost.voice.executor.handlers.ICommandHandler
import ru.voboost.voice.services.canbus.CanBusServiceManager
import ru.voboost.voice.services.homeassistant.HomeAssistantClient
import java.util.Calendar

/**
 * Выполняет декларативное действие из config.json (поле "action" команды).
 * Описание типов и формата — см. [ActionConfig].
 */
class ConfigActionHandler(private val context: Context,
                          private val canBusManager: CanBusServiceManager,
                          // Выполнение другой команды по id (тип "command", шаги сценариев): id, зона, параметры
                          private val commandRunner: (String, String, Map<String, String>) -> Boolean =
                              { _, _, _ -> false },
                          // Публикация события QGBus (тип "qgbus"): false — шина не подключена
                          private val qgbusPublisher: (QGBusEvent) -> Boolean = { false },
                          // Home Assistant (типы "ha_query", "ha_service", requires.ha_states)
                          private val homeAssistant: HomeAssistantClient = HomeAssistantClient()) : ICommandHandler {

    private val mediaPlayback = MediaPlayback(context)

    companion object {
        const val TAG = "ConfigActionHandler"
        /** Пауза между сбросом (reset_value) и нужным значением */
        private const val RESET_DELAY_MS = 500L
        const val PARAM_REASON = "_reason"
        const val REASON_ZONE_DENIED = "zone_denied"
        const val REASON_REQUIRES_DENIED = "requires_denied"
        const val PARAM_DENIED_PHRASE = "_denied_phrase"
        private const val ZONE_DEFAULT_KEY = "default"
        private val MONTHS = listOf("января", "февраля", "марта", "апреля", "мая", "июня", "июля",
                                    "августа", "сентября", "октября", "ноября", "декабря")
    }

    override fun execute(commandData: CommandData): CommandResult {
        val action = commandData.data.action ?: return ICommandHandler.NEGATIVE_RESULT
        val zone = commandData.zone ?: MultiChannelAudioSource.ZONE_FRONT_LEFT
        val params = mutableMapOf("_zone" to zone)
        val result = try {
            executeAction(action, zone, params, commandData.params)
        }
        catch (e: Exception) {
            Log.e(TAG, "Action failed for '${commandData.data.id}'", e)
            false
        }
        return CommandResult(result, params)
    }

    /**
     * Проверка ограничений без выполнения (до переспроса): requires, затем allowed_zones.
     * Шаги последовательности не проверяются — только верхний уровень действия.
     */
    fun isAllowed(commandData: CommandData): Boolean {
        val action = commandData.data.action ?: return true
        val zone = commandData.zone ?: MultiChannelAudioSource.ZONE_FRONT_LEFT
        return checkRestrictions(resolve(action, zone), zone, mutableMapOf())
    }

    private fun executeAction(action: ActionConfig, zone: String, params: MutableMap<String, String>,
                              phraseParams: Map<String, String> = emptyMap()): Boolean {
        val resolved = resolve(action, zone)
        if (!checkRestrictions(resolved, zone, params)) return false

        Log.d(TAG, "Execute type=${resolved.type}, state=${resolved.state}, value=${resolved.value}, zone=$zone")
        val type = resolved.type ?: if (resolved.command != null) "command" else null
        return when (type) {
            "command" -> runCommand(resolved, zone)
            "vehicle_state" -> setVehicleState(resolved, phraseParams)
            "ac_state" -> setAcState(resolved, phraseParams)
            "ac_toggle" -> acToggle(resolved)
            "vehicle_toggle" -> vehicleToggle(resolved)
            "ac_adjust" -> acAdjust(resolved)
            "bundle" -> canBusManager.setBundleState(resolved.air ?: emptyMap(), resolved.vehicle ?: emptyMap())
            "intent" -> sendIntent(resolved, phraseParams, params)
            "launch_app" -> launchApp(resolved)
            "qgbus" -> publishQgbus(resolved)
            "media_key" -> mediaPlayback.sendKey(resolved.key)
            "media_play" -> playMedia(resolved)
            "query" -> query(resolved, params)
            "ha_query" -> haQuery(resolved, params)
            "ha_service" -> haService(resolved)
            "sequence" -> runSequence(resolved, zone, params, phraseParams)
            "say" -> true // только ответ из phrases.success (например, "что ты умеешь")
            else -> {
                Log.e(TAG, "Unknown action type: ${resolved.type}")
                false
            }
        }
    }

    // Переопределение по зоне: поля из zones[zone] заменяют поля базового действия
    private fun resolve(action: ActionConfig, zone: String): ActionConfig {
        val zoneAction = action.zones?.let { it[zone] ?: it[ZONE_DEFAULT_KEY] }
        return if (zoneAction != null) merge(action, zoneAction) else action
    }

    /** Сначала состояние машины (requires), затем место говорящего (allowed_zones); причина отказа — в params */
    private fun checkRestrictions(action: ActionConfig, zone: String, params: MutableMap<String, String>): Boolean {
        action.requires?.let { requires ->
            val (failed, phrase) = failedRequirement(requires) ?: return@let
            Log.w(TAG, "Requirement not met: $failed")
            params[PARAM_REASON] = REASON_REQUIRES_DENIED
            phrase?.let { params[PARAM_DENIED_PHRASE] = it }
            return false
        }
        if (action.allowedZones != null && zone !in action.allowedZones) {
            Log.w(TAG, "Zone '$zone' is not allowed (allowed=${action.allowedZones})")
            params[PARAM_REASON] = REASON_ZONE_DENIED
            return false
        }
        return true
    }

    private fun merge(base: ActionConfig, override: ActionConfig): ActionConfig = base.copy(
        type = override.type ?: base.type,
        state = override.state ?: base.state,
        value = override.value ?: base.value,
        status = override.status ?: base.status,
        target = override.target ?: base.target,
        delta = override.delta ?: base.delta,
        air = override.air ?: base.air,
        vehicle = override.vehicle ?: base.vehicle,
        steps = override.steps ?: base.steps,
        allowedZones = override.allowedZones ?: base.allowedZones,
        requires = override.requires ?: base.requires,
        zones = null)

    // === Условия ===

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
            val state = vehicleState(name) ?: return "unknown state $name" to requires.phrase
            val value = canBusManager.getVehicleState(state)
            if (value !in allowed) return "$name=$value, allowed=$allowed" to requires.phrase
        }
        requires.minStates?.forEach { (name, min) ->
            val phrase = requires.minStatesPhrase ?: requires.phrase
            val state = vehicleState(name) ?: return "unknown state $name" to phrase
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

    // === Другая команда ===

    private fun runCommand(action: ActionConfig, zone: String): Boolean {
        val id = action.command ?: return false.also { Log.e(TAG, "command step without id") }
        return commandRunner(id, action.zone ?: zone, action.params ?: emptyMap())
    }

    // === Музыка ===

    private fun playMedia(action: ActionConfig): Boolean {
        val pkg = action.packageName
        val service = action.mediaService
        if (pkg == null || service == null) {
            Log.e(TAG, "media_play needs package and media_service")
            return false
        }
        return mediaPlayback.play(pkg, service)
    }

    // === CAN ===

    private fun vehicleState(name: String?): VehicleState? =
        name?.let { runCatching { VehicleState.valueOf(it) }.getOrNull() }
            .also { if (it == null) Log.e(TAG, "Unknown VehicleState: $name") }

    private fun acState(name: String?): AirConditionState? =
        name?.let { runCatching { AirConditionState.valueOf(it) }.getOrNull() }
            .also { if (it == null) Log.e(TAG, "Unknown AirConditionState: $name") }

    /** Значение действия: из параметра фразы (value_param, например "level") или фиксированное */
    private fun value(action: ActionConfig, phraseParams: Map<String, String>): Int? =
        action.valueParam?.let { phraseParams[it]?.toIntOrNull() } ?: action.value

    private fun setVehicleState(action: ActionConfig, phraseParams: Map<String, String>): Boolean {
        val state = vehicleState(action.state) ?: return false
        val value = value(action, phraseParams) ?: return false
        action.resetValue?.let { reset ->
            // Кэш CanBusService уже "включено" — повторная запись того же значения не срабатывает
            val current = canBusManager.getVehicleState(state)
            Log.d(TAG, "${action.state}: cached=$current target=$value")
            if (current == value) {
                Log.d(TAG, "${action.state}: cached $current, reset to $reset first")
                canBusManager.setVehicleState(state, reset)
                Thread.sleep(RESET_DELAY_MS)
            }
        }
        return canBusManager.setVehicleState(state, value)
    }

    private fun setAcState(action: ActionConfig, phraseParams: Map<String, String>): Boolean {
        val state = acState(action.state) ?: return false
        val value = value(action, phraseParams) ?: return false
        return canBusManager.setAirConditionState(state, value)
    }

    /**
     * Кнопочный сигнал климата: значение 1 — "нажатие", переключает состояние.
     * Нажимаем, только если текущее состояние отличается от целевого.
     */
    private fun acToggle(action: ActionConfig): Boolean {
        val state = acState(action.state) ?: return false
        val current = readAcStatus(action.status) ?: return false
        // выключение: нажимаем, только если сейчас включено (current == release_if)
        action.releaseIf?.let { active ->
            if (current != active) {
                Log.d(TAG, "${action.state} already off ($current)")
                return true
            }
            return canBusManager.setAirConditionState(state, 1)
        }
        val target = action.target ?: return false
        val result = AcButton.pressUntil(target,
                                         read = { readAcStatus(action.status) },
                                         press = { canBusManager.setAirConditionState(state, 1) })
        Log.i(TAG, "ac_toggle ${action.state}: $current -> $target: $result")
        return result == AcButton.Result.ALREADY || result == AcButton.Result.REACHED
    }

    /**
     * Кнопочный сигнал кузова/света (штатный VehicleAir для H97: прочитать состояние, нажать 1, если нужно).
     * Режимы фар: LAMP_SWITCH_POSITION_FB 0 авто, 1 ближний, 2 габариты, 3 выкл.
     */
    private fun vehicleToggle(action: ActionConfig): Boolean {
        val state = vehicleState(action.state) ?: return false
        val press = action.value ?: 1
        val current = when (action.statusSource) {
            "light_status" -> canBusManager.getLightStatus()?.let { light ->
                try {
                    (light.javaClass.getMethod(action.status ?: return false).invoke(light) as? Number)?.toInt()
                }
                catch (e: Exception) {
                    Log.e(TAG, "Failed to read LightStatus.${action.status}", e)
                    null
                }
            }
            else -> vehicleState(action.status)?.let { canBusManager.getVehicleState(it) }?.takeIf { it >= 0 }
        }
        Log.d(TAG, "vehicle_toggle ${action.state}: current=$current target=${action.target} releaseIf=${action.releaseIf}")
        action.releaseIf?.let { active ->
            if (current != null && current != active) return true // уже выключено
            return canBusManager.setVehicleState(state, press)
        }
        if (current != null && current == action.target) return true // уже в нужном режиме
        return canBusManager.setVehicleState(state, press)
    }

    private fun acAdjust(action: ActionConfig): Boolean {
        val state = acState(action.state) ?: return false
        val current = readAcStatus(action.status) ?: return false
        val newValue = (current + (action.delta ?: 0)).coerceIn(action.min ?: Int.MIN_VALUE,
                                                                 action.max ?: Int.MAX_VALUE)
        Log.d(TAG, "${action.state}: $current -> $newValue")
        return canBusManager.setAirConditionState(state, newValue)
    }

    /** Прочитать значение геттера AirCondition по имени, например "getAirCirculationMode" */
    private fun readAcStatus(getter: String?): Int? {
        if (getter == null) return null
        val airCondition = canBusManager.getAirCondition() ?: return null
        return try {
            when (val value = AirCondition::class.java.getMethod(getter).invoke(airCondition)) {
                is Number -> value.toInt()
                else -> null
            }
        }
        catch (e: Exception) {
            Log.e(TAG, "Failed to read AirCondition.$getter", e)
            null
        }
    }

    // === Intent ===

    /** Запуск приложения из "package" через его launcher-activity (как с иконки) */
    private fun launchApp(action: ActionConfig): Boolean {
        val pkg = action.packageName ?: run {
            Log.e(TAG, "launch_app needs package")
            return false
        }
        val intent = context.packageManager.getLaunchIntentForPackage(pkg) ?: run {
            Log.e(TAG, "launch_app: no launcher activity for $pkg")
            return false
        }
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        Log.d(TAG, "App launched: $pkg")
        return true
    }

    /** [phraseParams] — для {param} в data; они же уходят в ответ (params): "Ищу {place}" */
    private fun sendIntent(action: ActionConfig, phraseParams: Map<String, String>,
                           params: MutableMap<String, String>): Boolean {
        val intent = Intent(action.intentAction ?: return false)
        action.packageName?.let { intent.setPackage(it) }
        action.data?.let { template ->
            val uri = fillTemplate(template, phraseParams) ?: return false
            intent.data = Uri.parse(uri)
            params.putAll(phraseParams)
        }
        action.extras?.forEach { (key, value) ->
            when (value) {
                is String -> intent.putExtra(key, value)
                is Boolean -> intent.putExtra(key, value)
                // Gson парсит все числа как Double
                is Number -> if (value.toDouble() % 1.0 == 0.0) intent.putExtra(key, value.toInt())
                             else intent.putExtra(key, value.toDouble())
            }
        }
        when (action.component ?: "service") {
            "service" -> context.startService(intent)
            "activity" -> context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "broadcast" -> context.sendBroadcast(intent)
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

    // === QGBus ===

    private fun publishQgbus(action: ActionConfig): Boolean {
        val type = action.eventType ?: return false.also { Log.e(TAG, "qgbus action without event_type") }
        val data = Bundle()
        action.extras?.forEach { (key, value) ->
            when (value) {
                is String -> data.putString(key, value)
                is Boolean -> data.putBoolean(key, value)
                // Gson парсит все числа как Double
                is Number -> if (value.toDouble() % 1.0 == 0.0) data.putInt(key, value.toInt())
                             else data.putDouble(key, value.toDouble())
            }
        }
        val event = QGBusEvent().apply {
            mEventType = type
            mSource = context.packageName
            mDestination = action.destination
            mData = data
        }
        val sent = qgbusPublisher(event)
        Log.i(TAG, "QGBus $type -> ${action.destination}: ${if (sent) "sent" else "bus not connected"}")
        return sent
    }

    // === Query ===

    /**
     * Прочитать значение в параметр ответа.
     * source: "vehicle_state" (state), "ac" (status — геттер AirCondition),
     *         "ambient_temperature", "time" (hours, minutes), "date" (day, month)
     * scale — множитель для сырого значения (например 0.1)
     */
    private fun query(action: ActionConfig, params: MutableMap<String, String>): Boolean {
        val param = action.param ?: "value"
        val raw: Double = when (action.source) {
            "vehicle_state" -> {
                val state = vehicleState(action.state) ?: return false
                canBusManager.getVehicleState(state).takeIf { it >= 0 }?.toDouble() ?: return false
            }
            "ac" -> readAcStatus(action.status)?.toDouble() ?: return false
            "ambient_temperature" -> canBusManager.getAmbientTemperature()?.toDouble() ?: return false
            "odometer", "tpms", "fuel_level" -> {
                val source = when (action.source) {
                    "odometer" -> canBusManager.getOdometer()
                    "fuel_level" -> canBusManager.getFuelLevel()?.also {
                        Log.d(TAG, "FuelLevel capacity=${it.mCapacity} remain=${it.mRemain} percentage=${it.mPercentage}")
                    }
                    else -> canBusManager.getTPMSInfo()
                } ?: return false
                val fields = action.fields ?: mapOf(param to (action.field ?: return false))
                for ((name, field) in fields) {
                    val raw = readField(source, field) ?: return false
                    if (action.invalid?.contains(raw.toInt()) == true) {
                        Log.w(TAG, "Query ${action.source}.$field: no data ($raw)")
                        return false
                    }
                    val scaled = raw * (action.scale ?: 1.0) + (action.offset ?: 0.0)
                    val value = if (action.round == true) Math.round(scaled).toDouble() else scaled
                    Log.d(TAG, "Query ${action.source}.$field = $raw")
                    params[name] = formatNumber(value)
                }
                return true
            }
            "time" -> {
                val now = Calendar.getInstance()
                params["hours"] = now.get(Calendar.HOUR_OF_DAY).toString()
                params["minutes"] = now.get(Calendar.MINUTE).toString()
                return true
            }
            "date" -> {
                val now = Calendar.getInstance()
                params["day"] = now.get(Calendar.DAY_OF_MONTH).toString()
                params["month"] = MONTHS[now.get(Calendar.MONTH)]
                return true
            }
            else -> {
                Log.e(TAG, "Unknown query source: ${action.source}")
                return false
            }
        }
        val value = raw * (action.scale ?: 1.0)
        Log.d(TAG, "Query ${action.source}/${action.state ?: action.status}: raw=$raw -> $value")
        params[param] = formatNumber(value)
        return true
    }

    private fun formatNumber(value: Double): String =
        if (value % 1.0 == 0.0) value.toLong().toString() else "%.1f".format(value)

    // === Home Assistant ===

    /**
     * Состояние сущности HA в параметр ответа {param} (по умолчанию "value").
     * value_map переводит состояние (open/closed/on/off/unavailable) в текст для фразы.
     */
    private fun haQuery(action: ActionConfig, params: MutableMap<String, String>): Boolean {
        val alias = action.entity ?: run {
            Log.e(TAG, "ha_query needs entity alias")
            return false
        }
        val state = homeAssistant.state(alias) ?: return false
        val param = action.param ?: "value"
        params[param] = action.valueMap?.get(state) ?: state
        Log.d(TAG, "ha_query $alias -> $state (param $param)")
        return true
    }

    private fun haService(action: ActionConfig): Boolean {
        val alias = action.entity ?: run {
            Log.e(TAG, "ha_service needs entity alias")
            return false
        }
        val service = action.service ?: run {
            Log.e(TAG, "ha_service needs service")
            return false
        }
        return homeAssistant.callService(alias, action.domain, service)
    }

    /** Числовое поле объекта CanBus (Odometer, TPMSInfo, FuelLevel) по имени */
    private fun readField(source: Any, field: String): Double? = try {
        val f = source.javaClass.getDeclaredField(field).apply { isAccessible = true }
        (f.get(source) as? Number)?.toDouble()
    }
    catch (e: Exception) {
        Log.e(TAG, "Failed to read ${source.javaClass.simpleName}.$field", e)
        null
    }

    // === Sequence ===

    private fun runSequence(action: ActionConfig, zone: String, params: MutableMap<String, String>,
                            phraseParams: Map<String, String>): Boolean {
        var allOk = true
        for (step in action.steps ?: emptyList()) {
            if (step.optional == true) {
                // Причина отказа необязательного шага не должна попасть в ответ, а его данные
                // при успехе — должны ("Открываю бак, можно заправить {liters}")
                val stepParams = mutableMapOf<String, String>()
                if (executeAction(step, zone, stepParams, phraseParams)) params.putAll(stepParams)
                else Log.i(TAG, "Optional step skipped: ${step.command ?: step.type}")
            }
            else {
                allOk = executeAction(step, zone, params, phraseParams) && allOk
            }
            step.delayMs?.let { Thread.sleep(it) }
        }
        return allOk
    }
}
