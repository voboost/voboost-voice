package ru.voboost.voice.config

import com.google.gson.annotations.SerializedName

/**
 * Декларативное действие команды (поле "action" в config.json).
 * Позволяет добавлять команды без написания Kotlin-handler'а.
 *
 * Типы (поле "type"):
 *  - "vehicle_state" — setVehicleState(state, value)
 *        {"type":"vehicle_state","state":"PAS_WIDOW_CONTROL","value":3}
 *                      reset_value — если CanBusService уже помнит value (его кэш не сбрасывается,
 *                      когда машина сама вышла из режима), сначала отправить reset_value, затем value
 *        {"type":"vehicle_state","state":"CAR_CLEANING_MODE_SWITCH","value":1,"reset_value":0}
 *  - "ac_state"      — setAirConditionState(state, value)
 *        {"type":"ac_state","state":"AC_FLOW_MODE","value":2}
 *  - "ac_toggle"     — кнопочный сигнал климата: отправляет 1, только если
 *                      текущее значение AirCondition (status, список — CanValues.kt) != target; повторно — только
 *                      после смены состояния и если оно не target (AcButton, как штатный VehicleAir)
 *        {"type":"ac_toggle","state":"AC_RECIRC_AIR","status":"getAirCirculationMode","target":1}
 *  - "vehicle_toggle" — кнопочный сигнал кузова/света: отправляет value (по умолчанию 1), только если
 *                      текущее состояние != target (или == release_if для выключения).
 *                      Состояние: status_source "vehicle_state" (status = имя VehicleState)
 *                      или "light_status" (status = геттер LightStatus, например getFogRear)
 *        {"type":"vehicle_toggle","state":"AUTO_LAMP_SWITCH","status_source":"vehicle_state",
 *         "status":"LAMP_SWITCH_POSITION_FB","target":0}
 *  - "ac_adjust"     — относительное изменение: текущее (status) + delta, в пределах [min, max]
 *        {"type":"ac_adjust","state":"AC_BLOWER","status":"getAirWindSpeed","delta":2,"min":1,"max":8}
 *  - "bundle"        — setVehicleAndAirConditionBundleState(air, vehicle), ключи — имена enum
 *        {"type":"bundle","air":{"AC_BLOWER":3},"vehicle":{"ALL_WINDOW_CONTROL":1}}
 *  - "intent"        — startService / startActivity / sendBroadcast
 *        {"type":"intent","intent_action":"...","package":"...","component":"service","extras":{"MODE_NAME":"..."}}
 *                      data — URI intent'а; {param} заменяется параметром фразы (в URL-кодировке)
 *        {"type":"intent","intent_action":"android.intent.action.VIEW","package":"ru.yandex.yandexmaps",
 *         "component":"activity","data":"yandexmaps://maps.yandex.ru/?text={place}"}
 *  - "launch_app"    — запуск приложения из package через его launcher-activity (как с иконки)
 *        {"type":"launch_app","package":"ru.yandex.yandexmaps"}
 *  - "qgbus"         — событие системной шины QGBus (как штатный голос: выход из режимов и т.п.);
 *                      extras — данные события (строки, числа, логические)
 *        {"type":"qgbus","event_type":"qg_action_exit_camp_mode","destination":"com.qinggan.app.campmode",
 *         "extras":{"key_src":"src_voice"}}
 *  - "query"         — чтение значения в параметр ответа {param}, см. QueryAction
 *        {"type":"query","source":"vehicle_state","state":"BMS_SOC_DISPLAY","param":"soc"}
 *  - "ha_query"      — состояние сущности Home Assistant в параметр ответа {param};
 *                      entity — алиас из homeassistant.json, value_map — перевод состояния в текст
 *        {"type":"ha_query","entity":"gate","param":"gate_state",
 *         "value_map":{"open":"открыты","closed":"закрыты","unavailable":"нет связи"}}
 *  - "ha_service"    — вызов сервиса Home Assistant для сущности-алиаса (POST /api/services/...)
 *        {"type":"ha_service","entity":"gate","domain":"cover","service":"open_cover"}
 *        domain можно не указывать — берётся из entity_id (cover.* -> cover, light.* -> light)
 *  - "media_key"     — медиа-кнопка (как на руле) текущему плееру: key = next, previous, play, pause,
 *                      play_pause, stop
 *        {"type":"media_key","key":"next"}
 *  - "media_play"    — включить плеер (переключить источник): подключение к его MediaBrowserService и play()
 *        {"type":"media_play","package":"ru.yandex.music",
 *         "media_service":"ru.yandex.music.common.media.mediabrowser.MusicBrowserService"}
 *  - "command"       — выполнить другую команду по id (тип можно не указывать, если задан command);
 *                      zone — для какого места (по умолчанию место говорящего), params — параметры команды
 *        {"command":"seat_heat_on","zone":"front_right"}
 *  - "sequence"      — последовательность шагов steps с паузой delay_ms после каждого;
 *                      неудача шага останавливает последовательность; optional у шага — его неудача пропускается
 *  - "say"           — ничего не выполняет, только произносит phrases.success
 *
 * query source: vehicle_state, ac, ambient_temperature, time, date,
 *               odometer (mCanTravelMileage, mEVCruisingRang_real), tpms (давление в шинах),
 *               список полей — QuerySources.kt,
 *               fuel_level (поля FuelLevel: mCapacity, mRemain, mPercentage)
 *               значение = поле * scale + offset; round — до целого ("сколько можно заправить": -0.55 * % + 55)
 *
 * Общие поля для любого типа:
 *  - "zones"         — переопределение действия по зоне говорящего
 *                      (front_left, front_right, second_left, second_right).
 *                      Ключ "default" — для зон, которых нет в списке.
 *  - "allowed_zones" — команда разрешена только из этих зон (например, только водителю)
 *  - "requires"      — условия на состояние машины, см. [ActionRequires]
 *        {"requires":{"gear":["Parking"],"phrase":"Сначала включите паркинг"}}
 *        ha_states — условия на состояния сущностей Home Assistant (алиас -> допустимые состояния);
 *        HA недоступен — условие не выполнено
 *        {"requires":{"ha_states":{"car":["home","vorota"]},"phrase":"Только рядом с домом"}}
 */
