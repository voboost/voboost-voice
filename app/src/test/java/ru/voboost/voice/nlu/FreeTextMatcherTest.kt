package ru.voboost.voice.nlu

import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import ru.voboost.voice.config.AppConfig
import java.io.File

class FreeTextMatcherTest {

    // navigate_to может быть выключена в конфиге — тест проверяет разбор шаблонов, поэтому включаем её
    private val matcher = FreeTextMatcher(
        Gson().fromJson(File("src/main/assets/config.json").readText(), AppConfig::class.java).commands
            .map { if (it.id == "navigate_to") it.copy(enabled = true) else it })

    private fun place(text: String): String? =
        matcher.match(text)?.takeIf { it.command.id == "navigate_to" }?.params?.get("place")

    @Test
    fun routeWithPreposition() {
        assertEquals("улицы ленина 5", place("Проложи маршрут до улицы Ленина 5"))
        assertEquals("аэропорт шереметьево", place("построй маршрут в аэропорт Шереметьево"))
        assertEquals("ашан", place("маршрут к ашан"))
        assertEquals("работу", place("поехали на работу"))
    }

    @Test
    fun routeWithoutPreposition() {
        assertEquals("красная площадь", place("проложи маршрут красная площадь"))
        assertEquals("дома", place("построй маршрут до дома"))
    }

    @Test
    fun addressWordsDoNotBecomeCommands() {
        // "мойка" в адресе — не режим мойки
        assertEquals("автомойки на садовой", place("проложи маршрут до автомойки на садовой"))
    }

    @Test
    fun otherPhrasesAreNotRoutes() {
        assertNull(matcher.match("едем на мойку"))
        assertNull(matcher.match("включи режим мойки"))
        assertNull(matcher.match("проложи маршрут"))
    }
}
