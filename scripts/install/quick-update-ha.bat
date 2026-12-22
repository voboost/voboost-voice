@echo off
chcp 65001 >nul
REM ============================================================================
REM  VoboostVoiceAssistant - Быстрое обновление: готовый APK + homeassistant.json
REM  Без сборки, без выдачи прав. Только установка свежего билда, заливка
REM  конфига HA и перезапуск приложения.
REM
REM  Использование:
REM    quick-update-ha.bat                 (конфиг scripts\install\homeassistant.json)
REM    quick-update-ha.bat путь\к\homeassistant.json
REM ============================================================================

setlocal
set "SCRIPT_DIR=%~dp0"
set "APK_PATH=%SCRIPT_DIR%..\..\app\build\outputs\apk\debug\app-debug.apk"
set "ADB=D:\Projects\Android\MM\6.11.1\export\adb\adb.exe"
set "PKG=ru.voboost.voice"
set "OUT_DIR=/storage/emulated/0/Android/data/%PKG%/files"
set "HA_CFG=%SCRIPT_DIR%homeassistant.json"
if not exist "%HA_CFG%" set "HA_CFG=D:\Instals\Home Assistant\homeassistant.json"
if not "%~1"=="" set "HA_CFG=%~1"

echo ============================================================================
echo  VoboostVoiceAssistant - быстрое обновление APK + конфиг HA
echo ============================================================================
echo.

if not exist "%APK_PATH%" (
    echo [ERROR] APK не найден: %APK_PATH%
    echo Сначала соберите проект: scripts\build-project.bat
    pause
    exit /b 1
)
if not exist "%HA_CFG%" (
    echo [ERROR] Конфиг HA не найден: "%HA_CFG%"
    pause
    exit /b 1
)

echo [1/4] Проверка устройства и root...
"%ADB%" shell "echo 1" >nul 2>&1
if errorlevel 1 (
    echo [ERROR] Устройство не отвечает. Проверьте кабель/отладку.
    pause
    exit /b 1
)
"%ADB%" root >nul 2>&1
timeout /t 1 /nobreak >nul
echo   [OK]
echo.

echo [2/4] Установка APK...
"%ADB%" install -r "%APK_PATH%" >nul 2>&1
if errorlevel 1 (
    echo [ERROR] Не удалось установить APK!
    pause
    exit /b 1
)
echo   [OK]
echo.

echo [3/4] Заливка homeassistant.json...
"%ADB%" shell "rm -f %OUT_DIR%/homeassistant.json.tmp" >nul 2>&1
"%ADB%" push "%HA_CFG%" "%OUT_DIR%/homeassistant.json.tmp" >nul 2>&1
if errorlevel 1 (
    echo [ERROR] Не удалось скопировать homeassistant.json!
    pause
    exit /b 1
)
"%ADB%" shell "mv -f %OUT_DIR%/homeassistant.json.tmp %OUT_DIR%/homeassistant.json" >nul 2>&1
if errorlevel 1 (
    echo [ERROR] Не удалось заменить homeassistant.json!
    pause
    exit /b 1
)
echo   [OK] Конфиг HA на устройстве
echo.

echo [4/4] Перезапуск...
"%ADB%" shell "am force-stop %PKG%" >nul 2>&1
timeout /t 2 /nobreak >nul
"%ADB%" shell "am start -n %PKG%/.BootActivity" >nul 2>&1
echo   [OK]
echo.

echo ============================================================================
echo  Готово: APK обновлён, homeassistant.json залит, приложение перезапущено.
echo ============================================================================
pause
