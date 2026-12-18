package ru.voboost.voice.executor

import android.content.Context
import android.util.Log
import ru.voboost.voice.config.ConfigManager
import ru.voboost.voice.executor.handlers.CommandResult
import ru.voboost.voice.nlu.NluResult
import ru.voboost.voice.nlu.slots.SlotLexicon
import ru.voboost.voice.services.canbus.CanBusServiceManager
import ru.voboost.voice.services.qgbus.QGBusServiceManager
import ru.voboost.voice.executor.handlers.ICommandHandler
import ru.voboost.voice.executor.handlers.aidl.airconditioner.AirConditionerCloseHandler
import ru.voboost.voice.executor.handlers.aidl.airconditioner.AirConditionerOpenHandler
import ru.voboost.voice.executor.handlers.aidl.airconditioner.AirConditionerSetTempHandler
import ru.voboost.voice.executor.handlers.aidl.airconditioner.AirConditionerTempOffsetHandler
import ru.voboost.voice.executor.handlers.aidl.drivingmode.ComfortDrivingModeHandler
import ru.voboost.voice.executor.handlers.aidl.drivingmode.EcoDrivingModeHandler
import ru.voboost.voice.executor.handlers.aidl.drivingmode.IndividualDrivingModeHandler
import ru.voboost.voice.executor.handlers.aidl.drivingmode.OffRoadDrivingModeHandler
import ru.voboost.voice.executor.handlers.aidl.drivingmode.SnowDrivingModeHandler
import ru.voboost.voice.executor.handlers.aidl.drivingmode.SportDrivingModeHandler
import ru.voboost.voice.executor.handlers.aidl.smoking.SmokingModeHandler
import ru.voboost.voice.executor.handlers.aidl.socmode.ElectroSOCModeHandler
import ru.voboost.voice.executor.handlers.aidl.socmode.HybridSOCModeHandler
import ru.voboost.voice.executor.handlers.aidl.socmode.SaveSOCModeHandler
import ru.voboost.voice.executor.handlers.config.ConfigActionHandler
import ru.voboost.voice.executor.handlers.intent.phone.PhoneCallContactIntentHandler
import ru.voboost.voice.executor.handlers.intent.phone.PhoneCallNumberIntentHandler

/**
 * Универсальный исполнитель команд.
 *
 * Порядок выбора обработчика:
 * 1. Kotlin-handler из реестра [handlers] — для нетиповой логики (звонки, температура, сценарии)
 * 2. Декларативное действие "action" из config.json — [ConfigActionHandler]
 */
class VehicleCommandExecutor(private val context: Context,
                             private val canBusManager: CanBusServiceManager,
                             private val configManager: ConfigManager,
                             private val qgbusManager: QGBusServiceManager? = null)
    : IVehicleCommandExecutor {

    private val undoManager = UndoManager(SlotLexicon(configManager.readResource("lexicon.json")).dialog,
                                          configManager,
                                          canBusManager)

    private val smokingModeHandler = SmokingModeHandler(canBusManager)

    private val configActionHandler = ConfigActionHandler(context, canBusManager, ::runNested,
                                                          qgbusPublisher = { event ->
        val bus = qgbusManager
        if (bus == null || !bus.isConnected()) false else { bus.publish(event); true }
    })

    // Глубина вложенных команд (сценарий -> команда -> ...): защита от зацикливания в конфиге
    private val nestingDepth = ThreadLocal.withInitial { 0 }

    private val handlers: Map<String, ICommandHandler> = mapOf(

        "ac_open" to AirConditionerOpenHandler(canBusManager),
        "ac_close" to AirConditionerCloseHandler(canBusManager),
        "ac_set_temp" to AirConditionerSetTempHandler(canBusManager),
        "ac_temp_up" to AirConditionerTempOffsetHandler(canBusManager, +2),
        "ac_temp_down" to AirConditionerTempOffsetHandler(canBusManager, -2),

        "phone_call_contact" to PhoneCallContactIntentHandler(context),
        "phone_call_number" to PhoneCallNumberIntentHandler(context),

        "eco_driving_mode" to EcoDrivingModeHandler(canBusManager),
        "comfort_driving_mode" to ComfortDrivingModeHandler(canBusManager),
        "sport_driving_mode" to SportDrivingModeHandler(canBusManager),
        "off_road_driving_mode" to OffRoadDrivingModeHandler(canBusManager),
        "individual_driving_mode" to IndividualDrivingModeHandler(canBusManager),
        "snow_driving_mode" to SnowDrivingModeHandler(canBusManager),

        "electro_soc_mode" to ElectroSOCModeHandler(canBusManager),
        "hybrid_soc_mode" to HybridSOCModeHandler(canBusManager),
        "save_soc_mode" to SaveSOCModeHandler(canBusManager),

        "smoking_mode_on" to smokingModeHandler.start,
        "smoking_mode_off" to smokingModeHandler.stop,
                                                              )

    companion object {
        const val TAG = "VehicleCommandExec"
        private const val MAX_NESTING = 3
    }

    override val executionMethod: String = "Mixed"

    override fun executeByCommandId(commandData: CommandData): CommandResult {
        if (commandData.data.id == NluResult.UNDO_COMMAND_ID) {
            return undoManager.undo { execute(it) }
        }
        undoManager.beforeExecute(commandData)
        val result = execute(commandData)
        if (result.result) undoManager.recordExecuted(commandData)
        return result
    }

    override fun isAllowed(commandData: CommandData): Boolean =
        handlers[commandData.data.id] != null || configActionHandler.isAllowed(commandData)

    /** Команда как шаг сценария: без записи в историю отмены, ответ говорит сценарий */
    private fun runNested(id: String, zone: String, params: Map<String, String>): Boolean {
        val command = configManager.getCommandById(id)
                      ?: return false.also { Log.e(TAG, "Nested command not found: '$id'") }
        val depth = nestingDepth.get()
        if (depth >= MAX_NESTING) {
            Log.e(TAG, "Nested command depth exceeded at '$id'")
            return false
        }
        nestingDepth.set(depth + 1)
        try {
            return execute(CommandData(data = command, phrase = "", zone = zone, params = params)).result
        }
        finally {
            nestingDepth.set(depth)
        }
    }

    private fun execute(commandData: CommandData): CommandResult {
        val commandId = commandData.data.id
        val handler = handlers[commandId]
                      ?: configActionHandler.takeIf { commandData.data.action != null }
                      ?: return CommandResult(false).also {
                          Log.w(TAG, "No handler and no action for command: '$commandId'")
                      }

        Log.d(TAG, "Executing: commandId='$commandId', zone=${commandData.zone}, handler=${handler.javaClass.simpleName}")
        return try {
            handler.execute(commandData)
        }
        catch (e: Exception) {
            Log.e(TAG, "Exception during command execution: $commandId", e)
            CommandResult(false)
        }
    }
}
