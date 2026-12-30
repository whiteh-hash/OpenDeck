#!/usr/bin/env bash
# Build the OpenDeck Android APK (debug variant).
#
# Requirements:
#   - JDK 17+ (JAVA_HOME set or java on PATH)
#   - Android SDK: ANDROID_HOME or ANDROID_SDK_ROOT set, with
#     platform 35 and NDK installed (sdkmanager will fetch missing pieces)
#   - cmake 3.22.1+ on PATH or via the SDK
#
# Output: app/build/outputs/apk/debug/app-debug.apk
set -euo pipefail

cd "$(dirname "$0")/.."

if [[ ! -x ./gradlew ]]; then
  echo "ERROR: ./gradlew is missing or not executable." >&2
  exit 1
fi

if [[ -n "${ANDROID_HOME:-}${ANDROID_SDK_ROOT:-}" ]]; then
  [[ -f local.properties ]] || printf 'sdk.dir=%s\n' \
    "${ANDROID_HOME:-$ANDROID_SDK_ROOT}" > local.properties
else
  echo "WARNING: ANDROID_HOME/ANDROID_SDK_ROOT not set; Gradle will try its default SDK location." >&2
fi

./gradlew --no-daemon :app:assembleDebug

APK="app/build/outputs/apk/debug/app-debug.apk"
if [[ -f "$APK" ]]; then
  echo "Built $APK ($(du -h "$APK" | cut -f1))"
else
  echo "ERROR: expected output $APK was not produced." >&2
  exit 1
fi
