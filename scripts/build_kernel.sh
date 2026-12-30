#!/usr/bin/env bash
# Builds the native runtime library (kernel/runtime) for arm64-v8a with the
# Android NDK, standalone (no Gradle): useful for CI smoke tests of the
# C++ layer alone. The APK build compiles the same sources via Gradle.
#
# Requires: ANDROID_NDK (or an ndk/ dir under ANDROID_SDK_HOME) + cmake + ninja.
set -euo pipefail
cd "$(dirname "$0")/.."
OUT="${1:-build/kernel}"

: "${ANDROID_NDK:=}"
if [[ -z "$ANDROID_NDK" ]]; then
  for candidate in "$ANDROID_HOME/ndk" "$ANDROID_SDK_ROOT/ndk" "$HOME/Android/Sdk/ndk"; do
    if [[ -n "$candidate" && -d "$candidate" ]]; then
      ANDROID_NDK="$(ls -1 "$candidate" | tail -1)"
      ANDROID_NDK="$candidate/$ANDROID_NDK"
      break
    fi
  done
fi
if [[ -z "$ANDROID_NDK" || ! -d "$ANDROID_NDK" ]]; then
  echo "ERROR: set ANDROID_NDK to an NDK root (…/ndk/27.x)." >&2
  exit 1
fi

CMAKE_BIN="${CMAKE:-cmake}"
NINJA_ARGS=(-G Ninja -DCMAKE_SYSTEM_NAME=Android
  -DCMAKE_SYSTEM_VERSION=29
  -DCMAKE_ANDROID_ARCH_ABI=arm64-v8a
  -DCMAKE_ANDROID_NDK="$ANDROID_NDK"
  -DCMAKE_BUILD_TYPE=Release)

echo "Building kernel/runtime for arm64-v8a with $ANDROID_NDK"
mkdir -p "$OUT"
"$CMAKE_BIN" -S kernel -B "$OUT" "${NINJA_ARGS[@]}"
"$CMAKE_BIN" --build "$OUT"

SO=$(find "$OUT" -name 'libopendeck_runtime.so' | head -1)
if [[ -z "$SO" ]]; then
  echo "ERROR: libopendeck_runtime.so was not produced." >&2
  exit 1
fi
echo "Built: $SO"
echo "Host-side tests: ctest --test-dir $OUT (when OPENDECK_BUILD_TESTS=ON)"
