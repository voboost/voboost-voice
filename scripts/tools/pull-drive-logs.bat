@echo off
chcp 65001 >nul
REM ============================================================================
REM  Снятие логов поездки (без перезагрузки машины)
REM ============================================================================
REM  Забирает в logs\drive_<дата_время>\:
REM    canlog\         — самописец CAN (config.json "recorder": enabled=true):
REM                      STATE/SPEED/RAW/AC/GEAR/... и WARN — озвученные предупреждения
REM    dump\           — дампы звука ("запиши звук" / DUMP_AUDIO), если были
REM    phraselog\      — распознанные команды и статус NLU ("recorder": phrases=true)
REM    phraseaudio\    — звук каждой фразы из phraselog, 8 с ("recorder": phrase_audio=true)
REM    logcat_main.txt — то, что осталось в кольцевом буфере logcat (минуты)
REM    logcat_crash.txt
REM    warnings.txt    — строки WarningsManager/CanEventRecorder из logcat
REM  Запись самописца не останавливается: каждая строка сразу пишется на диск.
REM ============================================================================

setlocal
set "ADB=d:\Projects\Android\MM\6.11.1\export\adb\adb.exe"
set PKG=ru.voboost.voice
set "DEVICE_DIR=/data/media/0/Android/data/%PKG%/files"

for /f "delims=" %%T in ('powershell -NoProfile -Command "Get-Date -Format yyyyMMdd_HHmmss"') do set "STAMP=%%T"
set "OUT=%~dp0..\..\logs\drive_%STAMP%"
mkdir "%OUT%" 2>nul

echo [1/5] Root...
%ADB% root >nul 2>&1
%ADB% wait-for-device

echo [2/5] Самописец CAN...
%ADB% pull %DEVICE_DIR%/canlog "%OUT%"
if errorlevel 1 echo   [WARN] Нет canlog — самописец выключен? config.json: "recorder": { "enabled": true }

echo [3/5] Лог фраз...
%ADB% pull %DEVICE_DIR%/phraselog "%OUT%"
if errorlevel 1 echo   [WARN] Нет phraselog — config.json: "recorder": { "phrases": true }

echo [4/5] Дампы звука...
%ADB% pull %DEVICE_DIR%/dump "%OUT%" >nul 2>&1
if errorlevel 1 echo   Дампов нет
%ADB% pull %DEVICE_DIR%/phraseaudio "%OUT%" >nul 2>&1
if errorlevel 1 echo   Звука фраз нет

echo [5/5] logcat...
%ADB% logcat -d -v threadtime > "%OUT%\logcat_main.txt"
%ADB% logcat -d -b crash -v threadtime > "%OUT%\logcat_crash.txt"
findstr /c:"WarningsManager" /c:"CanEventRecorder" "%OUT%\logcat_main.txt" > "%OUT%\warnings.txt"

echo.
echo Готово: %OUT%
dir /b "%OUT%"
pause
