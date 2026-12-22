package ru.voboost.voice.executor.handlers.config.actions

import android.util.Log
import ru.voboost.voice.config.ActionConfig
import ru.voboost.voice.executor.handlers.config.ActionContext
import ru.voboost.voice.executor.handlers.config.ConfigActionHandler.Companion.TAG
import ru.voboost.voice.executor.handlers.config.IActionHandler
import ru.voboost.voice.executor.handlers.config.query.IQuerySource

/** Чтение значения в параметры ответа; что читать — [IQuerySource] по полю "source" */
class QueryAction(sources: List<IQuerySource>) : IActionHandler {

    override val type = "query"

    private val bySource = sources.associateBy { it.source }

    init {
        require(bySource.size == sources.size) { "Duplicate query sources: ${sources.map { it.source }}" }
    }

    override fun execute(action: ActionConfig, context: ActionContext): Boolean {
        val source = bySource[action.source]
                     ?: return false.also { Log.e(TAG, "Unknown query source: ${action.source}") }
        val values = source.read(action) ?: return false
        Log.d(TAG, "Query ${action.source}: $values")
        context.params.putAll(values)
        return true
    }
}
