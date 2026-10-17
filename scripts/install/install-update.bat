@echo off
chcp 65001 >nul
REM ========================================
REM Быстрое обновление VoboostVoiceAssistant
REM Обновление APK БЕЗ перезагрузки и моделей
REM ========================================

set "ADB=d:\Projects\Android\MM\6.11.1\export\adb\adb.exe"
set "APK_PATH=%~dp0..\..\app\build\outputs\apk\debug\app-debug.apk"
set PKG=ru.voboost.voice
set "EXTERNAL_DIR=/storage/emulated/0/Android/data/%PKG%/files"

echo ========================================
echo  VoboostVoiceAssistant - Быстрое обновление
echo ========================================
echo.

if not exist "%APK_PATH%" (
    echo [ERROR] APK не найден: %APK_PATH%
    echo Сначала: build-project.bat
    pause
    exit /b 1
)

echo [1/5] Root...
%ADB% root >nul 2>&1
timeout /t 1 /nobreak >nul

echo [2/5] Отключение ассистентов...
%ADB% shell pm disable com.qinggan.ivoka       >nul 2>&1
%ADB% shell pm disable com.qinggan.ivoka1      >nul 2>&1
%ADB% shell pm disable com.qinggan.sttservice  >nul 2>&1
echo   [OK]

echo [3/5] Обновление APK...
%ADB% install -r -g "%APK_PATH%" >nul 2>&1
if errorlevel 1 (
    echo [ERROR] Не удалось скопировать APK!
    pause
    exit /b 1
)

REM Старая NLU-модель (MiniLM ~470 МБ) больше не нужна — новая в APK
%ADB% shell "rm -rf %EXTERNAL_DIR%/models/nlu" >nul 2>&1

REM config.json на устройстве перекрывает конфиг из APK — не удаляем, но предупреждаем
%ADB% shell "ls %EXTERNAL_DIR%/config.json" >nul 2>&1
if not errorlevel 1 (
    echo   [WARN] На устройстве есть config.json — он перекрывает конфиг из APK.
    echo          Если он не нужен: %ADB% shell rm %EXTERNAL_DIR%/config.json
)

echo [4/5] Права (роль ассистента, appops)...
call "%~dp0post-install-grants.bat" %ADB%

echo [5/5] Перезапуск...
%ADB% shell "am force-stop %PKG%" >nul 2>&1
timeout /t 2 /nobreak >nul
%ADB% shell "am start -n %PKG%/.BootActivity" >nul 2>&1
echo   [OK]

echo.
echo ========================================
echo  ? APK обновлён и перезапущен
echo ========================================
echo.
echo Полная установка с моделями:
echo   VoboostVoiceAssistant-install.bat
echo.
echo Модели Vosk/TTS хранятся на внешнем хранилище, config.json, lexicon.json и NLU-модель — в APK:
echo   /storage/emulated/0/Android/data/ru.voboost.voice/files/
echo.
pause

