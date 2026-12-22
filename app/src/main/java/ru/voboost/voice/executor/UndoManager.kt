package ru.voboost.voice.executor

import android.util.Log
import com.qinggan.canbus.AirConditionState
import ru.voboost.voice.config.ConfigManager
import ru.voboost.voice.executor.handlers.CommandResult
import ru.voboost.voice.nlu.slots.SlotLexicon
import ru.voboost.voice.services.canbus.CanBusServiceManager

/**
 * Отмена последней выполненной фразы ("ой не надо", "нет пассажирское").
 *
 * Помнит команды последней фразы (одинаковый batchId). Отмена:
 *  - команда с обратной (lexicon.json dialog.inverse: window_open -> window_close) — выполняется обратная;
 *  - температура / вентилятор (dialog.restore_snapshot) — восстанавливается снимок климата до фразы.
 */
class UndoManager(private val dialog: SlotLexicon.Dialog,
                  private val configManager: ConfigManager,
                  private val canBusManager: CanBusServiceManager) {

    companion object {
        const val TAG = "UndoManager"
    }

    private class ClimateSnapshot(val leftTemp: Float, val rightTemp: Float, val blower: Int)

    private var batchId = Long.MIN_VALUE
    private val executed = mutableListOf<CommandData>()
    private var snapshot: ClimateSnapshot? = null

    /** Вызывается перед выполнением команды: новая фраза — новая история, снимок климата при необходимости */
    @Synchronized
    fun beforeExecute(command: CommandData) {
        if (command.batchId != batchId) {
            batchId = command.batchId
            executed.clear()
            snapshot = null
        }
        if (snapshot == null && command.data.id in dialog.restoreSnapshot) {
            snapshot = canBusManager.getAirCondition()?.let {
                ClimateSnapshot(it.airLeftTemperature, it.airRightTemperature, it.airWindSpeed)
            }
            Log.d(TAG, "Climate snapshot: left=${snapshot?.leftTemp}, right=${snapshot?.rightTemp}, blower=${snapshot?.blower}")
        }
    }

    @Synchronized
    fun recordExecuted(command: CommandData) {
        executed += command
    }

    /**
     * Отменить команды последней фразы (в обратном порядке).
     * @param execute выполнение обратной команды (без записи в историю)
     */
    @Synchronized
    fun undo(execute: (CommandData) -> CommandResult): CommandResult {
        if (executed.isEmpty()) {
            Log.i(TAG, "Nothing to undo")
            return CommandResult(false)
        }
        var undone = false
        for (command in executed.reversed()) {
            val inverseId = dialog.inverse[command.data.id]
            val inverse = inverseId?.let { configManager.getCommandById(it) }
            when {
                inverse != null -> {
                    Log.i(TAG, "Undo ${command.data.id} -> $inverseId")
                    undone = execute(command.copy(data = inverse)).result || undone
                }
                command.data.id in dialog.restoreSnapshot -> {
                    undone = restoreClimate() || undone
                }
                else -> Log.w(TAG, "Cannot undo ${command.data.id}")
            }
        }
        executed.clear()
        snapshot = null
        batchId = Long.MIN_VALUE
        return CommandResult(undone)
    }

    private fun restoreClimate(): Boolean {
        val s = snapshot ?: return false
        snapshot = null // температура и вентилятор восстанавливаются один раз на фразу
        Log.i(TAG, "Restore climate: left=${s.leftTemp}, right=${s.rightTemp}, blower=${s.blower}")
        val left = canBusManager.setAirConditionState(AirConditionState.AC_LEFT_TEMP, (s.leftTemp * 10).toInt())
        val right = canBusManager.setAirConditionState(AirConditionState.AC_RIGHT_TEMP, (s.rightTemp * 10).toInt())
        val blower = s.blower <= 0 || canBusManager.setAirConditionState(AirConditionState.AC_BLOWER, s.blower)
        return left && right && blower
    }
}
