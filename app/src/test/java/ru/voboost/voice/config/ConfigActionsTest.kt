package ru.voboost.voice.config

import android.content.ContextWrapper
import com.google.gson.Gson
import com.qinggan.canbus.AirConditionState
import com.qinggan.canbus.VehicleState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.voboost.voice.executor.handlers.config.AIR_CONDITION_READERS
import ru.voboost.voice.executor.handlers.config.LIGHT_STATUS_READERS
import ru.voboost.voice.executor.handlers.config.MediaPlayback
import ru.voboost.voice.executor.handlers.config.createActionHandlers
import ru.voboost.voice.executor.handlers.config.query.FUEL_READERS
import ru.voboost.voice.executor.handlers.config.query.ODOMETER_READERS
import ru.voboost.voice.executor.handlers.config.query.TPMS_READERS
import ru.voboost.voice.executor.handlers.config.query.createQuerySources
import ru.voboost.voice.services.canbus.CanBusServiceManager
import ru.voboost.voice.services.homeassistant.HomeAssistantClient
import ru.voboost.voice.services.qgbus.QGBusServiceManager
import java.io.File

/** Действия config.json и scenarios.json: известные типы, обязательные поля, имена сигналов и значений. */
class ConfigActionsTest {

    private val assets = File("src/main/assets")
    private val gson = Gson()
    private val config = gson.fromJson(File(assets, "config.json").readText(), AppConfig::class.java)
    private val scenarios = gson.fromJson(File(assets, "scenarios.json").readText(), ScenariosFile::class.java).scenarios

    private val context = object : ContextWrapper(null) {
        override fun getPackageName() = "test"
    }
    private val canBus = CanBusServiceManager(context)
    private val types = createActionHandlers(context, canBus, QGBusServiceManager(context), HomeAssistantClient(),
                                             MediaPlayback(context)) { _, _, _ -> true }.map { it.type }
    private val sources = createQuerySources(canBus).map { it.source }
    // Второе слагаемое — сигналы, которые есть только в системном классе на машине
    private val vehicleStates = VehicleState.values().map { it.name }.toSet() + "BATTERY_TEP_CONTROL_SWITCH"
    private val acStates = AirConditionState.values().map { it.name }.toSet()

    private val errors = mutableListOf<String>()

    @Test
    fun actionsAreValid() {
        val commands = config.commands + scenarios.map { it.toCommand() }
        val actions = commands.mapNotNull { c -> c.action?.let { c.id to it } }
        assertTrue("no actions", actions.size > 50)
        for ((id, action) in actions) check(id, action)
        assertEquals(errors.joinToString("\n"), 0, errors.size)
    }

    private fun check(id: String, action: ActionConfig) {
        val zones = action.zones
        if (zones != null) {
            for ((zone, override) in zones) check("$id[$zone]", action.overriddenBy(override))
            if ("default" in zones) return
        }
        fun need(ok: Boolean, what: String) { if (!ok) errors += "$id: $what" }
        val type = action.type ?: if (action.command != null) "command" else null
        need(type in types, "unknown type $type")
        action.requires?.let { r ->
            for (name in r.states.orEmpty().keys + r.minStates.orEmpty().keys) need(name in vehicleStates, "requires $name")
        }
        when (type) {
            "command" -> need(config.commands.any { it.id == action.command }, "unknown command ${action.command}")
            "vehicle_state" -> {
                need(action.state in vehicleStates, "state ${action.state}")
                need(action.value != null || action.valueParam != null, "no value")
            }
            "ac_state" -> {
                need(action.state in acStates, "state ${action.state}")
                need(action.value != null || action.valueParam != null, "no value")
            }
            "ac_toggle", "ac_adjust" -> {
                need(action.state in acStates, "state ${action.state}")
                need(action.status in AIR_CONDITION_READERS, "status ${action.status}")
                if (type == "ac_adjust") need(action.delta != null, "no delta")
                else need(action.target != null || action.releaseIf != null, "no target/release_if")
            }
            "vehicle_toggle" -> {
                need(action.state in vehicleStates, "state ${action.state}")
                need(if (action.statusSource == "light_status") action.status in LIGHT_STATUS_READERS
                     else action.status in vehicleStates, "status ${action.status}")
                need(action.target != null || action.releaseIf != null, "no target/release_if")
            }
            "bundle" -> {
                for (name in action.air.orEmpty().keys) need(name in acStates, "air $name")
                for (name in action.vehicle.orEmpty().keys) need(name in vehicleStates, "vehicle $name")
            }
            "intent" -> need(action.intentAction != null, "no intent_action")
            "launch_app" -> need(action.packageName != null, "no package")
            "qgbus" -> need(action.eventType != null, "no event_type")
            "media_key" -> need(action.key != null, "no key")
            "media_play" -> need(action.packageName != null && action.mediaService != null, "no package/media_service")
            "ha_query" -> need(action.entity != null, "no entity")
            "ha_service" -> need(action.entity != null && action.service != null, "no entity/service")
            "sequence" -> {
                need(!action.steps.isNullOrEmpty(), "no steps")
                action.steps.orEmpty().forEachIndexed { i, step -> check("$id#$i", step) }
            }
            "query" -> {
                need(action.source in sources, "source ${action.source}")
                val fields = action.fields?.values ?: listOfNotNull(action.field)
                val readers = when (action.source) {
                    "odometer" -> ODOMETER_READERS.keys
                    "tpms" -> TPMS_READERS.keys
                    "fuel_level" -> FUEL_READERS.keys
                    else -> null
                }
                if (readers != null) {
                    need(fields.isNotEmpty(), "no fields")
                    for (field in fields) need(field in readers, "field $field")
                }
                if (action.source == "ac") need(action.status in AIR_CONDITION_READERS, "status ${action.status}")
                if (action.source == "vehicle_state") need(action.state in vehicleStates, "state ${action.state}")
            }
        }
    }
}
