# Home Assistant — голосовое управление воротами и светом

Команды: `gate_open`, `gate_close`, `gate_query`, `yard_light_on`, `yard_light_off`, `yard_light_query`
(группа «Умный дом» в `docs/COMMANDS.md`).

## Как устроено

- `services/homeassistant/HomeAssistantClient.kt` — REST-клиент HA (HttpURLConnection, Gson):
  `GET /api/states/{entity_id}` и `POST /api/services/{domain}/{service}` с `Authorization: Bearer <token>`.
- Декларативные типы action в `config.json`:
  - `ha_query` — состояние сущности в `{param}`; `value_map` переводит open/closed/on/off/unavailable в текст ответа;
  - `ha_service` — вызов сервиса для сущности-алиаса (`entity`), `domain` (можно не указывать — из entity_id), `service`.
- Условие близости: `requires.ha_states` — карта алиас → допустимые состояния.
  HA недоступен или алиас неизвестен → условие не выполнено (fail-safe).
  Короткий кэш состояния (1.5 с), чтобы двойная проверка (до переспроса и перед выполнением) не делала лишних запросов.
- Ворота открываются/закрываются через HA template-button хелперы `button.voice_gate_open/close`
  (жёсткая проверка зоны `person.car in [home, vorota]`; открытие дополнительно включает свет на крыльце,
  если `sun.sun` = `below_horizon`; закрытие свет не трогает). Хелперы созданы через config flow API
  и хранятся в .storage — скрипты/scripts.yaml не используются. Свет — напрямую `light.turn_on/turn_off`.
- Отдельного APK/сервиса нет: провайдер внутри приложения, команды — обычные записи `config.json`.

## Настройки на машине (внешнее хранилище)

`/storage/emulated/0/Android/data/ru.voboost.voice/files/homeassistant.json` (шаблон без секретов —
`scripts/install/homeassistant.example.json`; рабочий файл с токеном — `scripts/install/homeassistant.json`,
он в `.gitignore`):

```json
{
  "url": "https://ha.example.org",
  "token": "<long-lived token>",
  "timeout_ms": 4000,
  "entities": {
    "gate": "cover.car_gates",
    "porch_light": "light.sw_light_hallway_2",
    "car": "person.car",
    "voice_gate_open": "button.voice_gate_open",
    "voice_gate_close": "button.voice_gate_close"
  }
}
```

Файл не входит в APK и не коммитится; после изменения — force-stop приложения
(`adb shell am force-stop ru.voboost.voice`, затем запуск), т.к. конфиг кэшируется в памяти.

## Сторона Home Assistant

- Зона `vorota` (радиус ~160 м, центр — координаты дома) → `zone.vorota`.
  Состояние `person.car` принимается как `home` или `vorota`.
- Скрипты `script.voice_gate_open` / `script.voice_gate_close` с условием
  `person.car in [home, vorota]` — черновик в `D:\Instals\Home Assistant\voice_gate_scripts.yaml`.

## Обновление на машине

Одним батником: `scripts/install/update-app-and-ha.bat [путь\к\homeassistant.json]`
(по умолчанию берёт `scripts/install/homeassistant.json`, иначе `D:\Instals\Home Assistant\homeassistant.json`) — собирает debug APK,
ставит его (adb root, отключение штатных ассистентов, post-install-grants), заливает
homeassistant.json в files/ приложения и перезапускает сервис.

Если APK уже собран, приложение установлено и права выданы — быстрый вариант:
`scripts/install/quick-update-ha.bat [путь\к\homeassistant.json]` (только установка APK,
заливка homeassistant.json и перезапуск).

## Проверка

- `python scripts/gen_commands_doc.py` — обновить `docs/COMMANDS.md`;
- фразы прогнаны через `scripts/nlu_bench` (HybridEngine без модели) — 0 ошибок, соседние команды
  («включи свет» → `reading_lamp_on`, «включи подсветку» → `ambient_light_on`) не затронуты.
