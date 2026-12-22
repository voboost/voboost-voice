# Voice Assistant for Car - Документация

**Последнее обновление:** 2026-12-23  
**Package:** ru.voboost.voice  

---

## 📖 Оглавление

- [Основные возможности](#-основные-возможности)
- [Архитектура](#-архитектура)
- [Сборка и установка](#-сборка-и-установка)
- [Настройка](#-настройка)
- [Решение проблем](#-решение-проблем)

---

## ✨ Основные возможности

| Функция | Статус | Описание |
|---------|--------|----------|
| 🎤 Голосовое управление | ✅ | Распознавание русской речи (офлайн) |
| 🚗 Управление автомобилем | ✅ | полный список по группам: [COMMANDS.md](COMMANDS.md) |
| 📞 Телефон | ✅ | Звонки по контактам и номерам |
| 🔊 TTS ответы | ✅ | Синтез речи (tiny-voca-ru на ONNX Runtime) |
| 👀 Визуальные эффекты | ✅ | Анимация микрофона |
| 🛣️ TSR (распознавание знаков) | ✅ | Предупреждения о превышении скорости |
| 🎯 Zone Detection | ✅ | Определение зоны говорящего |
| 🔑 Кнопка на руле | ✅ | KEYCODE=16 в config.json |
| 🚀 Автозапуск | ✅ | Запуск при загрузке системы |

**Команды** (полный список с фразами и ограничениями — [COMMANDS.md](COMMANDS.md), собирается
скриптом `python scripts/gen_commands_doc.py`): климат, сиденья и руль, окна и люк, двери и багажник, свет,
режимы движения и энергии, сценарии (мойка, отдых, кемпинг, курение и др.), подвеска и батарея,
навигация, телефон, музыка, вопросы о машине; плюс голосовые предупреждения.

---

## 🧠 Архитектура

Как устроен код, путь команды и состояния диалога: [ARCHITECTURE/OVERVIEW.md](./ARCHITECTURE/OVERVIEW.md).
Распознавание и голос: [ARCHITECTURE/SPEECH_ENGINE.md](./ARCHITECTURE/SPEECH_ENGINE.md).

---

## 🚀 Сборка и установка

```bash
./gradlew assembleDebug
scripts/install/VoboostVoiceAssistant-install.bat
```

Модели и конфиг лежат в APK. Подробно, включая доступ к четырём микрофонам: [SETUP/INSTALLATION.md](./SETUP/INSTALLATION.md).

---

## ⚙️ Настройка

### Конфигурация команд

Команды настраиваются в `app/src/main/assets/config.json`, отличия для машины — отдельным файлом:
[SETUP/CONFIGURATION.md](SETUP/CONFIGURATION.md).

Пример команды:

```json
{
  "id": "charge_port_open",
  "enabled": true,
  "patterns": [
    "открой лючок зарядки",
    "открой порт зарядки"
  ],
  "action": {
    "requires": { "gear": ["Parking"], "phrase": "Зарядку можно открыть только на паркинге" },
    "type": "vehicle_state",
    "state": "IVI_CHRG_PORT_CAP",
    "value": 1,
    "allowed_zones": ["front_left"]
  },
  "phrases": {
    "success": "Открываю лючок зарядки"
  }
}
```

Типы действий описаны в `app/src/main/java/ru/voboost/voice/config/ActionConfig.kt`.
Ограничения (место говорящего, передача, скорость, сигналы машины, переспрос) —
[SETUP/COMMAND_RESTRICTIONS.md](SETUP/COMMAND_RESTRICTIONS.md).
Несколько действий одной фразой — сценарии в `scenarios.json`, см. [SETUP/SCENARIOS.md](SETUP/SCENARIOS.md).

---

## 🐛 Решение проблем

Полный раздел с решением проблем: [SETUP/TROUBLESHOOTING.md](./SETUP/TROUBLESHOOTING.md)

### Частые проблемы:

| Проблема | Решение |
|---------|---------|
| Сервис не запускается | Проверить разрешения |
| Голос не работает | Найти в логе `Voice failed`: там причина |
| Кнопка на руле не реагирует | Проверить `activation.button_keycode` в `config.json` (по умолчанию 16) |
| Звуки не слышны | Проверить разрешение SYSTEM_ALERT_WINDOW |

---

## 📚 Дополнительная документация

- [TECH_DEBT.md](./TECH_DEBT.md) - Технический долг: приоритеты, риски, решения
- [ROADMAP.md](./ROADMAP.md) - План развития
- [ARCHITECTURE/](./ARCHITECTURE/) - Архитектурные документы
- [FEATURES/](./FEATURES/) - Описание функций
- [SETUP/](./SETUP/) - Установка и настройка
- [TECHNICAL_ANALYSIS/](./TECHNICAL_ANALYSIS/) - Технические детали

---

## 📞 Поддержка

**Author:** Voboost Team  
**License:** [LICENSE](../LICENSE)
