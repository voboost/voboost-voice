# Архитектура

Код: `app/src/main/java/ru/voboost/voice/`. Всё работает на устройстве, без интернета
(исключение — команды Home Assistant).

## Путь команды

```
Кнопка на руле (CAN) или ключевая фраза
        ↓
audio/                  IAudioSource: 4 микрофона, зона говорящего, эхо- и шумоподавление
        ↓ PCM 16 кГц
services/recognition/   RecognitionService → Vosk → текст
        ↓
nlu/                    NLUSlotEngine → одна или несколько команд из config.json
        ↓
executor/               VehicleCommandExecutor: проверки, действие, отмена
        ↓
CAN / Intent / QGBus / медиа / Home Assistant
        ↓
services/speech/        SpeechService → tiny-voca-ru → ответ голосом
```

Переходами между шагами управляет `states/StateMachine.kt`, всё вместе собирает `VoboostVoiceService.kt`.

## Пакеты

| Пакет | Что внутри |
|-------|------------|
| `audio` | Источники звука, зона говорящего, WebRTC APM, громкость, отслеживание звонков |
| `config` | Модели и загрузка `config.json`, `scenarios.json` |
| `engine` | Движки: `vosk` (распознавание), `voca` и `system` (голос) |
| `services/recognition`, `services/speech` | Режимы распознавания, очередь фраз |
| `nlu` | Разбор фразы: `slots` — правила по `lexicon.json`, плюс нейросеть |
| `executor` | Выполнение команд, ограничения, отмена последней фразы |
| `services/canbus`, `audiopolicy`, `qgbus` | Подключение к сервисам машины |
| `services/homeassistant` | Команды умного дома |
| `services/warnings` | Голосовые предупреждения по сигналам CAN, самописец событий |
| `services/logging` | Лог фраз |
| `states` | Состояния диалога |

## Состояния диалога

| Состояние | Что происходит | Куда дальше |
|-----------|----------------|-------------|
| `IDLE` | Ждёт кнопку или ключевую фразу | `ACTIVATED` |
| `ACTIVATED` | Приглушает музыку, говорит «Слушаю» или «Даа?» | `LISTENING_COMMAND` |
| `LISTENING_COMMAND` | Слушает и разбирает фразу | `EXECUTING_COMMAND`, `CONFIRMATION`, `AMBIGUOUS`, `RETRY_COMMAND`, `UNSUPPORTED`, `TIMEOUT` |
| `CONFIRMATION` | Переспрашивает «да/нет» | `EXECUTING_COMMAND`, `CANCEL` |
| `AMBIGUOUS` | Уточняет, какая из похожих команд нужна | `LISTENING_COMMAND` |
| `RETRY_COMMAND` | «Не понял, повторите» | `LISTENING_COMMAND` |
| `EXECUTING_COMMAND` | Выполняет и отвечает; команды одной фразы идут по очереди | `IDLE` |
| `CANCEL`, `COMMAND_ERROR`, `KEYWORD_ERROR`, `UNSUPPORTED`, `TIMEOUT` | Говорит, что не вышло (`CancelState`) | `IDLE` |

Повторное нажатие кнопки отменяет диалог; команду, которая уже выполняется, оно не прерывает.

**Продолжение.** Если нажать кнопку в течение `activation.context_ms` (8 с) после успешной команды,
ассистент отвечает `phrases.listening_continue` («Даа?») и помнит её: можно сказать «и руля».
Разбор фраз хранит память дольше: `nlu.continuation_ttl_sec` (30 с), отмену — `nlu.undo_ttl_sec` (60 с).

## Понимание фраз

`nlu.engine`: `slots` (по умолчанию) или `parser` (простое сравнение с шаблонами).

`NLUSlotEngine` проверяет по порядку:

1. Свободный текст («проложи маршрут до …») — `FreeTextMatcher`.
2. Отмена, исправление, повтор, продолжение — `SlotDialog`.
3. Точное совпадение с шаблоном из `config.json`, затем разбор по словам из `lexicon.json` — `SlotNlu`, `SlotParser`.
4. Нейросеть rubert-tiny2, если слова знакомы, а команда не собралась — `SlotPatternMatcher`.

Логика пунктов 2–3 повторяет `scripts/nlu_bench/nlu.py`, совпадение проверяют тесты.

## Выполнение команд

`VehicleCommandExecutor` ищет Kotlin-обработчик команды (звонки, температура, режимы движения),
а если его нет — выполняет блок `action` из `config.json` через `ConfigActionHandler`.

Каждый тип действия — отдельный класс `IActionHandler` в `executor/handlers/config/actions/`.
Чтобы добавить новый тип, напишите класс и внесите его в список в `ActionHandlers.kt`.

## Где что настраивается

- Команды, фразы, голос, микрофоны: [CONFIGURATION.md](../SETUP/CONFIGURATION.md)
- Ограничения команд: [COMMAND_RESTRICTIONS.md](../SETUP/COMMAND_RESTRICTIONS.md)
- Сценарии: [SCENARIOS.md](../SETUP/SCENARIOS.md)

## См. также

- [Речевые движки](SPEECH_ENGINE.md)
- [Уведомления на экране: QGBus](QGBUS_INTEGRATION.md)
- [Захват четырёх микрофонов](../TECHNICAL_ANALYSIS/NATIVE_MIC_HOTWORD.md)
