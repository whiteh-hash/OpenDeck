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

# Shim frexpl/ldexpl: bionic no exporta estos símbolos long double (a
# ningún nivel de API) y glib aborta su configure sin frexpl enlazable
# ("missing or broken beyond repair"). Implementación por escalado
# exacto (multiplicar por 0.5/2.0 es exacto en binario). Llega a los
# links vía el libm.a GROUP de LIBRARY_PATH (abajo) y al binario final
# de QEMU vía el parche 0003 sobre build_qemu_arm64.sh.
echo "==> [deps 0/3] shim frexpl/ldexpl + shm_open/memfd_create para bionic"
cat > "$WORK/frexpl_shim.h" <<'EOF'
#ifndef FREXPL_SHIM_H
#define FREXPL_SHIM_H
#ifdef __cplusplus
extern "C" {
#endif
long double frexpl(long double x, int *exp);
long double ldexpl(long double x, int exp);
#ifdef __cplusplus
}
#endif
#endif
EOF
cat > "$WORK/frexpl_shim.c" <<'EOF'
#include <math.h>
#include <errno.h>
#include <fcntl.h>
#include <stdarg.h>
#include <sys/syscall.h>
#include <sys/types.h>
#include <unistd.h>
long double frexpl(long double x, int *exp) {
    if (exp) *exp = 0;
    if (x == 0.0L || !isfinite(x)) return x;
    int e = 0;
    long double m = x;
    while (m >= 1.0L || m <= -1.0L) { m *= 0.5L; e++; }
    while (m < 0.5L && m > -0.5L) { m *= 2.0L; e--; }
    if (exp) *exp = e;
    return m;
}
long double ldexpl(long double x, int exp) {
    if (x == 0.0L || !isfinite(x) || exp == 0) return x;
    long double m = x;
    while (exp > 0) { m *= 2.0L; exp--; }
    while (exp < 0) { m *= 0.5L; exp++; }
    return m;
}

/* shm_open/shm_unlink/memfd_create: bionic no los declara ni los
 * exporta en API 29 (0 hits en platform_bionic) y QEMU 9.2 compila
 * backends/hostmem-shm.c incondicionalmente (y su sonda CONFIG_MEMFD
 * puede dar "true" enlazando contra símbolos inexistentes vía
 * --allow-shlib-undefined). Implementación mínima vía syscall
 * SYS_memfd_create: los objetos son anónimos, shm_unlink no hace
 * nada. En la práctica el arranque no usa memory-backend-shm;
 * basta con que compile y enlace. */
int memfd_create(const char *name, unsigned int flags) {
#ifdef SYS_memfd_create
    return (int)syscall(SYS_memfd_create, name, flags);
#else
    (void)name; (void)flags;
    errno = ENOSYS;
    return -1;
#endif
}

int shm_open(const char *name, int oflag, ...) {
    if (oflag & O_CREAT) {
        va_list ap;
        va_start(ap, oflag);
        (void)va_arg(ap, mode_t);
        va_end(ap);
    }
    char buf[200];
    const char *src = name ? name : "shm";
    unsigned long i = 0;
    /* memfd_create rechaza nombres con '/' y demasiado largos. */
    while (src[i] && i < sizeof(buf) - 1) {
        buf[i] = (src[i] == '/') ? '_' : src[i];
        i++;
    }
    buf[i] = '\0';
    unsigned int flags = (oflag & O_CLOEXEC) ? 1u /* MFD_CLOEXEC */ : 0u;
    return memfd_create(buf[0] ? buf : "shm", flags);
}

int shm_unlink(const char *name) {
    (void)name; /* objetos memfd anónimos: nada que desmontar */
    return 0;
}
EOF
mkdir -p "$PREFIX/lib"
"$CLANG" -O2 -fPIC -c "$WORK/frexpl_shim.c" -o "$WORK/frexpl_shim.o"
"$TOOLCHAIN/bin/llvm-ar" rcs "$PREFIX/lib/libfrexplshim.a" "$WORK/frexpl_shim.o"

