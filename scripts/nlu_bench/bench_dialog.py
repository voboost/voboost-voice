"""
Прогон диалоговых тестов (контекст между фразами: отмена, исправление, продолжение, повтор).

    python bench_dialog.py [--show-errors] [--onnx]

Каждая фраза диалога — после кнопки/слова активации; pause_sec — пауза перед фразой.
"""
import argparse
import json
import sys
from collections import defaultdict
from pathlib import Path

from nlu import CLARIFY, DialogEngine, HybridEngine, Lexicon, OnnxEmbeddingMatcher, SlotParser, load_config

HERE = Path(__file__).parent
CONFIG = HERE.parent.parent / "app" / "src" / "main" / "assets" / "config.json"


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--tests", default="tests_dialog.json")
    ap.add_argument("--show-errors", action="store_true")
    ap.add_argument("--onnx", action="store_true", help="гибрид с моделью из APK")
    args = ap.parse_args()

    commands = load_config(CONFIG)
    matcher = OnnxEmbeddingMatcher(CONFIG.parent / "nlu", commands) if args.onnx else None
    engine = DialogEngine(HybridEngine(SlotParser(Lexicon()), matcher, commands, 0.85))
    dialogs = json.loads((HERE / args.tests).read_text(encoding="utf-8"))

    turns_ok = turns_n = dialogs_ok = 0
    by_cat = defaultdict(lambda: [0, 0])
    errors = []
    for d in dialogs:
        engine.reset()
        all_ok = True
        for i, turn in enumerate(d["turns"]):
            res = engine.turn(turn["text"], turn.get("pause_sec", 0))
            got = res.commands
            ok = got == turn["expected"]
            turns_n += 1
            turns_ok += ok
            if not ok:
                all_ok = False
                errors.append((d["category"], d["name"], i, turn["text"], turn["expected"], got, res.trace))
        dialogs_ok += all_ok
        by_cat[d["category"]][0] += all_ok
        by_cat[d["category"]][1] += 1

    print(f"dialogs {dialogs_ok}/{len(dialogs)} ({dialogs_ok / len(dialogs):.1%})   "
          f"turns {turns_ok}/{turns_n} ({turns_ok / turns_n:.1%})")
    print("   " + "  ".join(f"{c}:{ok}/{n}" for c, (ok, n) in sorted(by_cat.items())))
    if args.show_errors:
        for cat, name, i, text, exp, got, trace in errors:
            print(f"   ✗ [{cat}] {name} #{i} '{text}' expected={exp} got={got}")
            print(f"       {trace}")


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    main()
