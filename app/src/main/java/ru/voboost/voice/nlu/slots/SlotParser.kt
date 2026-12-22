package ru.voboost.voice.nlu.slots

/**
 * Разбор фразы по слотам: действие / объект / место / значение -> id команды из config.json.
 *
 * - несколько команд в одной фразе: "закрой окно и включи обдув", "закрой багажник заблокируй двери"
 * - наследование: "открой окно водителя и пассажира", "включи подогрев сиденья и руля"
 * - отрицания: "не открывай окно", "только не печку"
 * - уточнение: "окно" / "включи" -> CLARIFY; посторонние темы ("включи музыку") -> UNSUPPORTED
 *
 * Порт scripts/nlu_bench/nlu.py (SlotParser) — поведение проверяется SlotNluParityTest.
 */
class SlotParser(private val lex: SlotLexicon) {

    enum class Status { OK, CLARIFY, NONE, NEGATION, UNSUPPORTED }

    /** Распознанная команда; segment — часть фразы, к которой она относится (для handler'ов) */
    /** params: "zone" — место из фразы ("front_right"), "level" — уровень "1".."3" */
    data class SlotCommand(val id: String,
                           val temp: Double?,
                           val segment: String,
                           val params: Map<String, String> = emptyMap())

    /** Контекст разбора: последний предмет, действие, признаки и место (для следующей фразы) */
    data class State(val objectName: String?,
                     val verbs: List<String>,
                     val concepts: Set<String>,
                     val positions: Set<String>)

    data class Result(val commands: List<SlotCommand>,
                      val status: Status,
                      /** Хотя бы одна часть фразы содержала слова предметной области */
                      val hasDomainWords: Boolean,
                      val trace: String,
                      val state: State? = null)

    private class Segment(val tokens: List<String>) {
        var verbs = mutableListOf<String>()
        val concepts = mutableSetOf<String>()
        var positions = mutableSetOf<String>()
        val numbers = mutableListOf<Double>()
        val implicit = mutableListOf<String>()
        var negation = false
        var question = false
        var unknown = 0
        var pluralWindow = false

        fun isEmpty() = verbs.isEmpty() && concepts.isEmpty() && positions.isEmpty() &&
                        numbers.isEmpty() && implicit.isEmpty()
    }

    private sealed class Outcome {
        data class Command(val id: String, val temp: Double?,
                           val params: Map<String, String> = emptyMap()) : Outcome()
        object Clarify : Outcome()
        object Unsupported : Outcome()
        object Nothing : Outcome()
    }

    companion object {
        private val PLURAL_WINDOW = setOf("окна", "окон", "окнами", "стекла", "стекол", "окошки", "окошек", "стеклами")
        private val GENITIVE_PREPOSITIONS = setOf("из", "у", "от", "для", "со", "без", "возле", "около")
        private val MODIFIER_PRIORITY = listOf("max", "up", "down", "warmer", "colder")
        private const val NEGATION_SCOPE = 2
        private val BEHIND_POSITIONS = mapOf("driver" to listOf("rear", "left"), "passenger" to listOf("rear", "right"))
        private val POSITION_FALLBACK = mapOf("rear_left" to listOf("rear_left", "rear"),
                                              "rear_right" to listOf("rear_right", "rear"))
        private val POSITION_ZONE = mapOf("driver" to "front_left", "passenger" to "front_right",
                                          "rear_left" to "second_left", "rear_right" to "second_right")
    }