# Declaraciones visibles en API 29: los headers del NDK r28 esconden
# frexpl/ldexpl tras su API de introducción (>=35), así que el test de
# glib (cc.links con -Werror=implicit-function-declaration) ni compila.
# Los símbolos los aporta el shim vía libm/libc interceptados abajo;
# aquí solo se hacen visibles las declaraciones en el math.h del
# sysroot del runner efímero de CI.
MATH_H="$SYSROOT/usr/include/math.h"
if [ -f "$MATH_H" ] && ! grep -q "OpenDeck frexpl shim decl" "$MATH_H" 2>/dev/null; then
  cat >> "$MATH_H" <<'EOF' || echo "AVISO: no pude añadir declaraciones a $MATH_H" >&2

/* OpenDeck frexpl shim decl: visibles en API 29 (ver scripts/native-qemu-deps.sh). */
#ifdef __cplusplus
extern "C" {
#endif
long double frexpl(long double, int*);
long double ldexpl(long double, int);
#ifdef __cplusplus
}
#endif
EOF
  echo "declaraciones frexpl/ldexpl añadidas a math.h del sysroot"
fi

# Declaraciones shm_open/shm_unlink/memfd_create en el sys/mman.h del
# sysroot (mismo motivo que math.h: en API 29 no están declarados y
# clang 19 convierte el implicit-declaration en error). Los símbolos
# los aporta el shim (arriba), enlazado en QEMU vía el parche 0003.
MMAN_H="$SYSROOT/usr/include/sys/mman.h"
if [ -f "$MMAN_H" ] && ! grep -q "OpenDeck shm/memfd shim decl" "$MMAN_H" 2>/dev/null; then
  cat >> "$MMAN_H" <<'EOMMAN' || echo "AVISO: no pude añadir declaraciones a $MMAN_H" >&2

/* OpenDeck shm/memfd shim decl: no existen en bionic API 29; los
 * implementa libfrexplshim.a (ver scripts/native-qemu-deps.sh). */
#ifdef __cplusplus
extern "C" {
#endif
int shm_open(const char*, int, ...);
int shm_unlink(const char*);
int memfd_create(const char*, unsigned int);
#ifdef __cplusplus
}
#endif
EOMMAN
  echo "declaraciones shm_open/shm_unlink/memfd_create añadidas a sys/mman.h del sysroot"
fi

# -lm interceptado en dos capas con linker scripts GROUP:
#  1) $PREFIX/lib/libm.a vía LIBRARY_PATH (para -lm a secas del driver).
#  2) el propio libm.so del sysroot (glib hace cc.find_library('m'), que
#     puede resolver la ruta del sysroot directamente y saltarse
#     LIBRARY_PATH): se mueve el stub a .open-deck-real y en su lugar
#     queda un GROUP(real, shim). El sysroot es el del runner efímero.
# Nada de wrappers ni flags en el comando del compilador: meson invoca
# al compilador con sondas tipo `clang -Wl,-v` (detección de linker) y
# cualquier flag extra ahí rompe la detección/sanity ("undefined main").
LIBM_SO="$SYSROOT/usr/lib/aarch64-linux-android/29/libm.so"
if [ ! -f "$LIBM_SO" ]; then
  LIBM_SO="$(find "$SYSROOT/usr/lib/aarch64-linux-android" -name libm.so 2>/dev/null | sort -V | tail -n 1)"
fi
if [ -z "${LIBM_SO:-}" ] || [ ! -f "$LIBM_SO" ]; then
  echo "ERROR: no encuentro libm.so del sysroot para API<=29" >&2
  exit 1
fi
LIBM_REAL="$LIBM_SO.open-deck-real"
if [ ! -f "$LIBM_REAL" ]; then
  if cp "$LIBM_SO" "$LIBM_REAL" 2>/dev/null; then
    cat > "$LIBM_SO" <<EOF
