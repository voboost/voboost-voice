"""
Движки понимания фраз для тестового стенда.

  Normalizer      — нормализация текста Vosk: регистр, ё, числа прописью -> цифры
  SlotParser      — разбор по слотам (действие / объект / место / значение) по lexicon.json,
                    несколько команд в одной фразе ("и", "потом"), отрицания, уточнения
  EmbeddingMatcher— сравнение всей фразы с шаблонами config.json (любая sentence-transformers модель)
  BaselineEngine  — порт текущего NLUOrtEngine.kt (для сравнения)
  HybridEngine    — точное совпадение -> слоты -> эмбеддинги (fallback)

Результат любого движка: Result(commands=[...], params={...}), где commands:
  []      — ничего не делать
  ["?"]   — нужно уточнение
  [id...] — команды по порядку
"""
import json
import re
from dataclasses import dataclass, field
from pathlib import Path
from typing import Dict, List, Optional, Set, Tuple

import numpy as np

HERE = Path(__file__).parent
# Единственная копия лексикона — в APK (её же читает Kotlin NLUSlotEngine)
LEXICON = HERE.parent.parent / "app" / "src" / "main" / "assets" / "lexicon.json"
CLARIFY = "?"
UNSUPPORTED = "!unsupported"


@dataclass
class ParseState:
    """Контекст разбора: последний предмет, действие, признаки и место"""
    object: Optional[str]
    verbs: List[str]
    concepts: Set[str]
    positions: Set[str]


@dataclass
class Result:
    commands: List[str]
    params: Dict[str, float] = field(default_factory=dict)
    trace: str = ""
    status: str = "ok"  # ok | clarify | none | neg | unsupported
    state: Optional[ParseState] = None
    command_params: List[Dict[str, str]] = field(default_factory=list)  # по одному на команду


# ============================================================ Normalizer

UNITS = {"ноль": 0, "один": 1, "два": 2, "две": 2, "три": 3, "четыре": 4, "пять": 5, "шесть": 6,
         "семь": 7, "восемь": 8, "девять": 9}
TEENS = {"десять": 10, "одиннадцать": 11, "одинадцать": 11, "двенадцать": 12, "тринадцать": 13,
         "четырнадцать": 14, "пятнадцать": 15, "шестнадцать": 16, "семнадцать": 17,
         "восемнадцать": 18, "девятнадцать": 19}
TENS = {"двадцать": 20, "тридцать": 30, "сорок": 40, "пятьдесят": 50, "шестьдесят": 60,
        "семьдесят": 70, "восемьдесят": 80, "девяносто": 90}


class Normalizer:
    def normalize(self, text: str) -> List[str]:
        text = text.lower().replace("ё", "е").replace("-", " ")
        text = re.sub(r"[^a-zа-я0-9.,\s]", " ", text)
        text = re.sub(r"(?<=\d),(?=\d)", ".", text)
        text = text.replace(",", " ")
        return self._numbers(text.split())

    @staticmethod
    def _numbers(tokens: List[str]) -> List[str]:
        """'двадцать два с половиной' -> '22.5'"""
        out: List[str] = []
        i = 0
        while i < len(tokens):
            t = tokens[i]
            value = None
            if t in TENS:
                value = TENS[t]
                if i + 1 < len(tokens) and tokens[i + 1] in UNITS:
                    value += UNITS[tokens[i + 1]]
                    i += 1
            elif t in TEENS:
                value = TEENS[t]
            elif t in UNITS:
                value = UNITS[t]
            if value is None:
                out.append(t)
                i += 1
                continue
            if i + 2 < len(tokens) and tokens[i + 1] == "с" and tokens[i + 2].startswith("половин"):
                value += 0.5
                i += 2
            out.append(f"{value:g}")
            i += 1
        return out


# ============================================================ Lexicon

