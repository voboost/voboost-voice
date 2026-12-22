@echo off
chcp 65001 >nul
REM ============================================================================
REM  Снятие дампов звука (raw6ch_*.pcm, mono_*.pcm) в logs\audio_<дата_время>\
REM ============================================================================
REM  Дампы пишутся командой:
REM    adb shell am broadcast -a ru.voboost.voice.DUMP_AUDIO --ei seconds 15 --es label front_left
REM  или голосом: "запиши звук" (20 с, метка drive).
REM  Анализ: python scripts\tools\analyze_mic_dumps.py logs\audio_<дата_время>
REM
REM  pull-audio-dumps.bat         — скачать
REM  pull-audio-dumps.bat clear   — скачать и удалить с устройства
REM ============================================================================

setlocal
set "ADB=d:\Projects\Android\MM\6.11.1\export\adb\adb.exe"
set PKG=ru.voboost.voice
set "DEVICE_DIR=/data/media/0/Android/data/%PKG%/files/dump"

for /f "delims=" %%T in ('powershell -NoProfile -Command "Get-Date -Format yyyyMMdd_HHmmss"') do set "STAMP=%%T"
set "OUT=%~dp0..\..\logs\audio_%STAMP%"
mkdir "%OUT%" 2>nul

echo [1/2] Root...
%ADB% root >nul 2>&1
%ADB% wait-for-device

echo [2/2] Дампы...
%ADB% pull %DEVICE_DIR%/. "%OUT%"
if errorlevel 1 (
    echo   [WARN] Нет дампов в %DEVICE_DIR%
    goto :done
)

if /i "%~1"=="clear" (
    %ADB% shell "rm -f %DEVICE_DIR%/*.pcm"
    echo   Дампы на устройстве удалены
)

:done
echo.
echo Готово: %OUT%
dir /b "%OUT%"
pause