GROUP ( $LIBM_REAL $PREFIX/lib/libfrexplshim.a )
EOF
    echo "sysroot libm.so interceptado: GROUP(real + shim)"
  else
    echo "AVISO: no pude interceptar el libm.so del sysroot (¿sin permisos de escritura?); sigo solo con LIBRARY_PATH" >&2
    LIBM_REAL="$LIBM_SO"
  fi
else
  echo "sysroot libm.so ya interceptado en una corrida anterior"
fi
cat > "$PREFIX/lib/libm.a" <<EOF
GROUP ( $LIBM_REAL $PREFIX/lib/libfrexplshim.a )
EOF
export LIBRARY_PATH="$PREFIX/lib${LIBRARY_PATH:+:$LIBRARY_PATH}"
echo "libm interceptado: GROUP($LIBM_REAL + libfrexplshim.a); LIBRARY_PATH=$LIBRARY_PATH"

# Segunda capa, la que de verdad cuenta para glib: en bionic las funciones
# de libm viven en libc.so (libm.so es un stub casi vacío), así que el
# cc.links(frexpl, dependencies:[libm]) de glib solo puede resolver si el
# shim está tras libc.so, enlazado siempre. Interceptamos el libc.so del
# sysroot igual que libm.so: stub real a .open-deck-real + GROUP script.
LIBC_SO="$SYSROOT/usr/lib/aarch64-linux-android/29/libc.so"
if [ ! -f "$LIBC_SO" ]; then
  LIBC_SO="$(find "$SYSROOT/usr/lib/aarch64-linux-android" -name libc.so 2>/dev/null | sort -V | tail -n 1)"
fi
if [ -n "${LIBC_SO:-}" ] && [ -f "$LIBC_SO" ]; then
  LIBC_REAL="$LIBC_SO.open-deck-real"
  if [ ! -f "$LIBC_REAL" ]; then
    if cp "$LIBC_SO" "$LIBC_REAL" 2>/dev/null; then
      cat > "$LIBC_SO" <<EOF
GROUP ( $LIBC_REAL $PREFIX/lib/libfrexplshim.a )
EOF
      echo "sysroot libc.so interceptado: GROUP(real + shim)"
    else
      echo "AVISO: no pude interceptar libc.so del sysroot; el check de frexpl de glib puede fallar" >&2
    fi
  else
    echo "sysroot libc.so ya interceptado en una corrida anterior"
  fi
else
  echo "AVISO: no encuentro libc.so del sysroot para interceptarlo" >&2
fi

# Preflight: -lm debe resolver frexpl vía el script anterior (igual que
# el cc.links de glib), y el clang pelado debe pasar un sanity mínimo.
cat > "$WORK/preflight.c" <<'EOF'
long double frexpl(long double x, int *exp);
int main(void) { int e; long double m = frexpl(8.0L, &e); return (m < 0.4L || m >= 0.6L || e != 4) ? 1 : 0; }
EOF
if "$CLANG" "$WORK/preflight.c" -o "$WORK/preflight-nolm.exe" 2>"$WORK/preflight-nolm.log"; then
  echo "preflight OK: frexpl resuelve SIN -lm (libc del sysroot interceptado, como el cc.links de glib)"
else
  echo "preflight FALLO: frexpl no resuelve sin -lm:" >&2
  cat "$WORK/preflight-nolm.log" >&2
  exit 1
fi
if "$CLANG" "$WORK/preflight.c" -o "$WORK/preflight.exe" -lm 2>"$WORK/preflight.log"; then
  echo "preflight OK: -lm resuelve frexpl vía LIBRARY_PATH"
else
  echo "preflight FALLO: -lm no resuelve frexpl:" >&2
  cat "$WORK/preflight.log" >&2
  exit 1