class Lexicon:
    def __init__(self, path: Path = LEXICON):
        data = json.loads(path.read_text(encoding="utf-8"))
        self.data = data
        self.fillers = set(data["fillers"])
        self.split_words = set(data["split_words"])
        self.objects = data["objects"]
        self.frames = data["frames"]
        self.queries = data["queries"]
        self.generic_verbs = set(data.get("generic_verbs", ["on", "open", "want"]))
        self.polite_phrases = sorted(data.get("polite_phrases", []), key=len, reverse=True)
        self.inheritable = set(data.get("inheritable_concepts", []))
        # индекс: точные слова и префиксы -> (kind, name, implies, as_verb)
        self.exact: Dict[str, Tuple] = {}
        self.prefix: Dict[str, Tuple] = {}
        self.multiword_implicit: List[Tuple[str, str]] = []

        def add(stem: str, entry: Tuple):
            if stem.startswith("="):
                self.exact[stem[1:]] = entry
            else:
                self.prefix[stem] = entry

        for name, stems in data["concepts"].items():
            for s in stems:
                add(s, ("concept", name, None, None))
        for name, spec in data["verbs"].items():
            if isinstance(spec, dict):
                for s in spec["stems"]:
                    add(s, ("verb", spec.get("as", name), spec.get("implies"), name))
            else:
                for s in spec:
                    add(s, ("verb", name, None, name))
        for name, stems in data["positions"].items():
            for s in stems:
                add(s, ("position", name, None, None))
        for cmd, stems in data["implicit"].items():
            for s in stems:
                if " " in s:
                    self.multiword_implicit.append((s, cmd))
                else:
                    add(s, ("implicit", cmd, None, None))
        for s in data["negations"]:
            add(s, ("negation", "neg", None, None))
        for s in data["question_words"]:
            add(s, ("question", "q", None, None))
        self.max_prefix = max(len(p) for p in self.prefix)
        forms = data.get("verb_forms", {})
        self.check_verbs = set(forms.get("check_verbs", []))
        self.verb_endings = tuple(forms.get("endings", []))
        self.verb_reject_endings = tuple(forms.get("reject_endings", []))
        self.stop_words = set(data.get("stop_words", []))
        self.negation_targets = {w.lstrip("=") for w in data.get("negation_targets", [])}

    def is_command_verb_form(self, token: str, verb: str) -> bool:
        """Повелительное наклонение или инфинитив: 'открой', 'закрыть' — да; 'закрываются', 'открытый' — нет"""
        if verb not in self.check_verbs or token in self.exact:
            return True
        if token.endswith(self.verb_reject_endings):
            return False
        return token.endswith(self.verb_endings)

    def is_negation_target(self, token: str) -> bool:
        return token in self.negation_targets

    def lookup(self, token: str) -> Optional[Tuple]:
        if token in self.exact:
            return self.exact[token]
        for k in range(min(len(token), self.max_prefix), 1, -1):
            entry = self.prefix.get(token[:k])
            if entry:
                return entry
        return None


# ============================================================ SlotParser

PLURAL_WINDOW = {"окна", "окон", "окнами", "стекла", "стекол", "окошки", "окошек", "стеклами"}
GENITIVE_PREPOSITIONS = {"из", "у", "от", "для", "со", "без", "возле", "около"}
BEHIND_POSITIONS = {"driver": ("rear", "left"), "passenger": ("rear", "right")}
POSITION_FALLBACK = {"rear_left": ["rear_left", "rear"], "rear_right": ["rear_right", "rear"]}
POSITION_ZONE = {"driver": "front_left", "passenger": "front_right",
                 "rear_left": "second_left", "rear_right": "second_right"}
MODIFIER_PRIORITY = ["max", "up", "down", "warmer", "colder"]


@dataclass
class Segment:
    tokens: List[str]
    verbs: List[str] = field(default_factory=list)
    verb_kinds: List[str] = field(default_factory=list)
    concepts: Set[str] = field(default_factory=set)
    positions: Set[str] = field(default_factory=set)
    numbers: List[float] = field(default_factory=list)
    implicit: List[str] = field(default_factory=list)
    negation: bool = False
    question: bool = False
    unknown: int = 0  # незнакомые содержательные слова ("включи МУЗЫКУ")
    plural_window: bool = False

    def empty(self) -> bool:
        return not (self.verbs or self.concepts or self.positions or self.numbers or self.implicit)


