@echo off
REM ============================================================================
REM  Выдача прав после установки APK (вызывается из install-update.bat и
REM  VoboostVoiceAssistant-install.bat). Аргумент 1 — путь к adb.
REM ============================================================================
REM  - роль ASSISTANT: AudioPolicyService не глушит в фоне запись HOTWORD только
REM    у ассистента (нужен CAPTURE_AUDIO_HOTWORD — см. install-system-stub.bat);
REM  - appop SYSTEM_ALERT_WINDOW: старт BootActivity из фона, когда система
REM    перезапускает сервис (иначе нет доступа к микрофону);
REM  - appop RECORD_AUDIO=allow: микрофон и вне foreground;
REM  - владелец Android/data/<pkg>: adb push от root делает папки чужими, приложение
REM    не может создавать в них файлы (например, dump);
REM  - hidden_api_policy=1: классы QGVehicle.jar (CanBusListener и др.) помечены
REM    BLOCKED, без политики сервис падает с NoSuchMethodError. Обновление ММ
REM    сбрасывает глобальные настройки. Читается при старте процесса.
REM ============================================================================

setlocal
set "ADB=%~1"
set PKG=ru.voboost.voice

%ADB% shell "settings put global hidden_api_policy 1" >nul 2>&1
for /f "delims=" %%P in ('%ADB% shell settings get global hidden_api_policy') do set "HIDDEN_API=%%P"
if "%HIDDEN_API%"=="1" (
    echo   [OK] hidden_api_policy=1
) else (
    echo   [WARN] hidden_api_policy не выставлен — сервис упадёт с NoSuchMethodError
)

%ADB% shell "cmd role add-role-holder android.app.role.ASSISTANT %PKG%" >nul 2>&1
if errorlevel 1 (
    echo   [WARN] Не удалось выдать роль ASSISTANT
) else (
    echo   [OK] Роль ASSISTANT
)

%ADB% shell "appops set %PKG% SYSTEM_ALERT_WINDOW allow" >nul 2>&1
%ADB% shell "appops set %PKG% RECORD_AUDIO allow" >nul 2>&1
echo   [OK] appops SYSTEM_ALERT_WINDOW, RECORD_AUDIO

%ADB% shell "chown -R $(stat -c %%u /data/data/%PKG%):ext_data_rw /data/media/0/Android/data/%PKG%" >nul 2>&1
echo   [OK] Владелец Android/data/%PKG%

%ADB% shell "dumpsys package %PKG% | grep 'CAPTURE_AUDIO_HOTWORD: granted=true'" >nul 2>&1
if errorlevel 1 (
    echo   [WARN] Нет CAPTURE_AUDIO_HOTWORD — 4 микрофона не будут работать.
    echo          Установите системную заглушку: install-system-stub.bat
) else (
    echo   [OK] CAPTURE_AUDIO_HOTWORD выдан ^(privileged^)
)
exit /b 0
