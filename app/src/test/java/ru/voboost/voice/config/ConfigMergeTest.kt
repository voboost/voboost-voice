package ru.voboost.voice.config

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Глубокий мерж конфига: вшитый база + частичный внешний override.
 */
class ConfigMergeTest {

    private fun obj(json: String): JsonObject = JsonParser.parseString(json).asJsonObject

    @Test
    fun nestedOverrideKeepsBaseFields() {
        val base = obj("""{"activation":{"context_ms":8000,"button_only":true,"keyword":"привет"}}""")
        val override = obj("""{"activation":{"context_ms":10000}}""")
        val act = ConfigMerge.merge(base, override).getAsJsonObject("activation")
        assertEquals(10000L, act.get("context_ms").asLong)
        assertEquals(true, act.get("button_only").asBoolean)
        assertEquals("привет", act.get("keyword").asString)
    }

    @Test
    fun arrayReplacedWholesale() {
        val base = obj("""{"keywords":["a","b","c"]}""")
        val override = obj("""{"keywords":["x"]}""")
        val arr = ConfigMerge.merge(base, override).getAsJsonArray("keywords")
        assertEquals(1, arr.size())
        assertEquals("x", arr[0].asString)
    }

    @Test
    fun nullSkippedKeepsBase() {
        val base = obj("""{"activation":{"context_ms":8000}}""")
        val override = obj("""{"activation":{"context_ms":null}}""")
        val merged = ConfigMerge.merge(base, override)
        assertEquals(8000L, merged.getAsJsonObject("activation").get("context_ms").asLong)
    }

    @Test
    fun newKeyAdded() {
        val merged = ConfigMerge.merge(obj("""{"a":1}"""), obj("""{"b":2}"""))
        assertEquals(1, merged.get("a").asInt)
        assertEquals(2, merged.get("b").asInt)
    }

    @Test
    fun baseNotMutated() {
        val base = obj("""{"activation":{"context_ms":8000}}""")
        ConfigMerge.merge(base, obj("""{"activation":{"context_ms":10000}}"""))
        assertEquals(8000L, base.getAsJsonObject("activation").get("context_ms").asLong)
    }

    @Test
    fun emptyOverrideKeepsBase() {
        val base = obj("""{"activation":{"context_ms":8000},"speech":{"offline":{"enabled":true}}}""")
        assertEquals(base, ConfigMerge.merge(base, obj("{}")))
    }
}