class SlotParser:
    def __init__(self, lexicon: Lexicon):
        self.lex = lexicon
        self.norm = Normalizer()

    # ---------- public

    def parse(self, text: str, seed: Optional["ParseState"] = None) -> Result:
        joined = " " + " ".join(self.norm.normalize(text)) + " "
        for phrase in self.lex.polite_phrases:  # "не могли бы вы" — не отрицание
            joined = joined.replace(" " + phrase + " ", " ")
        tokens = joined.split()
        segments = [part for seg in self._split(tokens) for part in self._split_by_verbs(seg)]
        commands: List[str] = []
        params: Dict[str, float] = {}
        command_params: List[Dict[str, str]] = []
        trace = []
        prev_object, prev_verbs, prev_concepts, prev_positions = None, [], set(), set()
        if seed is not None:  # контекст прошлой фразы ("и руля", "а теперь закрой")
            prev_object, prev_verbs = seed.object, list(seed.verbs)
            prev_concepts, prev_positions = set(seed.concepts), set(seed.positions)
        clarify = False
        negated = False
        unsupported = False

        for seg_tokens in segments:
            seg = self._annotate(seg_tokens, joined)
            if seg.negation:
                negated = True
                trace.append(f"[{' '.join(seg_tokens)}] -> NEG")
                continue
            if seg.empty():
                continue
            # наследование из предыдущей части ("открой окно водителя и пассажира")
            if not seg.verbs and prev_verbs and not seg.implicit:
                seg.verbs = list(prev_verbs)
            cmd, obj, p = self._resolve(seg, prev_object, prev_concepts, prev_positions)
            trace.append(f"[{' '.join(seg_tokens)}] v={seg.verbs} c={sorted(seg.concepts)} "
                         f"p={sorted(seg.positions)} n={seg.numbers} -> {obj}:{cmd}")
            if cmd == CLARIFY:
                clarify = True
            elif cmd == UNSUPPORTED:
                unsupported = True
            elif cmd:
                if not commands or commands[-1] != cmd:
                    commands.append(cmd)
                    command_params.append({k: v for k, v in p.items() if k != "temp"})
                params.update({k: v for k, v in p.items() if k == "temp"})
            if obj:
                prev_object, prev_concepts, prev_positions = obj, seg.concepts, seg.positions
            if seg.verbs:
                prev_verbs = seg.verbs

        status = "ok"
        if not commands:
            if negated:
                status = "neg"
            elif clarify:
                commands, status = [CLARIFY], "clarify"
            elif unsupported:
                status = "unsupported"
            else:
                status = "none"
        result = Result(commands, params, " | ".join(trace), status)
        result.command_params = command_params if commands != [CLARIFY] else []
        result.state = ParseState(prev_object, list(prev_verbs), set(prev_concepts), set(prev_positions))
        return result

    # ---------- split / annotate

    def _split(self, tokens: List[str]) -> List[List[str]]:
        segments, current = [], []
        for t in tokens:
            if t in self.lex.split_words:
                if current:
                    segments.append(current)
                current = []
            else:
                current.append(t)
        if current:
            segments.append(current)
        return segments

    def _split_by_verbs(self, tokens: List[str]) -> List[List[str]]:
        """'закрой багажник заблокируй двери' -> две части: новый глагол после глагола и предмета"""
        parts, current = [], []
        seen_verb = seen_object = False
        for t in tokens:
            entry = None if t in self.lex.fillers else self.lex.lookup(t)
            is_verb = (entry is not None and entry[0] == "verb" and entry[1] in self.lex.check_verbs
                       and self.lex.is_command_verb_form(t, entry[1]))
            if is_verb and seen_verb and seen_object:
                parts.append(current)
                current, seen_object = [], False
            if is_verb:
                seen_verb = True
            elif entry is not None and entry[0] == "concept":
                seen_object = True
            current.append(t)
        if current:
            parts.append(current)
        return parts

    def _annotate(self, tokens: List[str], joined: str) -> Segment:
        seg = Segment(tokens)
        for phrase, cmd in self.lex.multiword_implicit:
            if phrase in " ".join(tokens):
                seg.implicit.append(cmd)
                seg.concepts.add("implicit_" + cmd)
        prev_token = ""
        negation_window = 0  # "не" действует на 2 следующих слова
        for t in tokens:
            if self.lex.is_negation_target(t) and negation_window > 0:
                seg.negation = True
            if t in self.lex.fillers:
                negation_window -= 1
                continue
            if re.fullmatch(r"\d+(\.\d+)?", t):
                seg.numbers.append(float(t))
                prev_token = t
                negation_window -= 1
                continue
            entry = self.lex.lookup(t)
            if entry is not None and entry[0] == "verb" and not self.lex.is_command_verb_form(t, entry[1]):
                entry = None  # "закрываются", "открытый" — не команда
            if entry is None:
                if len(t) >= 3 and t not in self.lex.stop_words:
                    seg.unknown += 1
                    # "не бери ..." — незнакомый глагол в повелительной форме после "не"
                    if negation_window > 0 and t.endswith(self.lex.verb_endings):
                        seg.negation = True
                prev_token = t
                negation_window -= 1
                continue
            kind, name, implies, raw_verb = entry
            if kind == "negation":
                negation_window = 2
                prev_token = t
                continue
            if kind in ("verb", "concept") and negation_window > 0:
                seg.negation = True  # "не открывай", "только не печку"
            negation_window -= 1
            if kind == "concept":
                seg.concepts.add(name)
                if name in ("windshield", "glass") and prev_token in ("на", "в"):
                    seg.concepts.add("to_windshield")
                # "открой окна" — все окна; "дует из окна" — родительный падеж, одно окно
                if name in ("window", "glass") and t in PLURAL_WINDOW and prev_token not in GENITIVE_PREPOSITIONS:
                    seg.plural_window = True
            elif kind == "verb":
                seg.verbs.append(name)
                seg.verb_kinds.append(raw_verb)
                if implies:
                    seg.concepts.add(implies)
            elif kind == "position":
                # "окно за водителем" — заднее левое, "за пассажиром" — заднее правое
                if prev_token == "за" and name in BEHIND_POSITIONS:
                    seg.positions.update(BEHIND_POSITIONS[name])
                else:
                    seg.positions.add(name)
            elif kind == "implicit":
                seg.implicit.append(name)
                seg.concepts.add("implicit_" + name)
            elif kind == "question":
                seg.question = True
            prev_token = t
        # концепты, производные от глаголов (нужны правилам objects)
        if "lock" in seg.verbs:
            seg.concepts.add("lock_verb")
        if "unlock" in seg.verbs:
            seg.concepts.add("unlock_verb")
        if "air_out" in seg.verbs:
            seg.concepts.add("air_out_word")
        if "warmer" in seg.verbs:
            seg.concepts.add("warmer_word")
        if "colder" in seg.verbs:
            seg.concepts.add("colder_word")
        if seg.numbers:
            seg.concepts.add("number")
        return seg

    # ---------- resolve

    def _match_object(self, concepts: Set[str], positions: Set[str]) -> Optional[str]:
        for rule in self.lex.objects:
            if any(c not in concepts for c in rule.get("all", [])):
                continue
            if "any" in rule and not any(c in concepts for c in rule["any"]):
                continue
            if "position" in rule and rule["position"] not in positions:
                continue
            return rule["object"]
        return None

    def _resolve(self, seg: Segment, prev_object, prev_concepts, prev_positions=frozenset()) \
            -> Tuple[Optional[str], Optional[str], Dict]:
        params: Dict[str, float] = {}
        concepts = seg.concepts

        # вопросы
        if seg.question:
            for q in self.lex.queries:
                if all(c in concepts for c in q.get("all", [])) and \
                        ("any" not in q or any(c in concepts for c in q["any"])):
                    return q["command"], None, params
        # звонки
        if "call" in seg.verbs:
            return "phone_call_contact", None, params

        obj = self._match_object(concepts, seg.positions)
        if obj is None and ("help" in seg.implicit or "help" in concepts):
            return "help", None, params
        if obj is None and seg.implicit:
            return seg.implicit[0], None, params
        if obj is None and prev_object and (seg.positions or seg.numbers or seg.verbs):
            # наследуем только признаки ("подогрев"), а не сам предмет ("руль")
            merged = self._match_object(concepts | (prev_concepts & self.lex.inheritable), seg.positions)
            obj = merged if merged and merged != prev_object and concepts else prev_object
            # тот же предмет без своего места — место тоже наследуется ("окно пассажира ... а теперь закрой")
            if obj == prev_object and not seg.positions:
                seg.positions = set(prev_positions)
        if obj is None and seg.numbers:
            obj = "temperature"
        if obj is None:
            # "включи" — уточнить; "включи музыку" — неизвестный предмет, не умеем
            if seg.verbs and seg.unknown == 0:
                return CLARIFY, None, params
            # обрывок без глагола ("и сзади", "и руля") без контекста — уточнить
            if not seg.verbs and (seg.positions or seg.concepts) and seg.unknown == 0:
                return CLARIFY, None, params
            return (UNSUPPORTED if seg.verbs else None), None, params

        redirect = self.lex.frames[obj].get("position_redirect", {})
        for pos, target in redirect.items():
            if pos in seg.positions:
                obj = target
                break
        frame = self.lex.frames[obj]
        if frame.get("unsupported"):
            return UNSUPPORTED, None, params  # "включи ближний свет фар"
        action = self._action(seg, frame)
        if action is None:
            # "окно" — уточнить; "я вчера окна дома мыл" — разговор, не команда
            return (CLARIFY if seg.unknown <= 1 else UNSUPPORTED), obj, params
        commands = frame["commands"].get(action)
        if commands is None:
            return CLARIFY, obj, params
        pos = self._position(seg)
        if isinstance(commands, dict):
            cmd = None
            for candidate in POSITION_FALLBACK.get(pos, [pos]) + ["_"]:
                cmd = commands.get(candidate)
                if cmd:
                    break
        else:
            cmd = commands
        if cmd == "ac_set_temp" and seg.numbers:
            params["temp"] = seg.numbers[0]
        # место из фразы -> зона ("подогрей пассажиру"), уровень 1..3 ("на максимум")
        if frame.get("position_zone") and pos in POSITION_ZONE:
            params["zone"] = POSITION_ZONE[pos]
        if frame.get("levels"):
            level = self._level(seg)
            if level:
                params["level"] = level
        return cmd, obj, params

    @staticmethod
    def _level(seg: Segment) -> Optional[str]:
        for n in seg.numbers:
            if n in (1, 2, 3):
                return str(int(n))
        if "max" in seg.verbs or "max_word" in seg.concepts:
            return "3"
        if "mid_word" in seg.concepts:
            return "2"
        if "min_word" in seg.concepts:
            return "1"
        return None

    def _action(self, seg: Segment, frame: Dict) -> Optional[str]:
        action = self._base_action(seg, frame)
        for concept, mapping in frame.get("action_modifiers", {}).items():
            if concept in seg.concepts and action in mapping:
                return mapping[action]
        return action

    def _base_action(self, seg: Segment, frame: Dict) -> Optional[str]:
        for concept, action in frame.get("concept_actions", {}).items():
            if concept in seg.concepts:
                return action
        actions = frame.get("actions", {})
        verbs = sorted(seg.verbs, key=lambda v: MODIFIER_PRIORITY.index(v) if v in MODIFIER_PRIORITY else 99)
        for v in verbs:
            if v in actions:
                return actions[v]
        # уровень без глагола: "подогрев сиденья на два" -> включить
        if not seg.verbs and frame.get("levels") and self._level(seg) and "on" in actions:
            return actions["on"]
        if "want" in seg.verbs:
            for fallback in ("on", "open"):
                if fallback in actions:
                    return actions[fallback]
        # Нет глагола или общий глагол ("включи зарядку") — действие кадра по умолчанию,
        # но не в разговоре с посторонними словами ("найди ближайшую заправку")
        if (not seg.verbs or any(v in self.lex.generic_verbs for v in seg.verbs)) and seg.unknown <= 1:
            return frame.get("default")
        return None

    @staticmethod
    def _position(seg: Segment) -> str:
        p = seg.positions
        if "driver" in p:
            return "driver"
        if "passenger" in p:
            return "passenger"
        if "front" in p and "right" in p:
            return "passenger"
        if "front" in p and "left" in p:
            return "driver"
        if "front" in p:
            return "front"
        if "rear" in p and "left" in p:
            return "rear_left"
        if "rear" in p and "right" in p:
            return "rear_right"
        if "rear" in p:
            return "rear"
        if "all" in p:
            return "all"
        if "right" in p:
            return "passenger"
        if "left" in p:
            return "driver"
        if seg.plural_window:
            return "all"
        return "_"


