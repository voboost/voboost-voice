"""
Тестовый стенд понимания фраз.

    python bench.py                         # все движки, модель по умолчанию
    python bench.py --models minilm rubert-tiny2 e5-small
    python bench.py --engine hybrid --show-errors
    python bench.py --tests tests_holdout.json

Метрики:
  in-domain accuracy — команды (и параметры) совпали полностью (direct, reorder, filler, synonym, multi, param, implicit, query)
  false accept       — на ood/negation выполнена команда (самая плохая ошибка)
  clarify            — на clarify правильно задан уточняющий вопрос
"""
import argparse
import json
import sys
import time
from collections import Counter, defaultdict
from pathlib import Path

from nlu import (CLARIFY, BaselineEngine, EmbeddingMatcher, HybridEngine, Lexicon, OnnxEmbeddingMatcher,
                 SlotParser, load_config)

HERE = Path(__file__).parent
CONFIG = HERE.parent.parent / "app" / "src" / "main" / "assets" / "config.json"

MODELS = {
    "minilm": ("sentence-transformers/paraphrase-multilingual-MiniLM-L12-v2", ""),
    "rubert-tiny2": ("cointegrated/rubert-tiny2", ""),
    "rubert-tiny-turbo": ("sergeyzh/rubert-tiny-turbo", ""),
    "e5-small": ("intfloat/multilingual-e5-small", "query: "),
    "onnx": (str(HERE.parent.parent / "app" / "src" / "main" / "assets" / "nlu"), None),  # модель из APK
}
NEGATIVE = {"ood", "negation", "ood_new"}
TARGET_ACCURACY = 0.95
TARGET_FALSE_ACCEPT = 0.03


def is_correct(case, res) -> bool:
    expected = case["expected"]
    if Counter(res.commands) != Counter(expected):
        return False
    exp_params = case.get("params")
    if isinstance(exp_params, list):  # параметры по командам: {"zone": ..., "level": ...}
        got = res.command_params or [{}] * len(res.commands)
        for exp, actual in zip(exp_params, got):
            if any(str(actual.get(k)) != str(v) for k, v in (exp or {}).items()):
                return False
        return True
    exp_temp = (exp_params or {}).get("temp")
    if exp_temp is not None and "ac_set_temp" in expected:
        return abs(res.params.get("temp", -1) - float(exp_temp)) < 0.01
    return True


def evaluate(name, engine, cases, show_errors=False):
    by_cat = defaultdict(lambda: [0, 0])
    errors = []
    in_ok = in_n = fa = neg_n = soft = cl_ok = cl_n = 0
    t0 = time.perf_counter()
    for case in cases:
        res = engine.parse(case["text"])
        cat = case["category"]
        ok = is_correct(case, res)
        by_cat[cat][0] += ok
        by_cat[cat][1] += 1
        if cat in NEGATIVE:
            neg_n += 1
            if res.commands and res.commands != [CLARIFY]:
                fa += 1
            elif res.commands == [CLARIFY]:
                soft += 1
        elif cat == "clarify":
            cl_n += 1
            cl_ok += ok
        else:
            in_n += 1
            in_ok += ok
        if not ok:
            errors.append((cat, case["text"], case["expected"], res.commands, res.params, res.trace))
    ms = (time.perf_counter() - t0) * 1000 / max(len(cases), 1)

    acc = in_ok / max(in_n, 1)
    far = fa / max(neg_n, 1)
    mark = "OK " if acc >= TARGET_ACCURACY and far <= TARGET_FALSE_ACCEPT else "   "
    print(f"{mark}{name:38s} in-domain {acc:6.1%} ({in_ok}/{in_n})  false-accept {far:5.1%} ({fa}/{neg_n})  "
          f"ood->clarify {soft}  clarify {cl_ok}/{cl_n}  {ms:5.1f} ms/phrase")
    cats = "  ".join(f"{c}:{ok}/{n}" for c, (ok, n) in sorted(by_cat.items()))
    print(f"   {cats}")
    if show_errors:
        for cat, text, exp, got, params, trace in errors:
            print(f"   ✗ [{cat}] '{text}'  expected={exp} got={got} {params or ''}")
            if trace:
                print(f"       {trace}")
    return acc, far


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--tests", default="tests_holdout.json")
    ap.add_argument("--models", nargs="+", default=["minilm"], choices=list(MODELS))
    ap.add_argument("--engine", choices=["all", "baseline", "slots", "hybrid"], default="all")
    ap.add_argument("--threshold", type=float, default=None, help="порог эмбеддингов для hybrid")
    ap.add_argument("--show-errors", action="store_true")
    args = ap.parse_args()

    cases = json.loads((HERE / args.tests).read_text(encoding="utf-8"))
    commands = load_config(CONFIG)
    parser = SlotParser(Lexicon())
    print(f"tests: {len(cases)} ({args.tests}), commands: {len(commands)}, "
          f"цель: in-domain >= {TARGET_ACCURACY:.0%}, false-accept <= {TARGET_FALSE_ACCEPT:.0%}\n")

    if args.engine in ("all", "slots"):
        evaluate("slots only (без точных шаблонов)", parser, cases, args.show_errors)
        evaluate("exact + slots", HybridEngine(parser, None, commands), cases, args.show_errors)

    for key in args.models:
        model_name, prefix = MODELS[key]
        matcher = (OnnxEmbeddingMatcher(Path(model_name), commands) if prefix is None
                   else EmbeddingMatcher(model_name, commands, prefix))
        if args.engine in ("all", "baseline"):
            evaluate(f"baseline (Kotlin) {key}", BaselineEngine(matcher, CONFIG), cases, args.show_errors)
        if args.engine in ("all", "hybrid"):
            thresholds = [args.threshold] if args.threshold else [0.75, 0.80, 0.85, 0.90]
            for thr in thresholds:
                evaluate(f"hybrid {key} thr={thr}", HybridEngine(parser, matcher, commands, thr), cases,
                         args.show_errors)


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    main()
