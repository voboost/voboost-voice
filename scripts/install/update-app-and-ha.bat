@echo off
chcp 65001 >nul
REM ============================================================================
REM  VoboostVoiceAssistant - Обновление APK + homeassistant.json в машине
REM  Сборка debug APK, установка, заливка конфига HA, перезапуск приложения.
REM
REM  Использование:
REM    update-app-and-ha.bat                 (конфиг scripts\install\homeassistant.json)
REM    update-app-and-ha.bat путь\к\homeassistant.json
REM ============================================================================

setlocal
set "SCRIPT_DIR=%~dp0"
set "PROJECT_DIR=%SCRIPT_DIR%..\.."
set "GRADLEW=%SCRIPT_DIR%..\gradlew.bat"
set "ADB=D:\Projects\Android\MM\6.11.1\export\adb\adb.exe"
set "PKG=ru.voboost.voice"
set "APK_PATH=%PROJECT_DIR%\app\build\outputs\apk\debug\app-debug.apk"
set "OUT_DIR=/storage/emulated/0/Android/data/%PKG%/files"
set "HA_CFG=%SCRIPT_DIR%homeassistant.json"
if not exist "%HA_CFG%" set "HA_CFG=D:\Instals\Home Assistant\homeassistant.json"
if not "%~1"=="" set "HA_CFG=%~1"

if not defined JAVA_HOME (
    if exist "C:\Program Files\Android\Android Studio\jbr\bin\java.exe" (
        set "JAVA_HOME=C:\Program Files\Android\Android Studio\jbr"
    )
)

echo ============================================================================
echo  VoboostVoiceAssistant - обновление приложения и конфига Home Assistant
echo ============================================================================
echo.

echo [1/7] Сборка debug APK...
call "%GRADLEW%" -p "%PROJECT_DIR%" assembleDebug --console=plain
if errorlevel 1 (
    echo [ERROR] Сборка не удалась!
    pause
    exit /b 1
)
if not exist "%APK_PATH%" (
    echo [ERROR] APK не найден: %APK_PATH%
    pause
    exit /b 1
)
echo   [OK] APK собран
echo.

echo [2/7] Проверка устройства и root...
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

if not exist "%HA_CFG%" (
    echo [ERROR] Не найден конфиг HA: "%HA_CFG%"
    pause
    exit /b 1
)

echo [3/7] Отключение штатных ассистентов...
"%ADB%" shell pm disable com.qinggan.ivoka  >nul 2>&1
"%ADB%" shell pm disable com.qinggan.ivoka1 >nul 2>&1
"%ADB%" shell pm disable com.qinggan.sttservice >nul 2>&1
echo   [OK]
echo.

echo [4/7] Установка APK...
"%ADB%" install -r -g "%APK_PATH%" >nul 2>&1
if errorlevel 1 (
    echo [ERROR] Не удалось установить APK!
    pause
    exit /b 1
)
"%ADB%" shell "rm -rf %OUT_DIR%/models/nlu" >nul 2>&1
"%ADB%" shell "mkdir -p %OUT_DIR%/models/sherpa" >nul 2>&1
for %%V in (vits-piper-ru_RU-dmitri-medium) do (
    "%ADB%" shell "test -f %OUT_DIR%/models/sherpa/%%V/.complete" >nul 2>&1
    if errorlevel 1 (
        echo   Копирование голоса %%V, один раз...
        "%ADB%" push "%PROJECT_DIR%\models\sherpa\%%V" "%OUT_DIR%/models/sherpa/"
        if errorlevel 1 (
            echo   [WARN] Голос %%V не скопирован
        ) else (
            "%ADB%" shell "chmod -R 755 %OUT_DIR%/models/sherpa/%%V && touch %OUT_DIR%/models/sherpa/%%V/.complete" >nul 2>&1
        )
    )
)
"%ADB%" shell "ls %OUT_DIR%/config.json" >nul 2>&1
if not errorlevel 1 echo   [WARN] На устройстве есть свой config.json, он перекрывает настройки голоса из APK
echo   [OK]
echo.

echo [5/7] Заливка homeassistant.json...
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

echo [6/7] Права (роль ассистента, appops...)
call "%SCRIPT_DIR%post-install-grants.bat" "%ADB%"
echo.

echo [7/7] Перезапуск...
"%ADB%" shell "am force-stop %PKG%" >nul 2>&1
timeout /t 2 /nobreak >nul
"%ADB%" shell "am start -n %PKG%/.BootActivity" >nul 2>&1
echo   [OK]
echo.

echo ============================================================================
echo  Готово: APK обновлён, homeassistant.json залит, приложение перезапущено.
echo  Проверить в логах: adb logcat -s HomeAssistant ConfigActionHandler
echo ============================================================================
pause