# ============================================================ Embeddings

def load_config(path: Path) -> List[Dict]:
    cfg = json.loads(path.read_text(encoding="utf-8"))
    return [c for c in cfg["commands"] if c.get("enabled", False)]


STEM_ENDINGS = "аеиоуыэюяйь"


def stem(token: str) -> str:
    """Основа слова: у слов длиннее 4 букв отбрасываются гласные окончания (мойке/мойки -> мойк)"""
    end = len(token)
    while end > 4 and token[end - 1] in STEM_ENDINGS:
        end -= 1
    return token[:end]


def stem_key(key: str) -> str:
    return " ".join(stem(t) for t in key.split(" "))


def pattern_text(p: str) -> str:
    return (p.lower().replace("ё", "е").replace("{temp}", "двадцать два")
            .replace("{contact}", "иван").replace("{number}", "одиннадцать"))


class EmbeddingMatcher:
    """Сравнение фразы с шаблонами команд. Оценка команды — максимум по её шаблонам."""

    def __init__(self, model_name: str, commands: List[Dict], query_prefix: str = ""):
        from sentence_transformers import SentenceTransformer
        self.model_name = model_name
        self.model = SentenceTransformer(model_name)
        self.prefix = query_prefix
        self.ids, texts = [], []
        for c in commands:
            for p in c["patterns"]:
                self.ids.append(c["id"])
                texts.append(pattern_text(p))
        self.texts = texts
        self.emb = self._encode(texts)
        self.id_array = np.array(self.ids)

    def _encode(self, texts: List[str]) -> np.ndarray:
        return self.model.encode([self.prefix + t for t in texts], normalize_embeddings=True,
                                 show_progress_bar=False)

    def scores(self, text: str) -> np.ndarray:
        q = self._encode([text])[0]
        return self.emb @ q

    def rank(self, text: str) -> List[Tuple[str, float]]:
        sims = self.scores(text)
        best: Dict[str, float] = {}
        for cid, s in zip(self.ids, sims):
            if s > best.get(cid, -1):
                best[cid] = float(s)
        return sorted(best.items(), key=lambda kv: -kv[1])


