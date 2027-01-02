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

# Descarga+extrae un tarball probando varias URLs en orden (los mirrors
# históricos de freedesktop/GNOME cambian de ruta con los años).
fetch_src() {
  local destdir="$1"; shift
  if [ -d "$WORK/$destdir" ]; then return 0; fi
  local url tarflags
  for url in "$@"; do
    echo "Descargando $destdir desde $url"
    case "$url" in
      *.tar.xz) tarflags="-xJf" ;;
      *.tar.gz|*.tgz) tarflags="-xzf" ;;
      *) tarflags="-xf" ;;
    esac
    if curl -fsSL --retry 3 "$url" | tar "$tarflags" - -C "$WORK"; then
      if [ -d "$WORK/$destdir" ]; then return 0; fi
    fi
    echo "AVISO: falló $url; pruebo la siguiente fuente" >&2
  done
  echo "ERROR: no pude descargar $destdir de ninguna fuente" >&2
  return 1
}

echo "==> [deps 1/3] libffi 3.4.4 (target Android)"
if [ ! -f "$PREFIX/lib/pkgconfig/libffi.pc" ]; then
  fetch_src libffi-3.4.4 \
    "https://github.com/libffi/libffi/releases/download/v3.4.4/libffi-3.4.4.tar.gz" \
    "https://sourceware.org/pub/libffi/libffi-3.4.4.tar.gz"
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
  # www.freedesktop.org/software/pixman ya no sirve estos tarballs (404);
  # los mirrors del anuncio de release son x.org y cairographics.org. El
  # tag gitlab es "pixman-0.42.2" (el archivo sería pixman-pixman-0.42.2).
  fetch_src pixman-0.42.2 \
    "https://www.x.org/releases/individual/lib/pixman-0.42.2.tar.xz" \
    "https://cairographics.org/releases/pixman-0.42.2.tar.gz" \
    "https://www.x.org/releases/individual/lib/pixman-0.42.2.tar.gz"
  rm -rf "$WORK/build-pixman"
  # -Da64-neon=disabled (y arm-simd): el asm NEON de pixman 0.42.2 usa
  # .endfunc, que el integrated-as de clang (NDK) no acepta; ruta C basta.
  meson setup "$WORK/build-pixman" "$WORK/pixman-0.42.2" \
    --cross-file "$CROSS" --prefix="$PREFIX" -Dtests=disabled -Dlibpng=disabled -Darm-simd=disabled -Da64-neon=disabled
  ninja -C "$WORK/build-pixman"
  ninja -C "$WORK/build-pixman" install
fi

echo "==> [deps 3/3] glib 2.80.4 (target Android)"
if [ ! -f "$PREFIX/lib/pkgconfig/glib-2.0.pc" ]; then
  fetch_src glib-2.80.4 \
    "https://download.gnome.org/sources/glib/2.80/glib-2.80.4.tar.xz" \
    "https://ftp.gnome.org/pub/GNOME/sources/glib/2.80/glib-2.80.4.tar.xz"
  rm -rf "$WORK/build-glib"
  # Tipos según meson_options.txt de glib 2.80.4: feature (introspection,
  # nls, man-pages, selinux, libmount, libelf) -> =disabled; booleanos
  # (tests, installed-tests, documentation, xattr) -> =false. Desactivar
  # selinux/libmount/libelf evita que el cross herede .pc del host x86.
  meson setup "$WORK/build-glib" "$WORK/glib-2.80.4" \
    --cross-file "$CROSS" --prefix="$PREFIX" \
    -Dintrospection=disabled -Dtests=false -Dinstalled-tests=false -Dnls=disabled \
    -Dman-pages=disabled -Ddocumentation=false \
    -Dselinux=disabled -Dlibmount=disabled -Dlibelf=disabled -Dxattr=false
  ninja -C "$WORK/build-glib"
  ninja -C "$WORK/build-glib" install
fi

echo "DONE deps: $PREFIX"
ls -l "$PREFIX/lib/pkgconfig/libffi.pc" "$PREFIX/lib/pkgconfig/pixman-1.pc" "$PREFIX/lib/pkgconfig/glib-2.0.pc"
