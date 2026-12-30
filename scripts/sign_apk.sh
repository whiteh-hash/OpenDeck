#!/usr/bin/env bash
# Builds a release APK and signs it with apksigner.
#
# Uses the Android SDK's build-tools (apksigner) and a keystore:
#   - KEYSTORE env var, or
#   - scripts/local/opendeck-release.keystore (gitignored), or
#   - a generated debug-grade keystore when absent (CLEARLY NOT FOR STORE
#     RELEASES - replace with your own key for distribution).
#
# Output: app/build/outputs/apk/release/app-release.apk (signed, aligned).
set -euo pipefail
cd "$(dirname "$0")/.."

: "${ANDROID_SDK:=}"
if [[ -z "$ANDROID_SDK" ]]; then
  for candidate in "$ANDROID_HOME" "$ANDROID_SDK_ROOT" "$HOME/Android/Sdk"; do
    [[ -n "$candidate" && -d "$candidate" ]] && ANDROID_SDK="$candidate" && break
  done
fi
if [[ -z "$ANDROID_SDK" || ! -d "$ANDROID_SDK" ]]; then
  echo "ERROR: set ANDROID_SDK (or ANDROID_HOME) to an Android SDK with build-tools." >&2
  exit 1
fi
APKSIGNER=$(ls -t "$ANDROID_SDK"/build-tools/*/apksigner 2>/dev/null | head -1 || true)
ZIPALIGN=$(ls -t "$ANDROID_SDK"/build-tools/*/zipalign 2>/dev/null | head -1 || true)
if [[ -z "$APKSIGNER" || -z "$ZIPALIGN" ]]; then
  echo "ERROR: apksigner/zipalign not found under $ANDROID_SDK/build-tools." >&2
  exit 1
fi

KEYSTORE="${KEYSTORE:-scripts/local/opendeck-release.keystore}"
if [[ ! -f "$KEYSTORE" ]]; then
  echo "WARNING: $KEYSTORE not found; generating a local self-signed key (NOT for store release)." >&2
  mkdir -p "$(dirname "$KEYSTORE")"
  KEYTOOL=$(command -v keytool || echo "$JAVA_HOME/bin/keytool")
  "$KEYTOOL" -genkeypair -keystore "$KEYSTORE" -alias opendeck \
    -keyalg RSA -keysize 4096 -validity 10950 \
    -storepass opendeck -keypass opendeck \
    -dname "CN=OpenDeck local build, OU=OpenDeck, O=OpenDeck" >/dev/null 2>&1
fi

GRADLE_ARGS=(--no-daemon)
[[ -n "${GRADLE_INIT_SCRIPT:-}" && -f "${GRADLE_INIT_SCRIPT:-}" ]] && GRADLE_ARGS+=(--init-script "$GRADLE_INIT_SCRIPT")
./gradlew "${GRADLE_ARGS[@]}" :app:assembleRelease

UNSIGNED="app/build/outputs/apk/release/app-release-unsigned.apk"
SIGNED="app/build/outputs/apk/release/app-release.apk"
[[ -f "$UNSIGNED" ]] || { echo "ERROR: $UNSIGNED was not produced." >&2; exit 1; }

rm -f "$SIGNED"
"$ZIPALIGN" -p -f 4 "$UNSIGNED" "$SIGNED"
"$APKSIGNER" sign --ks "$KEYSTORE" --ks-pass pass:opendeck --key-pass pass:opendeck "$SIGNED"
"$APKSIGNER" verify --print-certs "$SIGNED" | head -5

echo "Signed APK: $SIGNED"
echo "Keystore:   $KEYSTORE (scripts/local/ is gitignored)"