    /** @param seed контекст прошлой фразы ("и руля", "а теперь закрой") */
    fun parse(text: String, seed: State? = null): Result {
        var joined = " " + TextNormalizer.normalize(text).joinToString(" ") + " "
        for (phrase in lex.politePhrases) { // "не могли бы вы" — не отрицание
            joined = joined.replace(" $phrase ", " ")
        }
        val tokens = joined.split(' ').filter { it.isNotEmpty() }
        val segments = split(tokens).flatMap { splitByVerbs(it) }

        val commands = mutableListOf<SlotCommand>()
        val trace = mutableListOf<String>()
        var prevObject: String? = seed?.objectName
        var prevVerbs: List<String> = seed?.verbs ?: emptyList()
        var prevConcepts: Set<String> = seed?.concepts ?: emptySet()
        var prevPositions: Set<String> = seed?.positions ?: emptySet()
        var clarify = false
        var negated = false
        var unsupported = false

        for (segTokens in segments) {
            val seg = annotate(segTokens)
            val segText = segTokens.joinToString(" ")
            if (seg.negation) {
                negated = true
                trace += "[$segText] -> NEG"
                continue
            }
            if (seg.isEmpty()) continue
            // наследование глагола из предыдущей части ("открой окно водителя и пассажира")
            if (seg.verbs.isEmpty() && prevVerbs.isNotEmpty() && seg.implicit.isEmpty()) {
                seg.verbs = prevVerbs.toMutableList()
            }
            val (outcome, obj) = resolve(seg, prevObject, prevConcepts, prevPositions)
            trace += "[$segText] v=${seg.verbs} c=${seg.concepts.sorted()} p=${seg.positions.sorted()} -> $obj:$outcome"
            when (outcome) {
                is Outcome.Clarify -> clarify = true
                is Outcome.Unsupported -> unsupported = true
                is Outcome.Command -> if (commands.lastOrNull()?.id != outcome.id) {
                    commands += SlotCommand(outcome.id, outcome.temp, segText, outcome.params)
                }
                is Outcome.Nothing -> {}
            }
            if (obj != null) {
                prevObject = obj
                prevConcepts = seg.concepts.toSet()
                prevPositions = seg.positions.toSet()
            }
            if (seg.verbs.isNotEmpty()) prevVerbs = seg.verbs.toList()
        }

        val status = when {
            commands.isNotEmpty() -> Status.OK
            negated -> Status.NEGATION
            clarify -> Status.CLARIFY
            unsupported -> Status.UNSUPPORTED
            else -> Status.NONE
        }
        return Result(commands, status, trace.isNotEmpty(), trace.joinToString(" | "),
                      State(prevObject, prevVerbs, prevConcepts, prevPositions))
    }

    // ---------- split / annotate

    private fun split(tokens: List<String>): List<List<String>> {
        val segments = mutableListOf<List<String>>()
        var current = mutableListOf<String>()
        for (t in tokens) {
            if (t in lex.splitWords) {
                if (current.isNotEmpty()) segments += current
                current = mutableListOf()
            }
            else {
                current += t
            }
        }
        if (current.isNotEmpty()) segments += current
        return segments
    }

    /** "закрой багажник заблокируй двери" -> две части: новый глагол после глагола и предмета */
    private fun splitByVerbs(tokens: List<String>): List<List<String>> {
        val parts = mutableListOf<List<String>>()
        var current = mutableListOf<String>()
        var seenVerb = false
        var seenObject = false
        for (t in tokens) {
            val entry = if (t in lex.fillers) null else lex.lookup(t)
            val isVerb = entry != null && entry.kind == SlotLexicon.Kind.VERB &&
                         entry.name in lex.checkVerbs && lex.isCommandVerbForm(t, entry.name)
            if (isVerb && seenVerb && seenObject) {
                parts += current
                current = mutableListOf()
                seenObject = false
            }
            if (isVerb) seenVerb = true
            else if (entry != null && entry.kind == SlotLexicon.Kind.CONCEPT) seenObject = true
            current += t
        }
        if (current.isNotEmpty()) parts += current
        return parts
    }