fi
# Preflight calcado del test de glib: sin declaración manual y con
# -Werror=implicit-function-declaration, como hace meson en cc.links.
cat > "$WORK/preflight-hdr.c" <<'EOF'
#include <math.h>
long double x;
int main(void) { int e; return frexpl(x, &e) > 0; }
EOF
if "$CLANG" -Werror=implicit-function-declaration "$WORK/preflight-hdr.c" -o "$WORK/preflight-hdr.exe" -lm 2>"$WORK/preflight-hdr.log"; then
  echo "preflight OK: test tipo glib (math.h + -Werror=implicit-function-declaration + -lm)"
else
  echo "preflight FALLO: test tipo glib:" >&2
  cat "$WORK/preflight-hdr.log" >&2
  exit 1
fi
printf 'int main(void) { return 0; }\n' > "$WORK/sanitymain.c"
if "$CLANG" "$WORK/sanitymain.c" -o "$WORK/sanitymain.exe" 2>/dev/null; then
  echo "preflight OK: sanity main solo con clang pelado"
else
  echo "preflight FALLO: sanity con clang pelado" >&2
  exit 1
fi

cat > "$WORK/android-aarch64.cross" <<EOF
[binaries]
c = '$CLANG'
cpp = '$CLANGXX'
ar = '$TOOLCHAIN/bin/llvm-ar'
strip = '$TOOLCHAIN/bin/llvm-strip'
pkg-config = 'pkg-config'

[properties]
needs_exe_wrapper = true
pkg_config_libdir = ['$PREFIX/lib/pkgconfig', '$PREFIX/lib/aarch64-linux-gnu/pkgconfig']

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
      --disable-docs --disable-shared --enable-static \
      CC="$CLANG" CXX="$CLANGXX" CFLAGS="-O2 -fPIC -Wno-error=implicit-function-declaration"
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
    --cross-file "$CROSS" --prefix="$PREFIX" --default-library=static -Db_staticpic=true \
    -Dtests=disabled -Dlibpng=disabled -Darm-simd=disabled -Da64-neon=disabled
  ninja -C "$WORK/build-pixman"
  ninja -C "$WORK/build-pixman" install
fi

echo "==> [deps 2b/3] pcre2 10.44 (target Android)"
# Sin esto, meson encuentra el pcre2 del HOST por pkg-config (rutas
# mangled con el sysroot) y gregex.c no encuentra pcre2.h. Estático+PIC
# en nuestro prefijo: pkg-config lo encuentra primero.
if [ ! -f "$PREFIX/lib/pkgconfig/libpcre2-8.pc" ]; then
  fetch_src pcre2-10.44 \
    "https://github.com/PCRE2Project/pcre2/releases/download/pcre2-10.44/pcre2-10.44.tar.gz" \
    "https://sourceforge.net/projects/pcre/files/pcre2/10.44/pcre2-10.44.tar.gz"
  mkdir -p "$WORK/build-pcre2"
  (
    cd "$WORK/build-pcre2"
    "$WORK/pcre2-10.44/configure" --host=aarch64-linux-android --prefix="$PREFIX" \
      --enable-static --disable-shared --disable-pcre2grep \
      --disable-pcre2-16 --disable-pcre2-32 \
      CC="$CLANG" CXX="$CLANGXX" CFLAGS="-O2 -fPIC -Wno-error=implicit-function-declaration"
    make -j"$(nproc)"
    make install
  )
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
    --cross-file "$CROSS" --prefix="$PREFIX" --default-library=static -Db_staticpic=true \
    -Dintrospection=disabled -Dtests=false -Dinstalled_tests=false -Dnls=disabled \
    -Dman-pages=disabled -Ddocumentation=false \
    -Dselinux=disabled -Dlibmount=disabled -Dlibelf=disabled -Dxattr=false
  ninja -C "$WORK/build-glib"
  ninja -C "$WORK/build-glib" install
fi

echo "DONE deps: $PREFIX"
ls -l "$PREFIX/lib/pkgconfig/libffi.pc" "$PREFIX/lib/pkgconfig/pixman-1.pc" "$PREFIX/lib/pkgconfig/glib-2.0.pc"
