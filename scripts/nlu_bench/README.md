# NLU-стенд

Проверка понимания фраз без сборки и машины. Python-логика (`nlu.py`) — эталон для Kotlin
(`app/src/main/java/ru/voboost/voice/nlu/slots/`), совпадение проверяет `SlotNluParityTest`.

## Файлы

| Файл | Назначение |
|---|---|
| `app/src/main/assets/lexicon.json` | словарь слотов — **единственная копия**, её читают и стенд, и приложение |
| `app/src/main/assets/config.json` | команды, шаблоны, действия |
| `nlu.py` | нормализация, разбор по слотам, эмбеддинги, порт старого NLUOrtEngine |
| `bench.py` | метрики: точность на командах, ложные срабатывания, уточнения |
| `tests_holdout*.json` | независимые тестовые наборы (написаны без доступа к словарю) |
| `tests_config.json` | все шаблоны из config.json |
| `export_onnx.py` | rubert-tiny2 -> `assets/nlu/encoder.onnx` (int8, ~29 МБ) + `tokenizer.json` |
| `export_golden.py` | эталоны `golden_slots.json` и `golden_dialog.json` для Kotlin-теста |
| `tests_dialog.json`, `bench_dialog.py` | диалоги: отмена, исправление, продолжение, повтор (контекст между фразами) |

## Порядок работы

```bash
cd scripts/nlu_bench
# 1. Правим lexicon.json / config.json, смотрим метрики и ошибки
python bench.py --tests tests_holdout2.json --engine slots --show-errors
python bench.py --tests tests_holdout.json --models onnx --threshold 0.85   # гибрид как в APK
python bench_dialog.py --show-errors                                       # контекст между фразами
# 2. Обновляем эталон и проверяем, что Kotlin совпадает с Python
python export_golden.py
cd ../.. && ./gradlew :app:testDebugUnitTest --tests "*SlotNluParityTest"
```

Цель: точность на командах >= 95%, ложные срабатывания <= 3%.
Новые тестовые фразы лучше писать до правок словаря — иначе метрика становится оптимистичной.
