"""
Эталон для Kotlin-теста на совпадение (SlotNluParityTest):
результат "точное совпадение + разбор по слотам" (без эмбеддингов) для всех тестовых фраз.

    python export_golden.py   ->  golden_slots.json
"""
import json
from pathlib import Path

from nlu import DialogEngine, HybridEngine, Lexicon, SlotParser, load_config

HERE = Path(__file__).parent
CONFIG = HERE.parent.parent / "app" / "src" / "main" / "assets" / "config.json"
TEST_FILES = ["tests_config.json", "tests_holdout.json", "tests_holdout2.json", "tests_new_commands.json"]


def main():
    engine = HybridEngine(SlotParser(Lexicon()), None, load_config(CONFIG))
    golden, seen = [], set()
    for name in TEST_FILES:
        for case in json.loads((HERE / name).read_text(encoding="utf-8")):
            if case["text"] in seen:
                continue
            seen.add(case["text"])
            res = engine.parse(case["text"])
            params = list(res.command_params) + [{}] * (len(res.commands) - len(res.command_params))
            if res.commands == ["?"]:
                params = [{}]
            golden.append({"text": case["text"], "commands": res.commands, "status": res.status,
                           "temp": res.params.get("temp"), "params": params})
    (HERE / "golden_slots.json").write_text(json.dumps(golden, ensure_ascii=False, indent=1) + "\n",
                                            encoding="utf-8")
    print(f"golden_slots.json: {len(golden)} phrases")

    # диалоги: контекст между фразами (SlotDialog)
    dialog_engine = DialogEngine(engine)
    dialogs = []
    for d in json.loads((HERE / "tests_dialog.json").read_text(encoding="utf-8")):
        dialog_engine.reset()
        turns = []
        for turn in d["turns"]:
            res = dialog_engine.turn(turn["text"], turn.get("pause_sec", 0))
            turns.append({"text": turn["text"], "pause_sec": turn.get("pause_sec", 0), "commands": res.commands})
        dialogs.append({"name": d["name"], "turns": turns})
    (HERE / "golden_dialog.json").write_text(json.dumps(dialogs, ensure_ascii=False, indent=1) + "\n",
                                             encoding="utf-8")
    print(f"golden_dialog.json: {len(dialogs)} dialogs")


if __name__ == "__main__":
    main()
