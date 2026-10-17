@echo off
chcp 65001 >nul
REM ============================================================================
REM  VoboostVoiceAssistant - Установка системной заглушки (один раз на машину)
REM ============================================================================
REM  На системном разделе нет места для полного APK (~135 МБ), поэтому в
REM  /system/priv-app кладётся заглушка ru.voboost.voice (~10 КБ, versionCode 1).
REM  Полное приложение ставится поверх обычным adb install (install-update.bat
REM  или VoboostVoiceAssistant-install.bat) как обновление системного приложения:
REM  живёт в /data, но остаётся privileged и получает CAPTURE_AUDIO_HOTWORD
REM  (запись 4 микрофонов через libSpeechRecord4Mic).
REM
REM  ВНИМАНИЕ: ro.control_privapp_permissions=enforce. Если privileged-разрешение
REM  приложения не указано в stub\privapp-permissions-voboost.xml (и в
REM  stub\AndroidManifest.xml), system_server не загрузится. Откат:
REM    adb root ^& adb shell mount -o rw,remount /
REM    adb shell rm -rf /system/priv-app/VoboostVoice /system/etc/permissions/privapp-permissions-voboost.xml
REM    adb reboot
REM ============================================================================

setlocal
set "ADB=d:\Projects\Android\MM\6.11.1\export\adb\adb.exe"
set "SCRIPT_DIR=%~dp0"
set "STUB_APK=%SCRIPT_DIR%stub\build\VoboostVoiceStub.apk"
set "PRIVAPP_XML=%SCRIPT_DIR%stub\privapp-permissions-voboost.xml"
set "STUB_DIR_DEVICE=/system/priv-app/VoboostVoice"
set "PRIVAPP_DEVICE=/system/etc/permissions/privapp-permissions-voboost.xml"
set PKG=ru.voboost.voice

echo ========================================
echo  VoboostVoiceAssistant - Системная заглушка
echo ========================================
echo.

echo [1/5] Сборка заглушки...
call "%SCRIPT_DIR%stub\build-stub.bat"
if errorlevel 1 goto error
echo.

echo [2/5] Root и запись в системный раздел...
%ADB% root >nul 2>&1
%ADB% wait-for-device
%ADB% shell "mount -o rw,remount /"
if errorlevel 1 (
    echo [ERROR] Не удалось перемонтировать / на запись
    goto error
)
echo   [OK]

echo [3/5] Копирование заглушки и privapp-permissions...
%ADB% shell "mkdir -p %STUB_DIR_DEVICE%"
%ADB% push "%STUB_APK%" %STUB_DIR_DEVICE%/VoboostVoice.apk
if errorlevel 1 goto error
%ADB% push "%PRIVAPP_XML%" %PRIVAPP_DEVICE%
if errorlevel 1 goto error
%ADB% shell "chmod 755 %STUB_DIR_DEVICE% && chmod 644 %STUB_DIR_DEVICE%/VoboostVoice.apk %PRIVAPP_DEVICE% && chown -R root:root %STUB_DIR_DEVICE% %PRIVAPP_DEVICE% && restorecon -R %STUB_DIR_DEVICE% %PRIVAPP_DEVICE% && sync"
if errorlevel 1 goto error
%ADB% shell "ls -laZ %STUB_DIR_DEVICE% %PRIVAPP_DEVICE%"
echo   [OK]

echo [4/5] Перезагрузка...
%ADB% reboot
timeout /t 20 /nobreak >nul
%ADB% wait-for-device
:wait_boot
timeout /t 3 /nobreak >nul
for /f "delims=" %%B in ('%ADB% shell getprop sys.boot_completed') do set "BOOT=%%B"
if not "%BOOT%"=="1" goto wait_boot
%ADB% root >nul 2>&1
%ADB% wait-for-device
echo   [OK] Система загрузилась
echo.

echo [5/5] Проверка...
%ADB% shell "dumpsys package %PKG% | grep -E 'codePath|versionCode|PRIVILEGED|CAPTURE_AUDIO_HOTWORD'"
echo.
echo ========================================
echo  Заглушка установлена.
echo  Теперь установите приложение: install-update.bat
echo  (или VoboostVoiceAssistant-install.bat для установки с нуля)
echo ========================================
pause
exit /b 0

:error
echo.
echo [ERROR] Установка заглушки не удалась
pause
exit /b 1
