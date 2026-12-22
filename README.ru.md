# Voboost Voice

[English](README.md) | **Русский**

Бортовой голосовой ассистент для автомобилей Voboost. Распознаёт голосовые
команды и передаёт их в системы автомобиля (климат, окна, режимы движения и
т.д.) через сервисы QGBus и canbus AIDL.

## 📋 Содержание
- [Структура веток](#-структура-веток)
- [Workflow](#-workflow)
- [Установка зависимостей](#-установка-зависимостей)
- [Сборка проекта](#-сборка-проекта)

---

## 🌿 Структура веток

| Ветка | Описание | Использование |
|-------|----------|---------------|
| `main` (protected) | Стабильные релизы | Только для production, PR только с review |
| `feature/development` (default) | Рабочая разработка | Все активные изменения и эксперименты |

### Почему так?

- **`main`** — защищена от случайных изменений. Только после code review и тестирования.
- **`feature/development`** — ваша основная ветка для работы. Здесь все эксперименты, новые функции, багфиксы.

---

## 🔀 Workflow

### Для разработки (все новые изменения):

```bash
# 1. Убедитесь что на feature/development
git checkout feature/development

# 2. Создайте ветку для новой функции/бага
git checkout -b feat/my-new-feature
# или: git checkout -b fix/bug-description

# 3. Работайте в своей ветке, коммитьте изменения
git add .
git commit -m "feat: describe your changes"

# 4. Отправьте ветку на GitHub
git push -u origin feat/my-new-feature

# 5. Создайте Pull Request в feature/development
```

### Для релизов (создание нового release):

```bash
# 1. Убедитесь что feature/development стабилен
git checkout feature/development
git pull origin feature/development

# 2. Слейте изменения в main
git checkout main
git merge feature/development --no-ff -m "Release: v1.x.x"

# 3. Создайте тег и отправьте на GitHub
git tag v1.0.0
git push origin main --tags

# 4. На GitHub создайте Release из тега
```

---

## ⚙️ Установка зависимостей

### Модели

Все модели лежат в APK и в git, отдельно ничего копировать не нужно:

| Модель | Папка в `app/src/main/assets/` |
|--------|--------------------------------|
| Распознавание речи: [vosk-model-small-ru-0.22](https://alphacephei.com/vosk/models) (Apache-2.0) | `vosk-model-small-ru-0.22/`, при первом запуске распаковывается во внутреннюю память |
| Понимание команд: rubert-tiny2 | `nlu/` |
| Голос: [tiny-voca-ru](https://huggingface.co/egnch/tiny-voca-ru) (Apache-2.0) | `tts/`, файлы готовит `scripts/tools/export_tiny_voca.py` |

Настройки голоса — `tts.offline` в `config.json`: `voice` (`male`/`female`),
`rate` (скорость), `pitch` (высота), `intonation` (живость), `sentence_pause_ms` (пауза между предложениями),
`pronunciation` (как читать слово: `"замок": "зам+ок"`).

---

## 🛠️ Сборка проекта

### Автоматическая сборка:

```bash
# Из папки export
cd D:\Projects\Android\MM\6.11.1\export

# Только Debug
VoboostVoiceAssistant\scripts\build-project.bat 1

# Только Release
VoboostVoiceAssistant\scripts\build-project.bat 2

# Оба режима
VoboostVoiceAssistant\scripts\build-project.bat 3
```

### Ручная сборка:

```bash
cd VoboostVoiceAssistant

# Debug APK
./gradlew assembleDebug

# Release APK
./gradlew assembleRelease
```

---

## 📚 Документация

| Документ | Описание |
|----------|----------|
| [docs/README.md](./docs/README.md) | **Основная документация** (установка, настройка, примеры) |
| [docs/ARCHITECTURE/OVERVIEW.md](./docs/ARCHITECTURE/OVERVIEW.md) | Архитектура системы |

---

## ⚠️ Важно

1. **Модели хранятся в репозитории** и попадают в APK, отдельно загружать их не нужно
2. **`main` защищена** — только через Pull Request с review
3. **Все изменения в `feature/development`** — даже небольшие фиксы

---

## 📞 Поддержка

- **Author:** Voboost Team  
- **Documentation:** [docs/README.md](./docs/README.md)

---

*Последнее обновление: 2026-12-23*

## Лицензия

Проект распространяется на условиях двойной лицензии:

- [PolyForm Noncommercial License 1.0.0](https://github.com/voboost/voboost-license/blob/main/LICENSE.ru.md) — бесплатно для личного использования
- [Коммерческая лицензия](https://github.com/voboost/voboost-license/blob/main/COMMERCIAL.ru.md) — требуется для любого коммерческого использования
