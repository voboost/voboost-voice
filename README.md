# Voboost Voice

**English** | [Русский](README.ru.md)

On-board voice assistant for Voboost vehicles. Recognizes spoken commands and
dispatches them to vehicle systems (climate, windows, driving modes, etc.) via
the QGBus and canbus AIDL services.

## 📋 Contents
- [Branches](#-branches)
- [Workflow](#-workflow)
- [Dependencies](#-dependencies)
- [Building](#-building)

---

## 🌿 Branches

| Branch | Description | Usage |
|--------|-------------|-------|
| `main` (protected) | Stable releases | Production only, PRs require review |
| `feature/development` (default) | Active development | All ongoing changes and experiments |

### Why?

- **`main`** is protected from accidental changes. Code gets here only after review and testing.
- **`feature/development`** is the main working branch for experiments, new features and bug fixes.

---

## 🔀 Workflow

### Development (all new changes):

```bash
# 1. Make sure you are on feature/development
git checkout feature/development

# 2. Create a branch for the feature or bug
git checkout -b feat/my-new-feature
# or: git checkout -b fix/bug-description

# 3. Work in your branch and commit the changes
git add .
git commit -m "feat: describe your changes"

# 4. Push the branch to GitHub
git push -u origin feat/my-new-feature

# 5. Open a Pull Request into feature/development
```

### Releases:

```bash
# 1. Make sure feature/development is stable
git checkout feature/development
git pull origin feature/development

# 2. Merge the changes into main
git checkout main
git merge feature/development --no-ff -m "Release: v1.x.x"

# 3. Create a tag and push it to GitHub
git tag v1.0.0
git push origin main --tags

# 4. Create a Release from the tag on GitHub
```

---

## ⚙️ Dependencies

### Models

All models are stored in git and bundled into the APK, nothing has to be copied separately:

| Model | Folder in `app/src/main/assets/` |
|-------|----------------------------------|
| Speech recognition: [vosk-model-small-ru-0.22](https://alphacephei.com/vosk/models) (Apache-2.0) | `vosk-model-small-ru-0.22/`, unpacked to internal storage on first launch |
| Command understanding: rubert-tiny2 | `nlu/` |
| Voice: [tiny-voca-ru](https://huggingface.co/egnch/tiny-voca-ru) (Apache-2.0) | `tts/`, files are prepared by `scripts/tools/export_tiny_voca.py` |

Voice settings are in `tts.offline` in `config.json`: `voice` (`male`/`female`),
`rate` (speed), `pitch`, `intonation` (liveliness), `sentence_pause_ms` (pause between sentences),
`pronunciation` (how to read a word, `+` precedes the stressed vowel: `"замок": "зам+ок"`).

---

## 🛠️ Building

### Build script:

```bash
# From the export folder
cd D:\Projects\Android\MM\6.11.1\export

# Debug only
VoboostVoiceAssistant\scripts\build-project.bat 1

# Release only
VoboostVoiceAssistant\scripts\build-project.bat 2

# Both
VoboostVoiceAssistant\scripts\build-project.bat 3
```

### Manual build:

```bash
cd VoboostVoiceAssistant

# Debug APK
./gradlew assembleDebug

# Release APK
./gradlew assembleRelease
```

---

## 📚 Documentation

The documentation is in Russian.

| Document | Description |
|----------|-------------|
| [docs/README.md](./docs/README.md) | **Main documentation** (installation, configuration, examples) |
| [docs/ARCHITECTURE/OVERVIEW.md](./docs/ARCHITECTURE/OVERVIEW.md) | System architecture |

---

## ⚠️ Important

1. **Models are stored in the repository** and bundled into the APK, no separate download is needed
2. **`main` is protected**, changes go only through a reviewed Pull Request
3. **All changes go to `feature/development`**, even small fixes

---

## 📞 Support

- **Author:** Voboost Team  
- **Documentation:** [docs/README.md](./docs/README.md)

---

*Last updated: 2026-12-23*

## License

Dual-licensed:

- [PolyForm Noncommercial 1.0.0](https://github.com/voboost/voboost-license/blob/main/LICENSE) — free for personal use
- [Commercial license](https://github.com/voboost/voboost-license/blob/main/COMMERCIAL.md) — required otherwise
