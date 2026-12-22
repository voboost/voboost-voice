"""
Готовит файлы голоса tiny-voca-ru для приложения и эталон для теста фонем.

Установка:  python -m pip install "tiny-voca-ru[onnx]"
Запуск:     python scripts/tools/export_tiny_voca.py папка_с_model.onnx
"""
import gzip
import itertools
import json
import random
import re
import shutil
import sys
from importlib import resources
from pathlib import Path

from tiny_voca_ru.frontend import g2p, lexicon, phonemize, stress, symbols

ROOT = Path(__file__).resolve().parents[2]
ASSETS = ROOT / "app/src/main/assets"
KOTLIN = ROOT / "app/src/main/java/ru/voboost/voice/engine/voca/Lexicon.kt"
GOLDEN = ROOT / "app/src/test/resources/voca/golden.tsv"
SPOKEN_KEYS = {"success", "failure", "not_understood", "not_understood_retry", "confirm_question", "listening",
               "cancel", "clarify", "unsupported", "undo", "undo_nothing", "question", "confirmed", "cancelled",
               "ambiguous", "zone_denied", "phrase", "min_states_phrase", "unavailable"}
EXTRA = ["Сегодня 22 декабря", "Сегодня 1 января", "Сегодня 3 мая", "Сегодня 30 июня", "Сейчас 21 час 1 минута",
         "Сейчас 2 часа 2 минуты", "Сейчас 0 часов 32 минуты", "Набираю 112", "Едешь 101 километр",
         "Осталось 41 процент", "На улице -5 градусов", "На улице 0 градусов", "Запас хода 1250 километров",
         "Давление: передние 2.4 и 2,5, задние 2.1 и 3", "Низкое давление в переднем левом колесе: 1.9 бар",
         "Он не был дома", "Кто-то сказал: «Привет!»", "Скажи-ка, дядя…", "Поздно, но здравствуйте?!",
         "Сдача с шумом (к игре) из дома", "Нет интернета, его модель лучше", "Легко и мягко, сердце чувствует"]


def spoken_phrases():
    found = set()

    def walk(node, key=""):
        if isinstance(node, dict):
            for name, value in node.items():
                walk(value, name)
        elif isinstance(node, list):
            for value in node:
                walk(value, key)
        elif isinstance(node, str) and key in SPOKEN_KEYS and re.search("[а-яё]", node, re.I):
            found.add(node)

    for name in ("config", "scenarios"):
        walk(json.loads((ASSETS / f"{name}.json").read_text(encoding="utf-8")))
    out = []
    for phrase, number in itertools.product(sorted(found), (1, 2, 5, 21, 340)):
        def fill(match):
            if match[1] in ("wheel", "month"):
                return {"wheel": "переднем левом", "month": "декабря"}[match[1]]
            forms = match[1].partition(":")[2].split(",")
            if len(forms) == 3:
                teen = number % 100 in range(11, 15)
                return forms[2 if teen or number % 10 in (0, 5, 6, 7, 8, 9) else 0 if number % 10 == 1 else 1]
            return str(number)
        out.append(re.sub(r"\{([^}]*)\}", fill, phrase).replace("[", "").replace("]", ""))
    return list(dict.fromkeys(out))


def export_dictionary():
    lines = sorted((key.encode("cp1251"), " ".join(readings).encode("cp1251"))
                   for key, readings in stress._lexicon().items())
    data = b"\n".join(line for _, line in lines) + b"\n"
    (ASSETS / "tts/stress.bin").write_bytes(gzip.compress(data, 9, mtime=0))


def export_lexicon():
    def kotlin_set(name, values):
        return f"    val {name} = setOf(" + ", ".join(f'"{v}"' for v in sorted(values)) + ")\n"

    def kotlin_map(name, values):
        return f"    val {name} = mapOf(" + ", ".join(f'"{k}" to "{v}"' for k, v in values.items()) + ")\n"

    text = "package ru.voboost.voice.engine.voca\n\n// Создаётся scripts/tools/export_tiny_voca.py\ninternal object Lexicon {\n"
    text += "    val SYMBOLS = listOf(" + ", ".join(json.dumps(s, ensure_ascii=False) for s in symbols.SYMBOLS) + ")\n"
    text += "    const val ACCENT_ALPHABET = \"" + "".join(stress.ACCENT_VOCAB[12:]) + "\"\n"
    for name in ("WORDS", "NOUN_STEMS", "ADJECTIVE_STEMS"):
        text += kotlin_map(name, getattr(lexicon, name))
    for name in ("NOUN_ENDINGS", "ADJECTIVE_ENDINGS", "KEEP_G", "NONREDUCING", "PROCLITICS", "ENCLITICS"):
        text += kotlin_set(name, getattr(lexicon, name))
    text += kotlin_set("UNSTRESSED", stress.CLITICS)
    text += kotlin_set("HYPHEN_ENDINGS", stress.ENCLITICS)
    text += kotlin_set("HYPHEN_STARTS", stress.PROCLITICS)
    text = "\n".join(wrap(line) for line in text.split("\n"))
    KOTLIN.write_text(text + "}\n", encoding="utf-8", newline="\n")


def wrap(line, width=130):
    out = ""
    while len(line) > width:
        cut = line.rfind(", ", 0, width) + 1
        if cut <= 0:
            break
        out += line[:cut] + "\n"
        line = "        " + line[cut + 1:]
    return out + line


def export_golden():
    rng = random.Random(1)
    words = [rng.choice(list(readings)).replace("+", "") for readings in
             rng.sample(list(stress._lexicon().values()), 3000)]
    unknown = ["яндекс", "воббуст", "гринвуд", "ашан", "кудрово", "шушары", "химки"]
    texts = spoken_phrases() + EXTRA + [" ".join(words[i:i + 5]) for i in range(0, len(words), 5)] + unknown
    predicted = {}
    original = stress._predict

    def remember(word):
        predicted[word] = original(word)
        return predicted[word]

    stress._predict = remember
    lines = []
    for text in texts:
        phones = phonemize(text if text[-1] in ".!?…" else text + ".")
        lines.append("\t".join((text, " ".join(map(str, phones.ids)), " ".join(map(str, phones.stress)))))
    lines += [f"#\t{word}\t{reading}" for word, reading in predicted.items() if reading]
    GOLDEN.write_text("\n".join(lines) + "\n", encoding="utf-8", newline="\n")
    print(len(lines), "строк эталона")


def main():
    export_dictionary()
    export_lexicon()
    export_golden()
    source = Path(sys.argv[1]).resolve()
    shutil.copyfile(source / "model.onnx", ASSETS / "tts/voice.onnx")
    accent = resources.files("tiny_voca_ru.frontend") / "data"
    (ASSETS / "tts/accent.onnx").write_bytes((accent / "accent.onnx").read_bytes())
    (ASSETS / "tts/LICENSE-ruaccent").write_bytes((accent / "LICENSE-ruaccent").read_bytes())


if __name__ == "__main__":
    main()
