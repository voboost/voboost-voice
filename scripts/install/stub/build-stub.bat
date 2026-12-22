@echo off
chcp 65001 >nul
REM ============================================================================
REM  Сборка системной заглушки VoboostVoiceStub.apk (подпись debug.keystore, как у app-debug.apk)
REM ============================================================================

setlocal
set "STUB_DIR=%~dp0"
set "SDK=%LOCALAPPDATA%\Android\Sdk"
set "BT=%SDK%\build-tools\36.1.0"
set "ANDROID_JAR=%SDK%\platforms\android-30\android.jar"
set "KEYSTORE=%USERPROFILE%\.android\debug.keystore"
set "OUT=%STUB_DIR%build"

if not exist "%OUT%" mkdir "%OUT%"

"%BT%\aapt2.exe" link --manifest "%STUB_DIR%AndroidManifest.xml" -I "%ANDROID_JAR%" ^
    --min-sdk-version 28 --target-sdk-version 30 -o "%OUT%\stub-unsigned.apk"
if errorlevel 1 goto error

"%BT%\zipalign.exe" -f 4 "%OUT%\stub-unsigned.apk" "%OUT%\stub-aligned.apk"
if errorlevel 1 goto error

call "%BT%\apksigner.bat" sign --ks "%KEYSTORE%" --ks-pass pass:android ^
    --ks-key-alias androiddebugkey --key-pass pass:android ^
    --out "%OUT%\VoboostVoiceStub.apk" "%OUT%\stub-aligned.apk"
if errorlevel 1 goto error

echo [OK] %OUT%\VoboostVoiceStub.apk
exit /b 0

:error
echo [ERROR] Сборка заглушки не удалась
exit /b 1