    private fun annotate(tokens: List<String>): Segment {
        val seg = Segment(tokens)
        val segText = tokens.joinToString(" ")
        for ((phrase, command) in lex.multiwordImplicit) {
            if (segText.contains(phrase)) {
                seg.implicit += command
                seg.concepts += "implicit_$command"
            }
        }
        var prevToken = ""
        var negationWindow = 0 // "не" действует на 2 следующих слова
        for (t in tokens) {
            if (t in lex.negationTargets && negationWindow > 0) seg.negation = true
            if (t in lex.fillers) {
                negationWindow--
                continue
            }
            if (TextNormalizer.isNumber(t)) {
                seg.numbers += t.toDouble()
                prevToken = t
                negationWindow--
                continue
            }
            var entry = lex.lookup(t)
            if (entry != null && entry.kind == SlotLexicon.Kind.VERB && !lex.isCommandVerbForm(t, entry.name)) {
                entry = null // "закрываются", "открытый" — не команда
            }
            if (entry == null) {
                if (t.length >= 3 && t !in lex.stopWords) {
                    seg.unknown++
                    // "не бери ..." — незнакомый глагол в повелительной форме после "не"
                    if (negationWindow > 0 && lex.endsLikeVerb(t)) seg.negation = true
                }
                prevToken = t
                negationWindow--
                continue
            }
            if (entry.kind == SlotLexicon.Kind.NEGATION) {
                negationWindow = NEGATION_SCOPE
                prevToken = t
                continue
            }
            if ((entry.kind == SlotLexicon.Kind.VERB || entry.kind == SlotLexicon.Kind.CONCEPT) && negationWindow > 0) {
                seg.negation = true // "не открывай", "только не печку"
            }
            negationWindow--
            when (entry.kind) {
                SlotLexicon.Kind.CONCEPT -> {
                    seg.concepts += entry.name
                    if ((entry.name == "windshield" || entry.name == "glass") && (prevToken == "на" || prevToken == "в")) {
                        seg.concepts += "to_windshield"
                    }
                    // "открой окна" — все окна; "дует из окна" — родительный падеж, одно окно
                    if ((entry.name == "window" || entry.name == "glass") && t in PLURAL_WINDOW &&
                        prevToken !in GENITIVE_PREPOSITIONS) {
                        seg.pluralWindow = true
                    }
                }
                SlotLexicon.Kind.VERB -> {
                    seg.verbs += entry.name
                    entry.implies?.let { seg.concepts += it }
                }
                SlotLexicon.Kind.POSITION -> {
                    // "окно за водителем" — заднее левое, "за пассажиром" — заднее правое
                    val behind = BEHIND_POSITIONS[entry.name]
                    if (prevToken == "за" && behind != null) seg.positions += behind else seg.positions += entry.name
                }
                SlotLexicon.Kind.IMPLICIT -> {
                    seg.implicit += entry.name
                    seg.concepts += "implicit_${entry.name}"
                }
                SlotLexicon.Kind.QUESTION -> seg.question = true
                SlotLexicon.Kind.NEGATION -> {}
            }
            prevToken = t
        }
        // концепты, производные от глаголов (нужны правилам objects)
        if ("lock" in seg.verbs) seg.concepts += "lock_verb"
        if ("unlock" in seg.verbs) seg.concepts += "unlock_verb"
        if ("air_out" in seg.verbs) seg.concepts += "air_out_word"
        if ("warmer" in seg.verbs) seg.concepts += "warmer_word"
        if ("colder" in seg.verbs) seg.concepts += "colder_word"
        if (seg.numbers.isNotEmpty()) seg.concepts += "number"
        return seg
    }

    // ---------- resolve

    private fun matchObject(concepts: Set<String>, positions: Set<String>): String? =
        lex.objects.firstOrNull { rule ->
            rule.all.all { it in concepts } &&
            (rule.any == null || rule.any.any { it in concepts }) &&
            (rule.position == null || rule.position in positions)
        }?.objectName

