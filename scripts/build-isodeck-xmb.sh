#!/usr/bin/env bash
# Compilación de la copia fijada de ISODECK-XMB DESDE este repositorio.
#
# La copia vive en external/ISODECK-XMB (submódulo, ver docs/isodeck-xmb.md).
# Este script es el punto de entrada único de la compilación dentro de
# OpenDeck: lo mismo que corre en local es lo que ejecuta el workflow
# .github/workflows/build-isodeck-xmb.yml en GitHub Actions.
#
# No mezcla los builds: OpenDeck y esta copia siguen siendo proyectos
# Gradle separados. Aquí solo se compila la copia tal cual está fijada.
#
# Uso:
#   scripts/build-isodeck-xmb.sh                 # tests + APK Release (firma efímera de CI)
#   scripts/build-isodeck-xmb.sh --debug         # tests + APK Debug
#   scripts/build-isodeck-xmb.sh --skip-tests    # solo empaquetar el APK
#   scripts/build-isodeck-xmb.sh --tests-only    # solo tests unitarios (sin APK ni firma)
#   scripts/build-isodeck-xmb.sh --install-sdk   # instalar SDK 37 con sdkmanager antes de compilar
#   scripts/build-isodeck-xmb.sh --help
#
# Requisitos (si faltan, sale con código 1 y un mensaje BLOCKED, nunca finge éxito):
#   - JDK 17+ en JAVA_HOME o en el PATH (keytool incluido). Para los tests
#     Robolectric (SDK 36) de la copia se necesita JDK 21: su sandbox lo
#     exige ("Android SDK 36 requires Java 21").
#   - Android SDK localizable vía ANDROID_HOME, ANDROID_SDK_ROOT o
#     sdk.dir en external/ISODECK-XMB/local.properties.
#   - Paquetes platforms;android-37.0 y build-tools;37.0.0 (ver --install-sdk),
#     que son los que ISODECK-XMB declara (compileSdk/targetSdk 37).
#
# Firma Release:
#   - Si KEYSTORE_PATH + STORE_PASSWORD + KEY_PASSWORD están definidos, se usan.
#   - Si ya hay my-upload-key.jks en la copia, se exigen esas variables.
#   - Si no hay keystore, se genera uno EFÍMERO en un directorio temporal
#     (solo para verificar la compilación; ese APK no es actualizable ni
#     distribuible con una identidad estable). Se borra al terminar.
#
# Variables de entorno: ISODECK_XMB_PATH (defecto: external/ISODECK-XMB);
# REQUIRE_EMBEDDED_QEMU=1 exige libqemu+firmware en la copia o falla (anti falso positivo).
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"
SUBMODULE_PATH="${ISODECK_XMB_PATH:-external/ISODECK-XMB}"
BUILD_TYPE="release"
DO_TESTS=1
TESTS_ONLY=0
INSTALL_SDK=0

usage() { sed -n '2,36p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'; }
err() { printf '%s\n' "$*" >&2; }
blocked() {
    err "BLOCKED: $*"
    err "La compilación NO se ha ejecutado. Instala el requisito y reintenta."
    exit 1
}

while [ $# -gt 0 ]; do
    case "$1" in
        --debug) BUILD_TYPE="debug" ;;
        --release) BUILD_TYPE="release" ;;
        --skip-tests) DO_TESTS=0 ;;
        --tests-only) TESTS_ONLY=1 ;;
        --install-sdk) INSTALL_SDK=1 ;;
        -h|--help) usage; exit 0 ;;
        *) err "build-isodeck-xmb: argumento desconocido: $1"; usage >&2; exit 1 ;;
    esac
    shift
done

cd "${REPO_ROOT}"

# --- Copia presente (si falta, intentar inicializar el submódulo) -------------
if [ ! -x "${SUBMODULE_PATH}/gradlew" ]; then
    if [ -f .gitmodules ]; then
        git submodule update --init -- "${SUBMODULE_PATH}" || true
    fi
fi
[ -x "${SUBMODULE_PATH}/gradlew" ] || blocked "no está inicializada la copia en ${SUBMODULE_PATH}. Ejecuta: git submodule update --init -- ${SUBMODULE_PATH}"
PINNED_SHA="$(git -C "${SUBMODULE_PATH}" rev-parse --short HEAD 2>/dev/null || echo desconocido)"

# --- Parche(s) locales de OpenDeck sobre la copia fijada ------------------------
# La copia es un submódulo fijado a upstream; las correcciones que aún no están
# en upstream viven como parches versionados en patches/isodeck-xmb/ y se
# aplican sobre el checkout al compilar (idempotente entre invocaciones,
# p. ej. compilación y tests son llamadas separadas al mismo script).
apply_local_patches() {
    local patch_file
    for patch_file in "${REPO_ROOT}/patches/isodeck-xmb/"*.patch; do
        [ -f "${patch_file}" ] || continue
        if git -C "${SUBMODULE_PATH}" apply --check "${patch_file}" 2>/dev/null; then
            git -C "${SUBMODULE_PATH}" apply "${patch_file}"
            echo "Patch aplicado a la copia fijada: ${patch_file}"
        elif git -C "${SUBMODULE_PATH}" apply --reverse --check "${patch_file}" 2>/dev/null; then
            echo "Patch ya aplicado a la copia fijada: ${patch_file}"
        else
            blocked "el parche ${patch_file} no aplica limpio sobre la copia fijada (${PINNED_SHA}); rebásalo contra el nuevo pin en patches/isodeck-xmb/"
        fi
    done
}
apply_local_patches

