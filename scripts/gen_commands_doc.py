"""
Список голосовых команд по группам -> docs/COMMANDS.md (из app/src/main/assets/config.json).

    python scripts/gen_commands_doc.py

Группа определяется по id команды (GROUPS). Новая команда без подходящей группы попадает в «Прочее».
"""
import json
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
CONFIG = ROOT / "app" / "src" / "main" / "assets" / "config.json"
OUT = ROOT / "docs" / "COMMANDS.md"
EXAMPLES = 3

# (название группы, регулярное выражение для id) — первая подходящая группа
GROUPS = [
    ("Климат", r"^(ac_|rear_defrost|fragrance)"),
    ("Сиденья и руль", r"^(seat_|steering_)"),
    ("Окна, люк, шторка", r"^(window_|sunroof_|sunshade_)"),
    ("Двери, багажник, лючки", r"^(trunk_|doors_|child_lock|charge_port|fuel_tank)"),
    ("Свет", r"^(headlights_|auto_high_beam|rear_fog|ambient_light|reading_lamp)"),
    ("Умный дом", r"^(gate_|yard_light_)"),
    ("Режимы движения и энергии", r"(_driving_mode|_soc_mode|^regen_level_)"),
    ("Сценарии", r"(_smart_mode|^camp_mode_off|^leisure_mode_off|^wash_mode_off|^power_hold|^smoking_mode)"),
    ("Подвеска и батарея", r"^(easy_exit|battery_precondition)"),
    ("Навигация", r"^(navigate|open_navigator)"),
    ("Телефон", r"^phone_"),
    ("Музыка", r"^media_"),
    ("Вопросы о машине и времени", r"_query$"),
]
OTHER = "Прочее"

# Команды, которые на успех молчат (музыка — чтобы не перебивать трек): что делают
SILENT = {
    "media_next": "Следующий трек",
    "media_previous": "Предыдущий трек",
    "media_pause": "Пауза",
    "media_resume": "Продолжить воспроизведение",
}

ZONES = {"front_left": "водитель", "front_right": "передний пассажир",
         "second_left": "задний левый", "second_right": "задний правый"}
SOC = "BMS_SOC_DISPLAY"


def group_of(cmd_id):
    for name, pattern in GROUPS:
        if re.search(pattern, cmd_id):
            return name
    return OTHER


def restrictions(action):
    if not action:
        return ""
    parts = []
    req = action.get("requires") or {}
    gear = req.get("gear")
    if gear == ["Parking"]:
        parts.append("только паркинг")
    elif gear:
        parts.append("передача: " + ", ".join(gear))
    if req.get("max_speed") is not None:
        parts.append(f"скорость ≤ {req['max_speed']}")
    for name, value in (req.get("min_states") or {}).items():
        parts.append(f"заряд ≥ {value}%" if name == SOC else f"{name} ≥ {value}")
    for name, values in (req.get("states") or {}).items():
        parts.append(f"{name} = {', '.join(map(str, values))}")
    for alias, values in (req.get("ha_states") or {}).items():
        parts.append(f"дом: {alias} = {', '.join(values)}")
    zones = action.get("allowed_zones")
    if zones:
        parts.append("только " + ", ".join(ZONES.get(z, z) for z in zones))
    return "; ".join(parts)


def what(cmd):
    phrases = cmd.get("phrases") or {}
    text = phrases.get("success") or (SILENT[cmd["id"]] + " (без ответа)" if cmd["id"] in SILENT else "")         or phrases.get("ambiguous") or ""
    # Склонение {temp:градус,градуса,градусов} -> последняя форма
    text = re.sub(r"\{\w+:(?:[^},]*,)*([^},]*)\}", r"\1", text)
    return text.replace("{", "‹").replace("}", "›")


def rule_phrase(rule):
    """Одна фраза или несколько: по значению сигнала (phrases) или по полю (fields, двери)"""
    if rule.get("phrase"):
        return rule["phrase"]
    variants = rule.get("phrases") or rule.get("fields") or {}
    return " / ".join(variants.values())


def examples(cmd):
    return ", ".join(f"«{p}»" for p in cmd["patterns"][:EXAMPLES]).replace("{", "‹").replace("}", "›")


def cell(text):
    return text.replace("|", "\\|")


def main():
    config = json.loads(CONFIG.read_text(encoding="utf-8"))
    commands = [c for c in config["commands"] if c.get("enabled")]
    grouped = {}
    for cmd in commands:
        grouped.setdefault(group_of(cmd["id"]), []).append(cmd)
    order = [name for name, _ in GROUPS] + [OTHER]

    lines = [
        "# Голосовые команды",
        "",
        f"Команд: **{len(commands)}**, шаблонов фраз: **{sum(len(c['patterns']) for c in commands)}**. "
        "Файл собирается из `app/src/main/assets/config.json`: `python scripts/gen_commands_doc.py`.",
        "",
        "«Что делает» — ответ ассистента при успехе; ‹place›, ‹temp› и т.п. — слова из фразы. "
        "Фразы — первые примеры, полный список в `patterns` команды. "
        "Ограничения описаны в [SETUP/COMMAND_RESTRICTIONS.md](SETUP/COMMAND_RESTRICTIONS.md), "
        "сценарии из нескольких команд — в [SETUP/SCENARIOS.md](SETUP/SCENARIOS.md).",
        "",
        "## Группы",
        "",
    ]
    lines += [f"- [{name}](#{name.lower().replace(' ', '-').replace(',', '')}) — {len(grouped[name])}"
              for name in order if name in grouped]
    for name in order:
        if name not in grouped:
            continue
        lines += ["", f"## {name}", "", "| Команда | Что делает | Фразы | Ограничения |", "|---|---|---|---|"]
        for cmd in grouped[name]:
            lines.append(f"| `{cmd['id']}` | {cell(what(cmd))} | {cell(examples(cmd))} "
                         f"| {cell(restrictions(cmd.get('action')))} |")

    rules = [r for r in (config.get("warnings") or {}).get("rules", []) if r.get("enabled")]
    if rules:
        lines += ["", "## Предупреждения (ассистент говорит сам)", "",
                  "| Правило | Фраза | Группа |", "|---|---|---|"]
        for rule in rules:
            lines.append(f"| `{rule['id']}` | {cell(rule_phrase(rule))} | {rule.get('group', '')} |")

    OUT.write_text("\n".join(lines) + "\n", encoding="utf-8")
    print(f"{OUT.relative_to(ROOT)}: {len(commands)} commands, {len(rules)} warnings")


if __name__ == "__main__":
    main()
