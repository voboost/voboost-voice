# Настройка

Все настройки лежат в `app/src/main/assets/config.json` и попадают в APK.

## Изменить настройку на машине

Положите на устройство `config.json` **только с отличиями**, он накладывается поверх конфига из APK:

```
/storage/emulated/0/Android/data/ru.voboost.voice/files/config.json
```

```json
{
  "tts": { "offline": { "voice": "female" } },
  "activation": { "context_ms": 12000 }
}
```

После этого перезапустите ассистента. Чтобы вернуть всё как было, удалите файл.

## Разделы

| Раздел | Что настраивает |
|--------|-----------------|
| `audio` | Микрофоны (`multichannel` или `android`), зоны, эхо- и шумоподавление |
| `activation` | Кнопка (`button_keycode`), ключевые фразы, `button_only`, окно продолжения `context_ms` |
| `tts` | Голос, см. [SPEECH_ENGINE.md](../ARCHITECTURE/SPEECH_ENGINE.md) |
| `nlu` | Понимание фраз и время памяти диалога |
| `confirmation` | Переспрос «да/нет» |
| `phrases` | Общие ответы ассистента |
| `commands` | Команды |
| `warnings` | Голосовые предупреждения |
| `recorder` | Запись событий и фраз для разбора |

## Команда

```json
{
  "id": "headlights_off",
  "enabled": true,
  "patterns": ["выключи фары", "погаси фары"],
  "action": {
    "type": "vehicle_toggle",
    "state": "OUT_LAMP_OFF",
    "status_source": "vehicle_state",
    "status": "LAMP_SWITCH_POSITION_FB",
    "target": 3,
    "allowed_zones": ["front_left"]
  },
  "phrases": {
    "success": "Выключаю фары",
    "zone_denied": "Управлять фарами может только водитель"
  }
}
```

Типы действий и их поля описаны в `config/ActionConfig.kt`, проверить конфиг можно скриптом
`scripts/tools/validate_config_actions.py`.

## См. также

- [Ограничения команд](COMMAND_RESTRICTIONS.md)
- [Сценарии](SCENARIOS.md)
- [Home Assistant](../HOME_ASSISTANT.md)
- [Список команд](../COMMANDS.md)