# --- JDK 17 --------------------------------------------------------------------
JAVA_BIN=""
if [ -n "${JAVA_HOME:-}" ] && [ -x "${JAVA_HOME}/bin/java" ]; then
    JAVA_BIN="${JAVA_HOME}/bin/java"
elif command -v java >/dev/null 2>&1; then
    JAVA_BIN="$(command -v java)"
fi
[ -n "${JAVA_BIN}" ] || blocked "no se encontró Java (JAVA_HOME vacío y 'java' fuera del PATH). Se requiere JDK 17+ (21 para los tests Robolectric)."
command -v keytool >/dev/null 2>&1 || [ -x "${JAVA_HOME:-/nonexistent}/bin/keytool" ] \
    || blocked "no se encontró keytool junto al JDK."
echo "Java: $("${JAVA_BIN}" -version 2>&1 | head -n 1)"

# --- Android SDK ----------------------------------------------------------------
SDK_DIR="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [ -z "${SDK_DIR}" ] && [ -f "${SUBMODULE_PATH}/local.properties" ]; then
    SDK_DIR="$(grep -E '^sdk\.dir=' "${SUBMODULE_PATH}/local.properties" | cut -d= -f2- | sed 's/\\:/:/g; s/\\\\/\//g')"
fi
[ -n "${SDK_DIR}" ] && [ -d "${SDK_DIR}" ] || blocked "no se encontró el Android SDK (define ANDROID_HOME o ANDROID_SDK_ROOT)."

if [ "${INSTALL_SDK}" -eq 1 ]; then
    SDKMANAGER=""
    for candidate in "${SDK_DIR}/cmdline-tools/latest/bin/sdkmanager" "${SDK_DIR}/tools/bin/sdkmanager"; do
        [ -x "${candidate}" ] && SDKMANAGER="${candidate}" && break
    done
    [ -n "${SDKMANAGER}" ] || command -v sdkmanager >/dev/null 2>&1 || blocked "sdkmanager no encontrado en ${SDK_DIR}."
    SDKMANAGER="${SDKMANAGER:-$(command -v sdkmanager)}"
    yes | "${SDKMANAGER}" --licenses >/dev/null 2>&1 || true
    err "Instalando paquetes del SDK declarados por ISODECK-XMB (android-37)..."
    "${SDKMANAGER}" "platform-tools" "platforms;android-37.0" "build-tools;37.0.0" "cmake;3.22.1" \
        || "${SDKMANAGER}" --channel=3 "platforms;android-37.0" "build-tools;37.0.0" "cmake;3.22.1"
fi

# --- Firma (solo Release) ---------------------------------------------------------
TMP_DIR=""
CREATED_DEBUG_KEYSTORE=0
cleanup() {
    # OJO: con `set -e`, el último test falso del trap convertía un build
    # EXITOSO en exit 1 (visto en el run 53217910780: BUILD SUCCESSFUL pero
    # paso en failure). La limpieza nunca debe cambiar el código de salida.
    [ -n "${TMP_DIR}" ] && rm -rf "${TMP_DIR}" || true
    [ "${CREATED_DEBUG_KEYSTORE}" -eq 1 ] && rm -f "${SUBMODULE_PATH}/debug.keystore" || true
    return 0
}
trap cleanup EXIT

if [ "${TESTS_ONLY}" -eq 1 ]; then
    : # Los tests unitarios no empaquetan ni firman APK: no se necesita keystore.
elif [ "${BUILD_TYPE}" = "release" ]; then
    if [ -n "${KEYSTORE_PATH:-}" ]; then
        [ -n "${STORE_PASSWORD:-}" ] && [ -n "${KEY_PASSWORD:-}" ] \
            || blocked "KEYSTORE_PATH está definido pero faltan STORE_PASSWORD y/o KEY_PASSWORD."
        [ -f "${KEYSTORE_PATH}" ] || blocked "KEYSTORE_PATH=${KEYSTORE_PATH} no existe."
    elif [ -f "${SUBMODULE_PATH}/my-upload-key.jks" ]; then
        [ -n "${STORE_PASSWORD:-}" ] && [ -n "${KEY_PASSWORD:-}" ] \
            || blocked "existe my-upload-key.jks en la copia; define STORE_PASSWORD y KEY_PASSWORD o retíralo para generar una firma efímera."
        export KEYSTORE_PATH="${REPO_ROOT}/${SUBMODULE_PATH}/my-upload-key.jks"
    else
        TMP_DIR="$(mktemp -d)"
        EPHEMERAL_PASS="$(head -c 24 /dev/urandom | base64 | tr -d '/+=' | head -c 24)"
        export KEYSTORE_PATH="${TMP_DIR}/my-upload-key.jks"
        export STORE_PASSWORD="${EPHEMERAL_PASS}"
        export KEY_PASSWORD="${EPHEMERAL_PASS}"
        keytool -genkeypair -v \
            -keystore "${KEYSTORE_PATH}" -storetype PKCS12 \
            -alias upload -keyalg RSA -keysize 2048 -validity 10000 \
            -storepass "${EPHEMERAL_PASS}" -keypass "${EPHEMERAL_PASS}" \
            -dname "CN=OpenDeck CI ephemeral (ISODECK-XMB in-repo build), O=OpenDeck, C=US" >/dev/null 2>&1
        err "AVISO: firma Release EFÍMERA generada para esta compilación (directorio temporal, se borra al salir)."
        err "El APK resultante sirve para verificar la compilación; no tiene identidad de firma estable."
    fi