# ============================================================ Engines

class BaselineEngine:
    """Порт NLUOrtEngine.kt: точное совпадение, 1 слово — отказ, пороги по длине, top3/softmax, антонимы."""
    THRESHOLDS = {1: (0.75, 0.10), 2: (0.65, 0.10), 3: (0.60, 0.08), 4: (0.55, 0.05)}

    def __init__(self, matcher: EmbeddingMatcher, config_path: Path):
        self.m = matcher
        cfg = json.loads(config_path.read_text(encoding="utf-8"))
        self.antonyms = {a["word"]: a["opposite"] for a in cfg["nlu"]["antonyms"]}
        self.penalty = cfg["nlu"].get("penalty_for_antonyms", 0.5)
        self.exact = {}
        for cid, t in zip(self.m.ids, self.m.texts):
            self.exact.setdefault(self._clean(t), cid)

    @staticmethod
    def _clean(t: str) -> str:
        return re.sub(r"\s+", " ", re.sub(r"[^a-zа-я0-9\s\-]", " ", t.lower())).strip()

    def parse(self, text: str) -> Result:
        q = self._clean(text)
        if q in self.exact:
            return Result([self.exact[q]], self._temp(text, self.exact[q]))
        words = len(q.split())
        if words == 1:
            return Result([])
        sims = self.m.scores(q)
        per_cmd: Dict[str, List[float]] = {}
        qw = set(q.split())
        for cid, t, s in zip(self.m.ids, self.m.texts, sims):
            pw = set(self._clean(t).split())
            if any((w in qw and o in pw) or (o in qw and w in pw) for w, o in self.antonyms.items()):
                s *= self.penalty
            per_cmd.setdefault(cid, []).append(float(s))
        agg = {}
        for cid, sc in per_cmd.items():
            sc = sorted(sc, reverse=True)
            if words <= 3:
                agg[cid] = sum(sc[:3]) / len(sc[:3])
            else:
                arr = np.array(sc)
                w = np.exp((arr - arr.max()) * 3.0)
                agg[cid] = float((arr * w).sum() / w.sum())
        ranked = sorted(agg.items(), key=lambda kv: -kv[1])
        (b, bs), (s2, ss) = ranked[0], ranked[1]
        thr, mthr = self.THRESHOLDS[min(words, 4)]
        if bs >= thr and bs - ss >= mthr:
            return Result([b], self._temp(text, b))
        if bs >= thr and ss >= thr:
            return Result([CLARIFY])
        return Result([])

    @staticmethod
    def _temp(text: str, cid: str) -> Dict:
        if cid != "ac_set_temp":
            return {}
        nums = [t for t in Normalizer().normalize(text) if re.fullmatch(r"\d+(\.\d+)?", t)]
        return {"temp": float(nums[0])} if nums else {}


