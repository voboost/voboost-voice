#!/usr/bin/env bash
# Сборка libvoboost_apm.so: webrtc-audio-processing 2.1 (BSD) + JNI-обёртка, arm64-v8a.
# Нужно: Android NDK, meson (pip install meson), ninja, git. Запуск из Git Bash:
#   scripts/native/webrtc-apm/build.sh [рабочая_папка]
# Результат кладётся в app/src/main/jniLibs/arm64-v8a/ (libc++ слинкован статически).
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
REPO="$(cd "$HERE/../../.." && pwd)"
WORK="${1:-$REPO/../webrtc-apm}"
APM_TAG="v2.1"
API=28
NDK="${ANDROID_NDK_HOME:-$(ls -d "${LOCALAPPDATA:-$HOME/AppData/Local}"/Android/Sdk/ndk/* | sort -V | tail -1)}"
NDK_BIN="$(cygpath -m "$NDK/toolchains/llvm/prebuilt/windows-x86_64/bin" 2>/dev/null || echo "$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin")"
CLANGXX="$NDK_BIN/aarch64-linux-android$API-clang++"
[ -f "$CLANGXX.cmd" ] && CLANGXX="$CLANGXX.cmd"

mkdir -p "$WORK"
cd "$WORK"
if [ ! -d src ]; then
  git clone --depth 1 --branch "$APM_TAG" https://gitlab.freedesktop.org/pulseaudio/webrtc-audio-processing.git src
fi
sed "s|@NDK_BIN@|$NDK_BIN|" "$HERE/android-arm64.ini.in" > cross.ini
if [ ! -d build ]; then
  meson setup build src --cross-file cross.ini --buildtype=release \
    -Ddefault_library=static -Dgnustl=disabled -Dneon=enabled
fi
ninja -C build

ABSL_SRC="$(ls -d src/subprojects/abseil-cpp-*/ | head -1)"
OUT="$REPO/app/src/main/jniLibs/arm64-v8a/libvoboost_apm.so"
LIBS=$(find build -name "*.a" | sort)

"$CLANGXX" -shared -fPIC -O2 -std=c++17 \
  -DWEBRTC_POSIX -DWEBRTC_LINUX -DWEBRTC_ANDROID -DWEBRTC_ARCH_ARM64 -DWEBRTC_HAS_NEON -DNDEBUG \
  -Isrc/webrtc -I"$ABSL_SRC" \
  "$HERE/voboost_apm_jni.cc" \
  -Wl,--start-group $LIBS -Wl,--end-group \
  -static-libstdc++ -llog -lm \
  -Wl,--gc-sections -Wl,--exclude-libs,ALL -Wl,-z,max-page-size=16384 \
  -o "$OUT"
"$NDK_BIN/llvm-strip" --strip-unneeded "$OUT"
ls -la "$OUT"
