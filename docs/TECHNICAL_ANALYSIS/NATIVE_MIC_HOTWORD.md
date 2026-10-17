# Запись 4 микрофонов через libSpeechRecord4Mic

**Дата:** 2026-10-17
**Коммиты:** `917ae8b`, `45a735e`, `c9ed823` (ветка `feat/config-actions-smoking-mode`)
**Статус:** работает на машине (H97C, FW 6.11.1): запись 6 каналов, распознавание команд, голосовые предупреждения. Определение зоны говорящего — неточное, см. [план калибровки](#8-план-калибровки-микрофонов-отложено).

---

## 1. Итог

| Что | Состояние |
|---|---|
| Запись через нативную библиотеку `libSpeechRecord4Mic.so` | ✅ 4 микрофона + 2 опорных канала, 16 кГц |
| Краш SIGSEGV в `AudioRecorder_startRecord()` | ✅ устранён (патч библиотеки + проверки в Java) |
| Распознавание команд (Vosk) | ✅ «закрой окно», «открой окно», ключевое слово «привет машина» |
| Автозапуск, перезапуск сервиса в фоне | ✅ проверено (`reboot`, `kill -9`) |
| Логи предупреждений для разбора поездок | ✅ самописец CAN с ротацией |
| Определение зоны говорящего | ⚠ неточно, калибровка отложена |
| Ключевое слово «привет воях» | ⚠ Vosk слышит «привет моя/во» (слова нет в словаре модели), надёжнее «привет машина» |

---

## 2. Почему падало

Библиотека из штатного QGSpeechService записывает через OpenSL ES с пресетом `VOICE_RECOGNITION` (3).
В прошивке H97C `libwilhelm.so` отображает пресеты в источники нестандартно:

| Пресет OpenSL | Источник Android |
|---|---|
| 0 NONE, 1 GENERIC | `DEFAULT` (0) |
| 2 CAMCORDER | `CAMCORDER` (5) |
| **3 VOICE_RECOGNITION** | **`HOTWORD` (1999)** |
| 4 VOICE_COMMUNICATION | `VOICE_COMMUNICATION` (7) |
| 5 UNPROCESSED | `UNPROCESSED` (9) |

`HOTWORD` требует привилегированного `CAPTURE_AUDIO_HOTWORD` (`signature|privileged`). У штатного сервиса оно есть (uid system),
у обычного приложения — нет: `AudioPolicyService::getInputForAttr` → `BAD_VALUE (-22)`.
Библиотека не проверяет ошибки OpenSL ES (create / realize / GetInterface) и продолжает работу с NULL-интерфейсами → SIGSEGV.

Проверено на машине: с источниками `DEFAULT`/`MIC`/`UNPROCESSED` запись открывается без привилегий, но HAL заполняет **только канал 2**,
остальные 5 — цифровой ноль. Все 4 микрофона и опорные каналы приходят только для `HOTWORD`
(устройство в политике — `AUDIO_DEVICE_IN_FM_TUNER`, маска `AUDIO_CHANNEL_IN_6` = `0xfc`).

---

## 3. Как получили HOTWORD

### 3.1. Privileged-приложение через системную заглушку

- `pm grant` для `signature|privileged` не работает. Объявить разрешение в своём манифесте нельзя: его владелец — пакет `android`.
- Полный APK (~135 МБ) на системный раздел не помещается: свободно ~50 МБ.
- Решение: в `/system/priv-app/VoboostVoice/` лежит **заглушка** `ru.voboost.voice` (~8 КБ, `versionCode 1`, без кода).
  Полное приложение (`versionCode 2`) ставится поверх обычным `adb install` и становится обновлением системного приложения:
  живёт в `/data`, но имеет флаги `SYSTEM UPDATED_SYSTEM_APP PRIVILEGED` и получает privileged-разрешения, которые запросила заглушка.
- `/system/etc/permissions/privapp-permissions-voboost.xml` — allowlist.

⚠ **`ro.control_privapp_permissions=enforce`:** каждое privileged-разрешение приложения должно быть в трёх местах, иначе `system_server` не загрузится:

| Файл | |
|---|---|
| `app/src/main/AndroidManifest.xml` | `uses-permission` |
| `scripts/install/stub/AndroidManifest.xml` | `uses-permission` |
| `scripts/install/stub/privapp-permissions-voboost.xml` | `permission` |

Сейчас это `CAPTURE_AUDIO_HOTWORD`, `CAR_POWER`, `CAR_VENDOR_EXTENSION`, `CAR_CONTROL_AUDIO_VOLUME`.

⚠ **Подпись заглушки = подпись приложения** (сейчас debug.keystore этого ПК, `%USERPROFILE%\.android\debug.keystore`).
При несовпадении система при загрузке сочтёт установленное приложение несовместимым с системным пакетом.
Собирая приложение на другом ПК, перенесите тот же keystore.

Откат (если не загружается, но adb жив):
```
adb root
adb shell mount -o rw,remount /
adb shell rm -rf /system/priv-app/VoboostVoice /system/etc/permissions/privapp-permissions-voboost.xml
adb reboot
```

### 3.2. Роль ассистента

Без неё дорожка HOTWORD открывается, но AudioPolicyService **глушит** её (в `dumpsys media.audio_flinger` колонка `Sil = s`, в данных нули).
В Android 11 запись HOTWORD в фоне не глушится только у assistant uid — держателя роли `android.app.role.ASSISTANT`
с `CAPTURE_AUDIO_HOTWORD`. Чтобы пакет подходил под роль, нужна activity с `android.intent.action.ASSIST` — `AssistActivity` (сразу закрывается).
`settings put secure assistant` не помогает: AudioService её не отслеживает.

### 3.3. Перезапуск сервиса в фоне

Когда система перезапускает STICKY-сервис сама (`onStartCommand(intent = null)`), у foreground-сервиса нет доступа к микрофону
(`getInputForAttr: recording not allowed`, `curCapability=---`) — ограничение Android 11 «while-in-use», роль его не снимает.
Сервис на мгновение запускает `BootActivity`, `MultiChannelAudioSource` повторяет старт и успевает открыть запись. Уже открытую запись система не отбирает.
Для старта activity из фона нужен appop `SYSTEM_ALERT_WINDOW = allow`.

---

## 4. Изменения в коде

### Патч библиотеки — `scripts/tools/patch_speech_record.py`

В `AudioRecorder_startRecord()` все обработчики ошибок OpenSL ES (create, android config, realize, buffer queue, record itf, register callback)
перенаправлены в общий блок: «запущено = 1 → `AudioRecorder_stopRecord()` (освобождает объекты OpenSL) → выход».
Пресет оставлен штатный (3 → HOTWORD), необязательный аргумент скрипта меняет его для экспериментов. Повторный запуск безопасен.

### `MultiChannelAudioSource`

- Перед native-стартом — пробный `AudioRecord` с источником HOTWORD: если система не даёт микрофон, native не вызывается, повтор через 3 с.
  Нужно потому, что `startAudioRecord()` всегда возвращает 0.
- Сторож: нет данных 2 с после старта → остановка и повтор.
- `output_channel = -2` — моно для распознавания = среднее 4 микрофонов; `output_gain_db` — усиление с ограничением.
  Сырой HOTWORD-поток без AGC/шумоподавления очень тихий: фон ≈ −52 dBFS, речь ≈ −28 dBFS.
- Отладочный дамп пишет рядом `mono_<время>.pcm` — ровно то, что уходит в распознавание.

### `AudioBuffer` — главный баг распознавания

- Ёмкость кольцевого буфера была 8 с × 16000 × 2 = **256000 байт — не степень двойки**, а позиции считались маской `capacity - 1`.
  Звук перемешивался кусками по 2–6 КБ, Vosk получал «нарезку» («зоопарк», «препод» вместо команд).
  Теперь ёмкость округляется вверх до степени двойки (262144).
- При переполнении сдвигается `head` (раньше чтение шло со старых данных).
- Порог тишины адаптивный: речь — пик выше max(порог, уровень шума × 3). Уровень шума: быстро вниз, медленно вверх.

### `RecognitionService`

Vosk больше не вызывается из аудио-колбэка. Колбэк библиотеки — OpenSL-поток с одним буфером: пока там шло декодирование, звук терялся,
и тот же экземпляр Vosk параллельно вызывался из `recognitionLoop`. Теперь колбэк только пишет в буфер и ставит флаг конца фразы.

### Конфиг (`audio`)

```json
"audio": {
  "source": "multichannel",
  "mic_zones": ["front_left", "front_right", "second_left", "second_right"],
  "mic_gains": [1.0, 1.0, 1.0, 1.0],
  "output_channel": -2,
  "output_gain_db": 20,
  "speech_threshold_db": -40,
  "zone_window_ms": 2000
}
```

⚠ `config.json` на карте (`Android/data/ru.voboost.voice/files/`) перекрывает конфиг из APK — менять в обоих местах.

---

## 5. Установка и обновление

| Скрипт | Когда |
|---|---|
| `scripts/install/install-system-stub.bat` | **один раз на машину**: сверяет подпись готовой заглушки `stub/VoboostVoiceStub.apk` с `app-debug.apk`, кладёт заглушку и allowlist в `/system`, перезагружает, проверяет |
| `scripts/install/VoboostVoiceAssistant-install.bat` | полная установка: APK, модели, конфиг, права |
| `scripts/install/install-update.bat` | обновление APK |
| `scripts/install/post-install-grants.bat` | вызывается из двух предыдущих: роль ASSISTANT, appops `SYSTEM_ALERT_WINDOW`/`RECORD_AUDIO`, владелец `Android/data/<pkg>`, проверка `CAPTURE_AUDIO_HOTWORD` |
| `scripts/install/stub/build-stub.bat` | пересборка заглушки — только при изменении privileged-разрешений; затем скопировать `stub/build/VoboostVoiceStub.apk` в `stub/` |

Проверка после установки:
```
adb shell dumpsys package ru.voboost.voice | findstr "PRIVILEGED CAPTURE_AUDIO_HOTWORD"
adb shell dumpsys role | findstr -A2 ASSISTANT
adb shell dumpsys media.audio_flinger | findstr 7CF      :: дорожка HOTWORD, колонка Sil должна быть n
```

---

## 6. Диагностика звука

1. Дамп: `adb shell am broadcast -a ru.voboost.voice.DUMP_AUDIO --ei seconds 20`
   → `Android/data/ru.voboost.voice/files/dump/raw6ch_<время>.pcm` (s16le, 16 кГц, 6 каналов) и `mono_<время>.pcm` (поток в распознавание).
   В logcat раз в секунду — громкость каналов (`Levels dBFS ch0..ch5`).
   Забирать под root: `adb root`, путь `/data/media/0/Android/data/ru.voboost.voice/files/dump/`.
2. Прогнать дамп через Vosk на ПК (та же модель `models/vosk/vosk-model-small-ru-0.22`, `pip install vosk numpy`).
   Если на ПК распознаётся, а в приложении нет — проблема в конвейере приложения, а не в звуке. Именно так нашёлся баг `AudioBuffer`.

---

## 7. Логи предупреждений и боевая проверка

- Самописец CAN включён по умолчанию (`"recorder": { "enabled": true }`): `Android/data/ru.voboost.voice/files/canlog/can_<время>.log`.
  Строки `STATE` / `SPEED` / `RAW` (кадры камеры MPC 0x21A = 538 и 766, только при изменении) / `DOOR` / `TPMS` / ... и
  **`WARN <id> <фраза> speed=N`** — озвученное предупреждение.
- Ротация: файл до 10 МБ, хранятся последние 10 (≤ 100 МБ). Каждый старт сервиса — новый файл.
  Объём: ~250 КБ/ч на стоянке, оценка 1–3 МБ/ч в движении.
- Каждая строка сразу пишется на диск: снимать можно на ходу, файлы переживают перезагрузку (logcat — нет).

Порядок проверки «превышение скорости»:
1. В настройках машины включены распознавание знаков и предупреждение о превышении.
   Правило `speed_over_limit` срабатывает на `ISA_ISLC_STATUS = 7` только при `ISA_ISLC_OVER_SPEED_WARNING_SWITCH = 2`, повтор не чаще 10 с.
2. В поездке: несколько знаков, затем заметное превышение на несколько секунд. Запоминать время: знак, превышение, было ли предупреждение.
3. После поездки, без перезагрузки: `scripts\tools\pull-drive-logs.bat` → `logs\drive_<время>\` (canlog, logcat, crash, выборка строк предупреждений).
4. Разбор: значения ограничений (`RAW 538`), переходы `ISA_ISLC_STATUS` и переключателя, скорость, строки `WARN`.

---

## 8. План калибровки микрофонов (отложено)

**Решение 2026-10-17:** пока ездим как есть; калибровку делаем, если неточная зона начнёт мешать.
Зона влияет только на команды, привязанные к месту («открой окно» — чьё).

### Что известно

- `EnergyZoneDetector` выбирает зону по громкости микрофонов в окне 2 с.
- Порог речи абсолютный (`speech_threshold_db = -40`), а фон в салоне на сыром потоке ≈ −37…−40 dB:
  в голосование попадает шум, зона переключается `front_left ↔ front_right` каждые 20 мс с разницей ~0,1 dB.
- Когда говорил водитель, уровни были `[-28.9, -27.5, -27.3, -31.3]` — громче всех ch2 (`second_left`), разница 0,2 dB.
  Похоже, 4 микрофона — компактный массив в одном месте (потолочная консоль?), а не по микрофону на место.
  Тогда громкость зону не определит.
- Соответствие каналов местам (`mic_zones`) — предположение, не проверено.

### Сбор данных (5 минут, нужен пассажир)

1. Машина стоит, двигатель как в обычной поездке, музыка выключена.
2. На каждом месте по очереди (минимум водитель и передний пассажир; лучше все 4) — дамп 10 с:
   ```
   adb shell am broadcast -a ru.voboost.voice.DUMP_AUDIO --ei seconds 10
   ```
   Во время дампа сказать 2–3 раза одну и ту же фразу («закрой окно»), записать, какой дамп с какого места.
3. Дополнительно: дамп 10 с тишины (никто не говорит) — уровень шума по каналам.
4. Забрать `raw6ch_*.pcm` (`adb root`, `/data/media/0/Android/data/ru.voboost.voice/files/dump/`).

### Анализ на ПК

- Уровни каналов в речи для каждого места относительно шума: есть ли устойчивая разница ≥ 3 dB.
- Задержки между каналами (взаимная корреляция пар микрофонов) для каждого места: различаются ли знаки/величины.
- Опорные каналы ch4/ch5: убедиться, что это сигнал динамиков (для будущего AEC).

### Варианты по результату

| Результат | Что делаем |
|---|---|
| Уровни по местам различаются ≥ 3 dB | Порог речи относительно шума (как в `AudioBuffer`), гистерезис (смена зоны только при перевесе 2–3 dB и удержании), калибровочные `mic_gains`, исправленный `mic_zones` |
| Уровни почти равны, задержки различаются | Определение направления по задержкам (TDOA, GCC-PHAT по парам микрофонов) вместо громкости |
| Не различается ничего | Зона по умолчанию — водитель; для команд «пассажиру» — явное указание места в фразе |

Минимальное улучшение без калибровки (если зона начнёт мешать раньше): порог речи относительно шума + гистерезис в `EnergyZoneDetector`.
Это уберёт дёрганье, но не гарантирует правильную зону.