class HybridEngine:
    """Точное совпадение -> разбор по слотам -> эмбеддинги (только если слоты ничего не дали)."""

    def __init__(self, parser: SlotParser, matcher: Optional[EmbeddingMatcher], commands: List[Dict],
                 threshold: float = 0.80, margin: float = 0.03):
        self.parser = parser
        self.m = matcher
        self.threshold = threshold
        self.margin = margin
        self.exact: Dict[str, str] = {}
        # Шаблон по основам слов ("мы на мойки" = "мы на мойке"); None — основа у разных команд
        self.stemmed: Dict[str, Optional[str]] = {}
        for c in commands:
            if not c.get("enabled", True):
                continue
            for p in c["patterns"]:
                key = self._key(pattern_text(p))
                self.exact.setdefault(key, c["id"])
                sk = stem_key(key)
                if sk not in self.stemmed:
                    self.stemmed[sk] = c["id"]
                elif self.stemmed[sk] != c["id"]:
                    self.stemmed[sk] = None

    def _key(self, text: str) -> str:
        tokens = self.parser.norm.normalize(text)
        return " ".join(t for t in tokens if t not in self.parser.lex.fillers)

    def parse(self, text: str, seed: Optional[ParseState] = None) -> Result:
        key = self._key(text)
        cid = self.exact.get(key) or self.stemmed.get(stem_key(key))
        if cid:
            params = {}
            if cid == "ac_set_temp":
                nums = [t for t in self.parser.norm.normalize(text) if re.fullmatch(r"\d+(\.\d+)?", t)]
                params = {"temp": float(nums[0])} if nums else {}
            res = Result([cid], params, "exact" if key in self.exact else "exact stem")
            res.state = self.parser.parse(text).state  # контекст для следующей фразы
            return res
        res = self.parser.parse(text, seed)
        if res.commands and res.commands != [CLARIFY]:
            return res
        # Эмбеддинги — только если правила нашли слова предметной области, но не собрали команду
        if res.status in ("neg", "unsupported") or self.m is None or not res.trace:
            return res
        ranked = self.m.rank(" ".join(self.parser.norm.normalize(text)))
        (b, bs), (_, ss) = ranked[0], ranked[1]
        has_domain_words = bool(res.trace)  # хоть один сегмент что-то распознал
        if bs >= self.threshold and bs - ss >= self.margin and (has_domain_words or bs >= self.threshold + 0.08):
            return Result([b], {}, res.trace + f" | emb {b}={bs:.2f}")
        return Result(res.commands, res.params, res.trace + f" | emb rejected {b}={bs:.2f} 2nd={ss:.2f}")