    private fun resolve(seg: Segment, prevObject: String?, prevConcepts: Set<String>,
                        prevPositions: Set<String>): Pair<Outcome, String?> {
        val concepts = seg.concepts

        if (seg.question) {
            lex.queries.firstOrNull { q ->
                q.all.all { it in concepts } && (q.any == null || q.any.any { it in concepts })
            }?.let { return Outcome.Command(it.command, null) to null }
        }
        if ("call" in seg.verbs) return Outcome.Command("phone_call_contact", null) to null

        var obj = matchObject(concepts, seg.positions)
        if (obj == null && ("help" in seg.implicit || "help" in concepts)) {
            return Outcome.Command("help", null) to null
        }
        if (obj == null && seg.implicit.isNotEmpty()) return Outcome.Command(seg.implicit[0], null) to null
        if (obj == null && prevObject != null &&
            (seg.positions.isNotEmpty() || seg.numbers.isNotEmpty() || seg.verbs.isNotEmpty())) {
            // наследуем только признаки ("подогрев"), а не сам предмет ("руль")
            val merged = matchObject(concepts + (prevConcepts intersect lex.inheritable), seg.positions)
            obj = if (merged != null && merged != prevObject && concepts.isNotEmpty()) merged else prevObject
            // тот же предмет без своего места — место тоже наследуется ("окно пассажира ... а теперь закрой")
            if (obj == prevObject && seg.positions.isEmpty()) seg.positions = prevPositions.toMutableSet()
        }
        if (obj == null && seg.numbers.isNotEmpty()) obj = "temperature"
        if (obj == null) {
            // "включи" — уточнить; "включи музыку" — неизвестный предмет, не умеем
            return when {
                seg.verbs.isNotEmpty() && seg.unknown == 0 -> Outcome.Clarify
                // обрывок без глагола ("и сзади", "и руля") без контекста — уточнить
                seg.verbs.isEmpty() && (seg.positions.isNotEmpty() || seg.concepts.isNotEmpty()) &&
                seg.unknown == 0 -> Outcome.Clarify
                seg.verbs.isNotEmpty() -> Outcome.Unsupported
                else -> Outcome.Nothing
            } to null
        }

        lex.frames[obj]?.positionRedirect?.entries?.firstOrNull { it.key in seg.positions }?.let { obj = it.value }
        val frame = lex.frames[obj] ?: return Outcome.Nothing to null
        if (frame.unsupported) return Outcome.Unsupported to null // "включи ближний свет фар"
        val action = action(seg, frame)
            // "окно" — уточнить; "я вчера окна дома мыл" — разговор, не команда
            ?: return (if (seg.unknown <= 1) Outcome.Clarify else Outcome.Unsupported) to obj
        val commands = frame.commands[action] ?: return Outcome.Clarify to obj
        val pos = position(seg)
        val command = when (commands) {
            is Map<*, *> -> ((POSITION_FALLBACK[pos] ?: listOf(pos)) + "_")
                .firstNotNullOfOrNull { commands[it] as String? }
            else -> commands as String
        } ?: return Outcome.Nothing to obj
        val temp = if (command == "ac_set_temp") seg.numbers.firstOrNull() else null
        // место из фразы -> зона ("подогрей пассажиру"), уровень 1..3 ("на максимум")
        val params = LinkedHashMap<String, String>()
        if (frame.positionZone) POSITION_ZONE[pos]?.let { params["zone"] = it }
        if (frame.levels) level(seg)?.let { params["level"] = it }
        return Outcome.Command(command, temp, params) to obj
    }

    private fun action(seg: Segment, frame: SlotLexicon.Frame): String? {
        val action = baseAction(seg, frame)
        for ((concept, mapping) in frame.actionModifiers) {
            if (concept in seg.concepts && action in mapping) return mapping[action]
        }
        return action
    }

    private fun baseAction(seg: Segment, frame: SlotLexicon.Frame): String? {
        for ((concept, action) in frame.conceptActions) {
            if (concept in seg.concepts) return action
        }
        val verbs = seg.verbs.sortedBy { v -> MODIFIER_PRIORITY.indexOf(v).let { if (it < 0) 99 else it } }
        for (v in verbs) {
            frame.actions[v]?.let { return it }
        }
        // уровень без глагола: "подогрев сиденья на два" -> включить
        if (seg.verbs.isEmpty() && frame.levels && level(seg) != null) frame.actions["on"]?.let { return it }
        if ("want" in seg.verbs) {
            for (fallback in listOf("on", "open")) {
                frame.actions[fallback]?.let { return it }
            }
        }
        // Нет глагола или общий глагол ("включи зарядку") — действие по умолчанию,
        // но не в разговоре с посторонними словами ("найди ближайшую заправку")
        if ((seg.verbs.isEmpty() || seg.verbs.any { it in lex.genericVerbs }) && seg.unknown <= 1) {
            return frame.defaultAction
        }
        return null
    }

    private fun level(seg: Segment): String? {
        seg.numbers.firstOrNull { it == 1.0 || it == 2.0 || it == 3.0 }?.let { return it.toInt().toString() }
        return when {
            "max" in seg.verbs || "max_word" in seg.concepts -> "3"
            "mid_word" in seg.concepts -> "2"
            "min_word" in seg.concepts -> "1"
            else -> null
        }
    }

    private fun position(seg: Segment): String {
        val p = seg.positions
        return when {
            "driver" in p -> "driver"
            "passenger" in p -> "passenger"
            "front" in p && "right" in p -> "passenger"
            "front" in p && "left" in p -> "driver"
            "front" in p -> "front"
            "rear" in p && "left" in p -> "rear_left"
            "rear" in p && "right" in p -> "rear_right"
            "rear" in p -> "rear"
            "all" in p -> "all"
            "right" in p -> "passenger"
            "left" in p -> "driver"
            seg.pluralWindow -> "all"
            else -> "_"
        }
    }
}
