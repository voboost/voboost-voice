package ru.voboost.voice.nlu.slots

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * Лексикон разбора фраз по слотам (lexicon.json).
 * Тот же файл использует Python-стенд scripts/nlu_bench — логика должна совпадать с nlu.py.
 *
 * Слово сопоставляется с основой (префиксом); запись "=слово" — точное совпадение.
 * Побеждает самая длинная подходящая основа.
 */
class SlotLexicon(json: String) {

    enum class Kind { CONCEPT, VERB, POSITION, IMPLICIT, NEGATION, QUESTION }

    data class Entry(val kind: Kind, val name: String, val implies: String? = null)

    data class ObjectRule(val objectName: String,
                          val all: List<String>,
                          val any: List<String>?,
                          val position: String?)

    data class QueryRule(val command: String, val all: List<String>, val any: List<String>?)

    /** commands: действие -> id команды или (позиция -> id команды) */
    data class Frame(val actions: Map<String, String>,
                     val conceptActions: Map<String, String>,
                     val actionModifiers: Map<String, Map<String, String>>,
                     val commands: Map<String, Any>,
                     val defaultAction: String?,
                     val unsupported: Boolean,
                     /** место меняет предмет: обдув лобового + "заднего" -> обогрев заднего стекла */
                     val positionRedirect: Map<String, String>,
                     /** место из фразы задаёт зону команды ("подогрей пассажиру") */
                     val positionZone: Boolean,
                     /** уровень 1..3 из фразы ("на минимум", "на два") */
                     val levels: Boolean)

    /** Контекст между фразами (секция "dialog") */
    data class Dialog(val undoTriggers: Set<String>,
                      val undoAllowed: Set<String>,
                      val repeatTriggers: Set<String>,
                      val repeatAllowed: Set<String>,
                      val correctionWords: Set<String>,
                      /** команда -> обратная для отмены */
                      val inverse: Map<String, String>,
                      /** команды, которые отменяются восстановлением снимка климата */
                      val restoreSnapshot: Set<String>)

    val fillers: Set<String>
    val splitWords: Set<String>
    val genericVerbs: Set<String>
    val politePhrases: List<String>
    val inheritable: Set<String>
    val objects: List<ObjectRule>
    val frames: Map<String, Frame>
    val queries: List<QueryRule>
    val checkVerbs: Set<String>
    val verbEndings: List<String>
    val verbRejectEndings: List<String>
    val stopWords: Set<String>
    val negationTargets: Set<String>
    val multiwordImplicit: List<Pair<String, String>>
    val dialog: Dialog

    private val exact = HashMap<String, Entry>()
    private val prefix = HashMap<String, Entry>()
    private val maxPrefix: Int