class OnnxEmbeddingMatcher(EmbeddingMatcher):
    """То же, что EmbeddingMatcher, но на экспортированной ONNX-модели (как на Android):
    tokenizer.json + encoder.onnx с выходом нормализованного вектора [1, dim]."""

    def __init__(self, model_dir: Path, commands: List[Dict]):
        import onnxruntime as ort
        from tokenizers import Tokenizer
        self.model_name = f"onnx:{model_dir.name}"
        self.tokenizer = Tokenizer.from_file(str(model_dir / "tokenizer.json"))
        self.session = ort.InferenceSession(str(model_dir / "encoder.onnx"))
        self.prefix = ""
        self.ids, texts = [], []
        for c in commands:
            for p in c["patterns"]:
                self.ids.append(c["id"])
                texts.append(pattern_text(p))
        self.texts = texts
        self.emb = self._encode(texts)
        self.id_array = np.array(self.ids)

    def _encode(self, texts: List[str]) -> np.ndarray:
        out = []
        for t in texts:
            enc = self.tokenizer.encode(t)
            feed = {"input_ids": np.array([enc.ids], dtype=np.int64),
                    "attention_mask": np.array([enc.attention_mask], dtype=np.int64),
                    "token_type_ids": np.array([enc.type_ids], dtype=np.int64)}
            out.append(self.session.run(None, feed)[0][0])
        return np.array(out)


