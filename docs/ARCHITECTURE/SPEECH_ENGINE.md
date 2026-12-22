# Речевые движки

Оба движка работают офлайн, модели лежат в APK (`app/src/main/assets/`).

| Задача | Движок | Модель | Интерфейс |
|--------|--------|--------|-----------|
| Распознавание | Vosk | `vosk-model-small-ru-0.22/` | `IRecognitionEngine` |
| Голос | tiny-voca-ru на ONNX Runtime | `tts/` | `ISpeechEngine` |
| Голос, запасной | системный TTS Android | — | `ISpeechEngine` |

## Распознавание

`RecognitionServiceFactory` создаёт `VoskRecognitionEngine`. Vosk читает модель только из файлов,
поэтому `VoskModelLoader` при первом запуске распаковывает её во внутреннюю память (около 1,5 с).

Пока ассистент говорит, распознавание выключено (`Mode.MUTED`), чтобы он не слышал себя.

Ключевую фразу слушает отдельный облегчённый распознаватель с грамматикой. При
`activation.button_only: true` его нет, и в простое микрофон выключен.

## Голос

`SpeechServiceFactory` выбирает движок по `tts.offline.engine`: `voca` или `system`.
Если голос не загрузился, в логе будет `Voice failed`: ассистент молчит, но команды выполняет.

Путь фразы в `engine/voca/`, шаги до звука собирает `Phonemizer`:

```
текст → SpokenText (числа и знаки словами)
      → Accents (ударения: правки из config.json, StressDictionary, модель accent.onnx)
      → Pronunciation (буквы в фонемы)
      → VocaSpeechEngine (звук 24 кГц)
```

`PcmSpeechEngine` делит текст на предложения, добавляет паузы и воспроизводит звук.
Время синтеза пишется в лог: `Synthesis: 85 ms for 693 ms of audio`.

### Настройки `tts.offline`

| Параметр | Значение |
|----------|----------|
| `voice` | `male` или `female` |
| `rate`, `pitch`, `intonation` | Скорость, высота, живость; 1.0 — обычные |
| `sentence_pause_ms` | Пауза между предложениями |
| `pronunciation` | Как читать слово: `"замок": "зам+ок"`, плюс стоит перед ударной гласной |

Ударение можно поставить и прямо во фразе: `"listening_continue": "Д+аа?"`.
Новые фразы проверяйте на слух: в словаре ударений встречаются ошибки.

### Проверка

На машине, без выполнения команд:

```bash
adb shell "am broadcast -n ru.voboost.voice/.VoiceCommandReceiver -a ru.voboost.voice.SPEAK --es text 'Проверка голоса'"
```

На компьютере — `scripts/tools/tts_console.py`. Файлы модели готовит `scripts/tools/export_tiny_voca.py`,
он же пишет эталон для теста `PhonemizerTest`.

## Как добавить движок

1. Реализуйте `ISpeechEngine` (для готового PCM удобнее наследовать `PcmSpeechEngine`) или `IRecognitionEngine`.
2. Добавьте выбор в `SpeechServiceFactory` или `RecognitionServiceFactory`.