    init {
        val root = JsonParser.parseString(json).asJsonObject
        fillers = root.strings("fillers").toSet()
        splitWords = root.strings("split_words").toSet()
        genericVerbs = (root.stringsOrNull("generic_verbs") ?: listOf("on", "open", "want")).toSet()
        politePhrases = (root.stringsOrNull("polite_phrases") ?: emptyList()).sortedByDescending { it.length }
        inheritable = (root.stringsOrNull("inheritable_concepts") ?: emptyList()).toSet()
        stopWords = (root.stringsOrNull("stop_words") ?: emptyList()).toSet()
        negationTargets = (root.stringsOrNull("negation_targets") ?: emptyList()).map { it.removePrefix("=") }.toSet()

        val forms = root.getAsJsonObject("verb_forms")
        checkVerbs = forms?.stringsOrNull("check_verbs")?.toSet() ?: emptySet()
        verbEndings = forms?.stringsOrNull("endings") ?: emptyList()
        verbRejectEndings = forms?.stringsOrNull("reject_endings") ?: emptyList()

        for ((name, stems) in root.getAsJsonObject("concepts").entrySet()) {
            stems.asJsonArray.forEach { add(it.asString, Entry(Kind.CONCEPT, name)) }
        }
        for ((name, spec) in root.getAsJsonObject("verbs").entrySet()) {
            if (spec.isJsonObject) {
                val obj = spec.asJsonObject
                val asVerb = obj.get("as")?.asString ?: name
                val implies = obj.get("implies")?.asString
                obj.getAsJsonArray("stems").forEach { add(it.asString, Entry(Kind.VERB, asVerb, implies)) }
            }
            else {
                spec.asJsonArray.forEach { add(it.asString, Entry(Kind.VERB, name)) }
            }
        }
        for ((name, stems) in root.getAsJsonObject("positions").entrySet()) {
            stems.asJsonArray.forEach { add(it.asString, Entry(Kind.POSITION, name)) }
        }
        val multiword = mutableListOf<Pair<String, String>>()
        for ((command, stems) in root.getAsJsonObject("implicit").entrySet()) {
            for (stem in stems.asJsonArray.map { it.asString }) {
                if (' ' in stem) multiword += stem to command
                else add(stem, Entry(Kind.IMPLICIT, command))
            }
        }
        multiwordImplicit = multiword
        root.strings("negations").forEach { add(it, Entry(Kind.NEGATION, "neg")) }
        root.strings("question_words").forEach { add(it, Entry(Kind.QUESTION, "q")) }
        maxPrefix = prefix.keys.maxOf { it.length }

        queries = root.getAsJsonArray("queries").map { it.asJsonObject }.map {
            QueryRule(it.get("command").asString, it.stringsOrNull("all") ?: emptyList(), it.stringsOrNull("any"))
        }
        objects = root.getAsJsonArray("objects").map { it.asJsonObject }.map {
            ObjectRule(it.get("object").asString,
                       it.stringsOrNull("all") ?: emptyList(),
                       it.stringsOrNull("any"),
                       it.get("position")?.asString)
        }
        frames = root.getAsJsonObject("frames").entrySet().associate { (name, value) ->
            name to parseFrame(value.asJsonObject)
        }
        val d = root.getAsJsonObject("dialog") ?: JsonObject()
        val undoTriggers = d.strings("undo_triggers").toSet()
        val repeatTriggers = d.strings("repeat_triggers").toSet()
        dialog = Dialog(undoTriggers = undoTriggers,
                        undoAllowed = d.strings("undo_allowed").toSet() + undoTriggers,
                        repeatTriggers = repeatTriggers,
                        repeatAllowed = d.strings("repeat_allowed").toSet() + repeatTriggers,
                        correctionWords = d.strings("correction_words").toSet(),
                        inverse = d.getAsJsonObject("inverse")?.stringMap() ?: emptyMap(),
                        restoreSnapshot = d.strings("restore_snapshot").toSet())
    }

    private fun add(stem: String, entry: Entry) {
        if (stem.startsWith("=")) exact[stem.substring(1)] = entry else prefix[stem] = entry
    }

    fun lookup(token: String): Entry? {
        exact[token]?.let { return it }
        for (k in minOf(token.length, maxPrefix) downTo 2) {
            prefix[token.substring(0, k)]?.let { return it }
        }
        return null
    }

    fun isExactWord(token: String): Boolean = token in exact

    /** Повелительное наклонение или инфинитив: "открой", "закрыть" — да; "закрываются", "открытый" — нет */
    fun isCommandVerbForm(token: String, verb: String): Boolean {
        if (verb !in checkVerbs || token in exact) return true
        if (verbRejectEndings.any { token.endsWith(it) }) return false
        return verbEndings.any { token.endsWith(it) }
    }

    fun endsLikeVerb(token: String): Boolean = verbEndings.any { token.endsWith(it) }

    private fun parseFrame(obj: JsonObject): Frame {
        val commands = LinkedHashMap<String, Any>()
        obj.getAsJsonObject("commands")?.entrySet()?.forEach { (action, value) ->
            commands[action] = if (value.isJsonObject) value.asJsonObject.stringMap() else value.asString
        }
        val modifiers = LinkedHashMap<String, Map<String, String>>()
        obj.getAsJsonObject("action_modifiers")?.entrySet()?.forEach { (concept, mapping) ->
            modifiers[concept] = mapping.asJsonObject.stringMap()
        }
        return Frame(actions = obj.getAsJsonObject("actions")?.stringMap() ?: emptyMap(),
                     conceptActions = obj.getAsJsonObject("concept_actions")?.stringMap() ?: emptyMap(),
                     actionModifiers = modifiers,
                     commands = commands,
                     defaultAction = obj.get("default")?.asString,
                     unsupported = obj.get("unsupported")?.asBoolean ?: false,
                     positionRedirect = obj.getAsJsonObject("position_redirect")?.stringMap() ?: emptyMap(),
                     positionZone = obj.get("position_zone")?.asBoolean ?: false,
                     levels = obj.get("levels")?.asBoolean ?: false)
    }

    private fun JsonObject.strings(key: String): List<String> = stringsOrNull(key) ?: emptyList()

    private fun JsonObject.stringsOrNull(key: String): List<String>? =
        (get(key) as? JsonArray)?.map(JsonElement::getAsString)

    private fun JsonObject.stringMap(): Map<String, String> =
        entrySet().associateTo(LinkedHashMap()) { (k, v) -> k to v.asString }
}