data class ActionConfig(@SerializedName("type") val type: String? = null,
                        @SerializedName("state") val state: String? = null,
                        @SerializedName("value") val value: Int? = null,
                        // значение из параметра фразы, например "level" ("подогрев на минимум" -> 1)
                        @SerializedName("value_param") val valueParam: String? = null,
                        // ac_toggle / ac_adjust
                        @SerializedName("status") val status: String? = null,
                        @SerializedName("status_source") val statusSource: String? = null,
                        @SerializedName("target") val target: Int? = null,
                        // ac_toggle для выключения: нажать, только если текущее значение == release_if
                        @SerializedName("release_if") val releaseIf: Int? = null,
                        @SerializedName("reset_value") val resetValue: Int? = null,
                        @SerializedName("delta") val delta: Int? = null,
                        @SerializedName("min") val min: Int? = null,
                        @SerializedName("max") val max: Int? = null,
                        // bundle
                        @SerializedName("air") val air: Map<String, Int>? = null,
                        @SerializedName("vehicle") val vehicle: Map<String, Int>? = null,
                        // intent
                        @SerializedName("intent_action") val intentAction: String? = null,
                        @SerializedName("package") val packageName: String? = null,
                        @SerializedName("component") val component: String? = null,
                        @SerializedName("data") val data: String? = null,
                        @SerializedName("extras") val extras: Map<String, Any>? = null,
                        // qgbus (extras — данные события)
                        @SerializedName("event_type") val eventType: String? = null,
                        @SerializedName("destination") val destination: String? = null,
                        // query
                        @SerializedName("source") val source: String? = null,
                        @SerializedName("param") val param: String? = null,
                        // ha_query / ha_service: алиас сущности из homeassistant.json
                        @SerializedName("entity") val entity: String? = null,
                        // ha_service: домен (по умолчанию из entity_id) и сервис
                        @SerializedName("domain") val domain: String? = null,
                        @SerializedName("service") val service: String? = null,
                        // ha_query: состояние HA -> текст ответа
                        @SerializedName("value_map") val valueMap: Map<String, String>? = null,
                        // query odometer / tpms: поле объекта -> параметр ответа
                        @SerializedName("field") val field: String? = null,
                        @SerializedName("fields") val fields: Map<String, String>? = null,
                        // значения-признаки "нет данных" (например 2047 для запаса хода)
                        @SerializedName("invalid") val invalid: List<Int>? = null,
                        @SerializedName("scale") val scale: Double? = null,
                        @SerializedName("offset") val offset: Double? = null,
                        @SerializedName("round") val round: Boolean? = null,
                        // media_key / media_play (package — общее с intent)
                        @SerializedName("key") val key: String? = null,
                        @SerializedName("media_service") val mediaService: String? = null,
                        // command
                        @SerializedName("command") val command: String? = null,
                        @SerializedName("zone") val zone: String? = null,
                        @SerializedName("params") val params: Map<String, String>? = null,
                        // sequence
                        @SerializedName("steps") val steps: List<ActionConfig>? = null,
                        @SerializedName("delay_ms") val delayMs: Long? = null,
                        @SerializedName("optional") val optional: Boolean? = null,
                        // зоны
                        @SerializedName("zones") val zones: Map<String, ActionConfig>? = null,
                        @SerializedName("allowed_zones") val allowedZones: List<String>? = null,
                        @SerializedName("requires") val requires: ActionRequires? = null) {

    /** Действие для зоны: заданные поля [override] заменяют поля базового */
    fun overriddenBy(override: ActionConfig): ActionConfig = copy(
        type = override.type ?: type,
        state = override.state ?: state,
        value = override.value ?: value,
        valueParam = override.valueParam ?: valueParam,
        status = override.status ?: status,
        statusSource = override.statusSource ?: statusSource,
        target = override.target ?: target,
        releaseIf = override.releaseIf ?: releaseIf,
        resetValue = override.resetValue ?: resetValue,
        delta = override.delta ?: delta,
        min = override.min ?: min,
        max = override.max ?: max,
        air = override.air ?: air,
        vehicle = override.vehicle ?: vehicle,
        intentAction = override.intentAction ?: intentAction,
        packageName = override.packageName ?: packageName,
        component = override.component ?: component,
        data = override.data ?: data,
        extras = override.extras ?: extras,
        eventType = override.eventType ?: eventType,
        destination = override.destination ?: destination,
        source = override.source ?: source,
        param = override.param ?: param,
        entity = override.entity ?: entity,
        domain = override.domain ?: domain,
        service = override.service ?: service,
        valueMap = override.valueMap ?: valueMap,
        field = override.field ?: field,
        fields = override.fields ?: fields,
        invalid = override.invalid ?: invalid,
        scale = override.scale ?: scale,
        offset = override.offset ?: offset,
        round = override.round ?: round,
        key = override.key ?: key,
        mediaService = override.mediaService ?: mediaService,
        command = override.command ?: command,
        zone = override.zone ?: zone,
        params = override.params ?: params,
        steps = override.steps ?: steps,
        delayMs = override.delayMs ?: delayMs,
        optional = override.optional ?: optional,
        allowedZones = override.allowedZones ?: allowedZones,
        requires = override.requires ?: requires,
        zones = null)
}

/**
 * Условия выполнения действия; если не выполнены — команда не выполняется и звучит phrase.
 *
 * gear: допустимые передачи (имена GearState: Parking, Reverse, Neutral, Drive)
 * max_speed: максимальная скорость, км/ч
 * states: VehicleState -> допустимые значения (как requires в правилах предупреждений)
 * min_states: VehicleState -> минимальное значение (например BMS_SOC_DISPLAY — заряд, %);
 *             при невыполнении звучит min_states_phrase (если задана), иначе phrase
 * ha_states: алиас сущности Home Assistant -> допустимые состояния (например car -> [home, vorota]);
 *            нет связи с HA — условие не выполнено
 */
data class ActionRequires(@SerializedName("gear") val gear: List<String>? = null,
                          @SerializedName("max_speed") val maxSpeed: Int? = null,
                          @SerializedName("states") val states: Map<String, List<Int>>? = null,
                          @SerializedName("min_states") val minStates: Map<String, Int>? = null,
                          @SerializedName("ha_states") val haStates: Map<String, List<String>>? = null,
                          @SerializedName("phrase") val phrase: String? = null,
                          @SerializedName("min_states_phrase") val minStatesPhrase: String? = null)