else
    # El build de la copia apunta debug a ${rootDir}/debug.keystore (ignorado por su .gitignore).
    if [ ! -f "${SUBMODULE_PATH}/debug.keystore" ]; then
        CREATED_DEBUG_KEYSTORE=1
        keytool -genkeypair -v \
            -keystore "${SUBMODULE_PATH}/debug.keystore" -storetype PKCS12 \
            -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 \
            -storepass android -keypass android \
            -dname "CN=Android Debug, O=Android, C=US" >/dev/null 2>&1
    fi
fi

# --- QEMU embebido: detección y guard anti-falso-positivo -------------------------
# Un APK sin libqemu-system-aarch64.so no puede arrancar ninguna VM: compilar
# "en verde" sin él es un falso positivo. Si el .so y el firmware están en la
# copia (los deja el job nativo de CI), se compila el bridge nativo con
# -PenableNativeBuild=true -PhaveEmbeddedQemu=true. REQUIRE_EMBEDDED_QEMU=1
# (lo fija el workflow) convierte la ausencia en error BLOCKED.
EMBEDDED_QEMU_FILE="${SUBMODULE_PATH}/app/src/main/jniLibs/arm64-v8a/libqemu-system-aarch64.so"
EMBEDDED_FIRMWARE_FILE="${SUBMODULE_PATH}/app/src/main/assets/firmware/QEMU_EFI.fd"
NATIVE_BUILD_FLAG=false
if [ -f "${EMBEDDED_QEMU_FILE}" ] && [ -f "${EMBEDDED_FIRMWARE_FILE}" ]; then
    NATIVE_BUILD_FLAG=true
fi

# --- Compilación dentro de este repositorio ---------------------------------------
cd "${SUBMODULE_PATH}"
chmod +x gradlew || true
echo "== Compilando ISODECK-XMB (${PINNED_SHA}) dentro de OpenDeck: tipo=${BUILD_TYPE}, tests=${DO_TESTS}, tests_only=${TESTS_ONLY}, qemu_embebido=${NATIVE_BUILD_FLAG} =="

if [ "${TESTS_ONLY}" -ne 1 ] && [ "${REQUIRE_EMBEDDED_QEMU:-0}" = "1" ] && [ "${NATIVE_BUILD_FLAG}" != "true" ]; then
    blocked "REQUIRE_EMBEDDED_QEMU=1 pero falta el motor QEMU en la copia (${EMBEDDED_QEMU_FILE} o ${EMBEDDED_FIRMWARE_FILE}): el APK saldría sin motor y no arrancaría nada"
fi

if [ "${TESTS_ONLY}" -eq 1 ]; then
    ./gradlew :app:testDebugUnitTest --no-daemon
    echo "OK: tests unitarios de ISODECK-XMB ejecutados (commit ${PINNED_SHA})."
    exit 0
fi

if [ "${DO_TESTS}" -eq 1 ]; then
    ./gradlew :app:testDebugUnitTest --no-daemon
fi

if [ "${BUILD_TYPE}" = "release" ]; then
    ./gradlew :app:assembleRelease -PenableNativeBuild=${NATIVE_BUILD_FLAG} -PhaveEmbeddedQemu=${NATIVE_BUILD_FLAG} --no-daemon
    APK_GLOB="app/build/outputs/apk/release/*.apk"
else
    ./gradlew :app:assembleDebug -PenableNativeBuild=${NATIVE_BUILD_FLAG} -PhaveEmbeddedQemu=${NATIVE_BUILD_FLAG} --no-daemon
    APK_GLOB="app/build/outputs/apk/debug/*.apk"
fi

# shellcheck disable=SC2086
APK_PATH="$(ls ${APK_GLOB} 2>/dev/null | head -n 1 || true)"
[ -n "${APK_PATH}" ] || blocked "Gradle terminó sin producir un APK en ${APK_GLOB}."
echo "OK: APK compilado en OpenDeck -> ${SUBMODULE_PATH}/${APK_PATH}"
echo "Commit compilado: ${PINNED_SHA}"