# ============================================================ Dialog

UNDO = "!undo"


@dataclass
class DialogMemory:
    commands: List[str]
    state: Optional[ParseState]
    time: float


class DialogEngine:
    """
    Контекст между фразами (каждая фраза — после кнопки или слова активации).
      отмена:      "ой не надо", "отмени", "верни как было"   -> [UNDO]
      исправление: "нет пассажирское"                       -> [UNDO, window_passenger_open]
      повтор:      "еще", "повтори"                         -> последние команды
      продолжение: "и руля", "а теперь закрой", "и сзади"   -> недостающее берётся из памяти
    Полная команда память не использует.
    """

    def __init__(self, engine: HybridEngine, continuation_ttl: float = 30, undo_ttl: float = 60):
        self.engine = engine
        self.lex = engine.parser.lex
        dialog = self.lex.data.get("dialog", {})
        self.undo_triggers = set(dialog.get("undo_triggers", []))
        self.undo_allowed = set(dialog.get("undo_allowed", [])) | self.undo_triggers
        self.repeat_triggers = set(dialog.get("repeat_triggers", []))
        self.repeat_allowed = set(dialog.get("repeat_allowed", [])) | self.repeat_triggers
        self.correction_words = set(dialog.get("correction_words", []))
        self.continuation_ttl = continuation_ttl
        self.undo_ttl = undo_ttl
        self.memory: Optional[DialogMemory] = None
        self.now = 0.0

    def reset(self):
        self.memory = None
        self.now = 0.0

    def turn(self, text: str, pause_sec: float = 0) -> Result:
        self.now += pause_sec
        mem = self.memory
        age = self.now - mem.time if mem else 1e9
        can_undo = mem is not None and age <= self.undo_ttl
        can_continue = mem is not None and age <= self.continuation_ttl
        tokens = self.engine.parser.norm.normalize(text)
        words = [t for t in tokens if t not in self.lex.fillers or t in self.undo_allowed or t in self.repeat_allowed]

        # отмена: фраза только из слов отмены
        if words and set(words) <= self.undo_allowed and set(words) & self.undo_triggers:
            if can_undo:
                self.memory = None
                return Result([UNDO], trace="undo")
            return Result([], trace="undo: nothing to undo", status="none")

        # повтор: "еще", "еще раз", "повтори"
        if words and set(words) <= self.repeat_allowed and set(words) & self.repeat_triggers:
            if can_continue:
                mem.time = self.now
                return Result(list(mem.commands), trace="repeat", state=mem.state)
            return Result([CLARIFY], trace="repeat: no context", status="clarify")

        # исправление: "нет пассажирское"
        if len(words) > 1 and words[0] in self.correction_words and can_undo:
            res = self.engine.parse(" ".join(tokens[tokens.index(words[0]) + 1:]), mem.state)
            if res.commands and res.commands != [CLARIFY] and res.commands != mem.commands:
                self._remember(res)
                return Result([UNDO] + res.commands, res.params, "correction | " + res.trace, res.status, res.state)

        res = self.engine.parse(text, mem.state if can_continue else None)
        if res.commands and res.commands != [CLARIFY]:
            self._remember(res)
        return res

    def _remember(self, res: Result):
        self.memory = DialogMemory(list(res.commands), res.state, self.now)
