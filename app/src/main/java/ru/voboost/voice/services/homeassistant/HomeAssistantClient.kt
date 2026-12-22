package ru.voboost.voice.services.homeassistant

import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonParser
import com.google.gson.annotations.SerializedName
import ru.voboost.voice.config.ExternalStoragePaths
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/**
 * Клиент Home Assistant (REST API) для декларативных действий ha_query / ha_service
 * и условия requires.ha_states.
 *
 * Настройки — внешний файл [CONFIG_FILE] в [ExternalStoragePaths.baseDir]
 * (/storage/emulated/0/Android/data/ru.voboost.voice/files/homeassistant.json):
 * {
 *   "url": "https://ha.example.org",
 *   "token": "<long-lived access token>",
 *   "timeout_ms": 4000,
 *   "entities": {
 *     "gate": "cover.car_gates",
 *     "porch_light": "light.sw_light_hallway_2",
 *     "car": "person.car"
 *   }
 * }
 *
 * В config.json команды ссылаются на алиасы ("entity": "gate"), а не на entity_id,
 * поэтому смена сущности в HA не требует пересборки APK.
 */
class HomeAssistantClient {

    private data class Config(@SerializedName("url") val url: String? = null,
                              @SerializedName("token") val token: String? = null,
                              @SerializedName("timeout_ms") val timeoutMs: Long? = null,
                              @SerializedName("entities") val entities: Map<String, String>? = null)

    private val gson = Gson()
    @Volatile
    private var config: Config? = null
    private val stateCache = ConcurrentHashMap<String, Pair<String, Long>>()

    /** Загруженная конфигурация; null — файла нет/невалиден (перечитывается при следующем вызове) */
    private fun config(): Config? {
        config?.let { return it }
        val loaded = loadConfig() ?: return null
        config = loaded
        return loaded
    }

    private fun loadConfig(): Config? {
        val file = File(ExternalStoragePaths.baseDir, CONFIG_FILE)
        if (!file.exists()) {
            Log.w(TAG, "No $CONFIG_FILE: ${file.absolutePath}")
            return null
        }
        return try {
            val c = gson.fromJson(file.readText(), Config::class.java)
            if (c?.url.isNullOrBlank() || c.token.isNullOrBlank() || c.entities.isNullOrEmpty()) {
                Log.e(TAG, "Invalid $CONFIG_FILE: url/token/entities required")
                null
            }
            else c
        }
        catch (e: Exception) {
            Log.e(TAG, "Failed to parse $CONFIG_FILE", e)
            null
        }
    }

    /** entity_id по алиасу из homeassistant.json */
    private fun resolve(alias: String): String? {
        val entities = config()?.entities ?: return null
        return entities[alias]?.takeIf { it.isNotBlank() }
               ?: run {
                   Log.e(TAG, "Unknown entity alias '$alias'")
                   null
               }
    }

    /**
     * Текущее состояние сущности (GET /api/states/{entity_id}), например "closed", "on".
     * null — нет связи/ошибка/неизвестный алиас.
     */
    fun state(alias: String): String? {
        val cfg = config() ?: return null
        val entityId = resolve(alias) ?: return null
        val now = System.currentTimeMillis()
        stateCache[entityId]?.let { (value, at) ->
            if (now - at < CACHE_TTL_MS) return value
        }
        val body = request("GET", "${baseUrl(cfg)}/api/states/$entityId", cfg, null) ?: return null
        val value = try {
            JsonParser.parseString(body).asJsonObject.get("state")?.takeIf { it.isJsonPrimitive }?.asString
        }
        catch (e: Exception) {
            Log.e(TAG, "Bad state response for $entityId", e)
            null
        } ?: return null
        stateCache[entityId] = value to now
        Log.d(TAG, "state $entityId = $value")
        return value
    }

    /**
     * Вызов сервиса (POST /api/services/{domain}/{service}, тело {"entity_id": ...}).
     * domain можно не задавать, если он совпадает с доменом entity_id (cover.*, light.* и т.п.).
     */
    fun callService(alias: String, domain: String?, service: String): Boolean {
        val cfg = config() ?: return false
        val entityId = resolve(alias) ?: return false
        val svc = service.takeIf { it.isNotBlank() } ?: return false
        val dom = domain?.takeIf { it.isNotBlank() } ?: entityId.substringBefore('.', "")
        if (dom.isEmpty()) {
            Log.e(TAG, "Cannot determine domain for $entityId")
            return false
        }
        val payload = gson.toJson(mapOf("entity_id" to entityId))
        val ok = request("POST", "${baseUrl(cfg)}/api/services/$dom/$svc", cfg, payload) != null
        if (ok) {
            stateCache.remove(entityId)
            Log.i(TAG, "service $dom.$svc -> $entityId: ok")
        }
        return ok
    }

    private fun baseUrl(cfg: Config): String = cfg.url!!.trimEnd('/')

    private fun request(method: String, url: String, cfg: Config, body: String?): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = URL(url).openConnection() as HttpURLConnection
            conn.requestMethod = method
            conn.connectTimeout = (cfg.timeoutMs ?: DEFAULT_TIMEOUT_MS).toInt()
            conn.readTimeout = (cfg.timeoutMs ?: DEFAULT_TIMEOUT_MS).toInt()
            conn.setRequestProperty("Authorization", "Bearer ${cfg.token}")
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Accept", "application/json")
            if (body != null) {
                conn.doOutput = true
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                Log.e(TAG, "$method $url -> HTTP $code: ${text.take(200)}")
                null
            }
            else text
        }
        catch (e: Exception) {
            Log.e(TAG, "$method $url failed: ${e.javaClass.simpleName}: ${e.message}")
            null
        }
        finally {
            conn?.disconnect()
        }
    }

    companion object {
        const val TAG = "HomeAssistant"
        const val CONFIG_FILE = "homeassistant.json"
        private const val DEFAULT_TIMEOUT_MS = 4000L
        // Короткий кэш состояния: requires проверяется до переспроса и снова перед выполнением
        private const val CACHE_TTL_MS = 1500L
    }
}
