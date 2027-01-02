#!/usr/bin/env bash
# Dependencias destino (Android arm64-v8a) para compilar QEMU con NDK:
# libffi, pixman y glib instalados en el prefijo que espera
# external/ISODECK-XMB/native/build_qemu_arm64.sh
# ($ROOT_DIR/.native-build/prefix, vía PKG_CONFIG_LIBDIR). Sin glib/pixman
# para el target, el configure de QEMU aborta: el host x86 no sirve.
#
# Idempotente: si el .pc ya existe en el prefijo, se salta ese paquete.
# Variables: ANDROID_NDK_HOME (obligatoria), QEMU_PREFIX (defecto:
# <repo>/external/ISODECK-XMB/.native-build/prefix).
set -euo pipefail

NDK="${ANDROID_NDK_HOME:?ANDROID_NDK_HOME no está definido}"
TOOLCHAIN="$NDK/toolchains/llvm/prebuilt/linux-x86_64"
SYSROOT="$TOOLCHAIN/sysroot"
CLANG="$TOOLCHAIN/bin/aarch64-linux-android29-clang"
CLANGXX="$TOOLCHAIN/bin/aarch64-linux-android29-clang++"
[ -x "$CLANG" ] || { echo "ERROR: no existe $CLANG" >&2; exit 1; }

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
PREFIX="${QEMU_PREFIX:-$REPO_ROOT/external/ISODECK-XMB/.native-build/prefix}"
WORK="$(dirname "$PREFIX")/deps-src"
mkdir -p "$PREFIX" "$WORK"

export PKG_CONFIG_PATH="$PREFIX/lib/pkgconfig:$PREFIX/lib/aarch64-linux-gnu/pkgconfig${PKG_CONFIG_PATH:+:$PKG_CONFIG_PATH}"

cat > "$WORK/android-aarch64.cross" <<EOF
[binaries]
c = '$CLANG'
cpp = '$CLANGXX'
ar = '$TOOLCHAIN/bin/llvm-ar'
strip = '$TOOLCHAIN/bin/llvm-strip'
pkg-config = 'pkg-config'

[properties]
sys_root = '$SYSROOT'
needs_exe_wrapper = false

[host_machine]
system = 'android'
cpu_family = 'aarch64'
cpu = 'aarch64'
endian = 'little'
EOF
CROSS="$WORK/android-aarch64.cross"

echo "==> [deps 1/3] libffi 3.4.4 (target Android)"
if [ ! -f "$PREFIX/lib/pkgconfig/libffi.pc" ]; then
  if [ ! -d "$WORK/libffi-3.4.4" ]; then
    curl -fsSL --retry 3 "https://github.com/libffi/libffi/releases/download/v3.4.4/libffi-3.4.4.tar.gz" | tar -xz -C "$WORK"
  fi
  mkdir -p "$WORK/build-libffi"
  (
    cd "$WORK/build-libffi"
    # clang 19 (NDK r28) trata las declaraciones implícitas como error:
    # tramp.c usa memfd_create, presente en libc pero sin declarar en
    # cabecera para API 29 -> degradar ese warning a warning, no error.
    "$WORK/libffi-3.4.4/configure" --host=aarch64-linux-android --prefix="$PREFIX" \
      --disable-docs \
      CC="$CLANG" CXX="$CLANGXX" CFLAGS="-O2 -Wno-error=implicit-function-declaration"
    make -j"$(nproc)"
    make install
  )
fi

echo "==> [deps 2/3] pixman 0.42.2 (target Android)"
if [ ! -f "$PREFIX/lib/pkgconfig/pixman-1.pc" ]; then
  if [ ! -d "$WORK/pixman-0.42.2" ]; then
    curl -fsSL --retry 3 "https://www.freedesktop.org/software/pixman/releases/pixman-0.42.2.tar.gz" | tar -xz -C "$WORK"
  fi
  rm -rf "$WORK/build-pixman"
  meson setup "$WORK/build-pixman" "$WORK/pixman-0.42.2" \
    --cross-file "$CROSS" --prefix="$PREFIX" -Dtests=disabled -Dlibpng=disabled
  ninja -C "$WORK/build-pixman"
  ninja -C "$WORK/build-pixman" install
fi

echo "==> [deps 3/3] glib 2.80.4 (target Android)"
if [ ! -f "$PREFIX/lib/pkgconfig/glib-2.0.pc" ]; then
  if [ ! -d "$WORK/glib-2.80.4" ]; then
    curl -fsSL --retry 3 "https://download.gnome.org/sources/glib/2.80/glib-2.80.4.tar.xz" | tar -xJ -C "$WORK"
  fi
  rm -rf "$WORK/build-glib"
  meson setup "$WORK/build-glib" "$WORK/glib-2.80.4" \
    --cross-file "$CROSS" --prefix="$PREFIX" \
    -Dintrospection=false -Dtests=false -Dinstalled-tests=false -Dnls=false \
    -Dman-pages=disabled -Ddocumentation=disabled
  ninja -C "$WORK/build-glib"
  ninja -C "$WORK/build-glib" install
fi

echo "DONE deps: $PREFIX"
ls -l "$PREFIX/lib/pkgconfig/libffi.pc" "$PREFIX/lib/pkgconfig/pixman-1.pc" "$PREFIX/lib/pkgconfig/glib-2.0.pc"
