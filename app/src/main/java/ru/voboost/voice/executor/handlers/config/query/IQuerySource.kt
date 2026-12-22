package ru.voboost.voice.executor.handlers.config.query

import android.util.Log
import ru.voboost.voice.config.ActionConfig
import ru.voboost.voice.executor.handlers.config.ConfigActionHandler.Companion.TAG

/** Источник значений для "query": [source] — значение поля "source" в config.json */
interface IQuerySource {
    val source: String

    /** Параметры ответа или null, если данных нет */
    fun read(action: ActionConfig): Map<String, String>?
}

/** Одно число в параметр {param} */
class NumberSource(override val source: String,
                   private val readRaw: (ActionConfig) -> Number?) : IQuerySource {

    override fun read(action: ActionConfig): Map<String, String>? {
        val value = readRaw(action)?.let { formatRaw(it.toDouble(), action) } ?: return null
        return mapOf((action.param ?: "value") to value)
    }
}

/** Поля объекта CanBus: "field" + "param" или "fields" (параметр -> поле) */
class FieldsSource<T : Any>(override val source: String,
                            private val readers: Map<String, (T) -> Number>,
                            private val readObject: () -> T?) : IQuerySource {

    override fun read(action: ActionConfig): Map<String, String>? {
        val data = readObject() ?: return null
        val fields = action.fields ?: mapOf((action.param ?: "value") to (action.field ?: return null))
        return fields.mapValues { (_, field) ->
            val reader = readers[field] ?: return null.also { Log.e(TAG, "Unknown field $source.$field") }
            formatRaw(reader(data).toDouble(), action) ?: return null
        }
    }
}

class TextSource(override val source: String,
                 private val readTexts: () -> Map<String, String>) : IQuerySource {

    override fun read(action: ActionConfig): Map<String, String> = readTexts()
}

/** raw * scale + offset; null — raw из списка invalid (нет данных) */
internal fun formatRaw(raw: Double, action: ActionConfig): String? {
    if (action.invalid?.contains(raw.toInt()) == true) {
        Log.w(TAG, "Query ${action.source}: no data ($raw)")
        return null
    }
    val scaled = raw * (action.scale ?: 1.0) + (action.offset ?: 0.0)
    val value = if (action.round == true) Math.round(scaled).toDouble() else scaled
    return if (value % 1.0 == 0.0) value.toLong().toString() else "%.1f".format(value)
}
