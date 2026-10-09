"""
Эталон для Kotlin-теста на совпадение (SlotNluParityTest):
результат "точное совпадение + разбор по слотам" (без эмбеддингов) для всех тестовых фраз.

    python export_golden.py   ->  golden_slots.json
"""
import json
from pathlib import Path

from nlu import HybridEngine, Lexicon, SlotParser, load_config

HERE = Path(__file__).parent
CONFIG = HERE.parent.parent / "app" / "src" / "main" / "assets" / "config.json"
TEST_FILES = ["tests_config.json", "tests_holdout.json", "tests_holdout2.json"]


def main():
    engine = HybridEngine(SlotParser(Lexicon()), None, load_config(CONFIG))
    golden, seen = [], set()
    for name in TEST_FILES:
        for case in json.loads((HERE / name).read_text(encoding="utf-8")):
            if case["text"] in seen:
                continue
            seen.add(case["text"])
            res = engine.parse(case["text"])
            golden.append({"text": case["text"], "commands": res.commands, "status": res.status,
                           "temp": res.params.get("temp")})
    (HERE / "golden_slots.json").write_text(json.dumps(golden, ensure_ascii=False, indent=1) + "\n",
                                            encoding="utf-8")
    print(f"golden_slots.json: {len(golden)} phrases")


if __name__ == "__main__":
    main()
