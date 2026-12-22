package ru.voboost.voice.executor.handlers.config

import android.util.Log
import ru.voboost.voice.audio.MultiChannelAudioSource
import ru.voboost.voice.config.ActionConfig
import ru.voboost.voice.executor.CommandData
import ru.voboost.voice.executor.handlers.CommandResult
import ru.voboost.voice.executor.handlers.ICommandHandler

/**
 * Выполняет декларативное действие из config.json (поле "action" команды): проверяет ограничения
 * и передаёт действие обработчику его типа. Описание типов и формата — см. [ActionConfig],
 * список обработчиков — [createActionHandlers].
 */
class ConfigActionHandler(handlers: List<IActionHandler>,
                          private val restrictions: ActionRestrictions) : ICommandHandler {

    private val byType = handlers.associateBy { it.type }

    init {
        require(byType.size == handlers.size) { "Duplicate action types: ${handlers.map { it.type }}" }
    }

    companion object {
        const val TAG = "ConfigActionHandler"
        const val PARAM_REASON = "_reason"
        const val REASON_ZONE_DENIED = "zone_denied"
        const val REASON_REQUIRES_DENIED = "requires_denied"
        const val PARAM_DENIED_PHRASE = "_denied_phrase"
        private const val ZONE_DEFAULT_KEY = "default"
    }

    override fun execute(commandData: CommandData): CommandResult {
        val action = commandData.data.action ?: return ICommandHandler.NEGATIVE_RESULT
        val zone = commandData.zone ?: MultiChannelAudioSource.ZONE_FRONT_LEFT
        val params = mutableMapOf("_zone" to zone)
        val result = try {
            executeAction(action, ActionContext(zone, commandData.params, params, ::executeAction))
        }
        catch (e: Exception) {
            Log.e(TAG, "Action failed for '${commandData.data.id}'", e)
            false
        }
        catch (e: LinkageError) {
            // На машине com.qinggan.canbus — системные классы: в другой прошивке поля или метода может не быть
            Log.e(TAG, "Action '${commandData.data.id}' is not supported by this firmware", e)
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
        return restrictions.check(resolve(action, zone), zone, mutableMapOf())
    }

    private fun executeAction(action: ActionConfig, context: ActionContext): Boolean {
        val resolved = resolve(action, context.zone)
        if (!restrictions.check(resolved, context.zone, context.params)) return false

        Log.d(TAG, "Execute type=${resolved.type}, state=${resolved.state}, value=${resolved.value}, zone=${context.zone}")
        val type = resolved.type ?: if (resolved.command != null) "command" else null
        val handler = byType[type] ?: return false.also { Log.e(TAG, "Unknown action type: $type") }
        return handler.execute(resolved, context)
    }

    // Переопределение по зоне: поля из zones[zone] заменяют поля базового действия
    private fun resolve(action: ActionConfig, zone: String): ActionConfig {
        val zoneAction = action.zones?.let { it[zone] ?: it[ZONE_DEFAULT_KEY] }
        return if (zoneAction != null) action.overriddenBy(zoneAction) else action
    }
}
