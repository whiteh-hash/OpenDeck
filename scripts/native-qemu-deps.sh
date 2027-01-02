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

# Shim frexpl/ldexpl: bionic API 29 no exporta estos símbolos long double
# y glib aborta su configure sin frexpl enlazable ("missing or broken
# beyond repair"). Implementación por escalado exacto (multiplicar por
# 0.5/2.0 es exacto en binario). Se enlaza en glib vía cross-file y en el
# binario final de QEMU vía el parche 0003 sobre build_qemu_arm64.sh.
echo "==> [deps 0/3] shim frexpl/ldexpl para bionic"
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
EOF
mkdir -p "$PREFIX/lib"
"$CLANG" -O2 -fPIC -c "$WORK/frexpl_shim.c" -o "$WORK/frexpl_shim.o"
"$TOOLCHAIN/bin/llvm-ar" rcs "$PREFIX/lib/libfrexplshim.a" "$WORK/frexpl_shim.o"

# Wrappers de compilador: añaden el shim AL FINAL de cada invocación
# (tras los objetos, donde la extracción de archivos .a funciona) y el
# header solo cuando hay fuentes que compilar. Los flags en el exelist
# del cross file iban antes que los objetos y rompían el sanity check
# de meson (undefined main); las opciones built-in c_link_args no
# llegaban a los cc.links de glib. Aquí el propio script prueba en el
# runner qué flags enlazan bien un programa con main+frexpl y un
# programa solo con main, y usa esos.
cat > "$WORK/preflight.c" <<'EOF'
long double frexpl(long double x, int *exp);
int main(void) { int e; long double m = frexpl(8.0L, &e); return (m < 0.4L || m >= 0.6L || e != 4) ? 1 : 0; }
EOF
LINKFLAGS=""
for cand in "-L$PREFIX/lib -lfrexplshim" "-Wl,--undefined=frexpl -L$PREFIX/lib -lfrexplshim" "-L$PREFIX/lib -Wl,--whole-archive $PREFIX/lib/libfrexplshim.a -Wl,--no-whole-archive"; do
  # shellcheck disable=SC2086
  if "$CLANG" "$WORK/preflight.c" -o "$WORK/preflight.exe" $cand >/dev/null 2>&1; then
    LINKFLAGS="$cand"
    break
  fi
done
if [ -z "$LINKFLAGS" ]; then
  echo "ERROR: ningún juego de flags enlaza frexpl con $CLANG" >&2
  "$CLANG" "$WORK/preflight.c" -o "$WORK/preflight.exe" -L"$PREFIX/lib" -lfrexplshim >&2 || true
  exit 1
fi
echo "Preflight frexpl OK con flags: $LINKFLAGS"

make_wrapper() {
  local real="$1" wrapper="$2"
  cat > "$wrapper" <<EOF
#!/usr/bin/env bash
compile_only=false
has_source=false
for a in "\$@"; do
  [ "\$a" = "-c" ] && compile_only=true
  case "\$a" in *.c|*.cc|*.cpp|*.cxx|*.C|*.s|*.S) has_source=true ;; esac
done
extra=""
if [ "\$has_source" = true ]; then
  extra="\$extra -include $WORK/frexpl_shim.h"
fi
if [ "\$compile_only" = false ]; then
  extra="\$extra $LINKFLAGS"
fi
exec "$real" "\$@" \$extra
EOF
  chmod +x "$wrapper"
}
make_wrapper "$CLANG" "$WORK/android-clang-wrapper.sh"
make_wrapper "$CLANGXX" "$WORK/android-clangxx-wrapper.sh"

# Preflight a través del wrapper (el sanity check de meson lo usa como
# compilador completo, compile+link y link de .o sueltos): si algo falla
# aquí, el error queda en este log y no dentro de meson.
printf 'int main(void) { return 0; }\n' > "$WORK/sanitymain.c"
if "$WORK/android-clang-wrapper.sh" "$WORK/sanitymain.c" -o "$WORK/sanitymain.exe" 2>"$WORK/sanity1.log"; then
  echo "wrapper preflight 1 OK (main solo, compile+link)"
else
  echo "wrapper preflight 1 FALLO (main solo, compile+link):"; cat "$WORK/sanity1.log"
fi
if "$CLANG" -c "$WORK/sanitymain.c" -o "$WORK/sanitymain.o" 2>/dev/null && "$WORK/android-clang-wrapper.sh" "$WORK/sanitymain.o" -o "$WORK/sanitymain2.exe" 2>"$WORK/sanity2.log"; then
  echo "wrapper preflight 2 OK (link de .o suelto)"
else
  echo "wrapper preflight 2 FALLO (link de .o suelto):"; cat "$WORK/sanity2.log" 2>/dev/null
  "$CLANG" "$WORK/sanitymain.o" -o "$WORK/sanitymain3.exe" -L"$PREFIX/lib" -lfrexplshim 2>&1 | head -n 5
fi
if "$WORK/android-clang-wrapper.sh" "$WORK/preflight.c" -o "$WORK/preflight2.exe" 2>"$WORK/sanity3.log"; then
  echo "wrapper preflight 3 OK (main+frexpl vía wrapper)"
else
  echo "wrapper preflight 3 FALLO (main+frexpl vía wrapper):"; cat "$WORK/sanity3.log"
fi

cat > "$WORK/android-aarch64.cross" <<EOF
[binaries]
c = '$WORK/android-clang-wrapper.sh'
cpp = '$WORK/android-clangxx-wrapper.sh'
ar = '$TOOLCHAIN/bin/llvm-ar'
strip = '$TOOLCHAIN/bin/llvm-strip'
pkg-config = 'pkg-config'

[properties]
sys_root = '$SYSROOT'
needs_exe_wrapper = false

[built-in options]
c_args = ['-include', '$WORK/frexpl_shim.h']
c_link_args = ['-L$PREFIX/lib', '-lfrexplshim']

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
