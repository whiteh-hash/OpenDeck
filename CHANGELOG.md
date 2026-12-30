# Changelog

## 0.1.0 (2026-12)

Primera versión funcional de extremo a extremo: instalador por torrent oficial
+ runtime completo + escritorio.

### Instalación
- Descarga del ISO live ARM64 de Kali por el torrent oficial, con SHA-256 del
  ISO y del .torrent fijados y verificados; trackers oficiales aplicados
  explícitamente (workaround del bug libtorrent4j #304).
- I/O de disco POSIX (evita el abort mmap/FUSE de Android 15, issue #317),
  listen dual-stack IPv4/IPv6, límites de parada en lugar de bucle infinito.
- Extracción ISO9660/SquashFS segura, validación del rootfs ARM64 y
  activación atómica con backup y journal de recuperación.

### Runtime
- Motor PRoot fijado (binario, loader, libtalloc, libandroid-shmem del repo
  estable de Termux, verificados por SHA-256) e instalado en `files/kali/native`.
- PTY nativo C++ (grantpt/unlockpt, sin carrera setpgid/setsid) con soporte
  de entorno host para PRoot (`PROOT_LOADER`, `LD_LIBRARY_PATH`…).
- `RuntimeService` en foreground con terminal interactivo en la app.

### Escritorio y puentes
- Cliente VNC/RFB propio (3.8/3.7/3.3, Raw+CopyRect+DesktopSize) y visor con
  teclado, ratón táctil (tap/arrastre/pulsación larga), clipboard bidireccional
  y resize.
- Puente de audio: monitor de pulseaudio del guest → PCM s16le → AudioTrack.
- Perfiles de herramientas Kali (headless/top10/default/everything) vía apt
  en el guest.
- Scripts guest (desktop/audio/perfiles/firstboot) instalados y bind-montados
  en `/opendeck`.

### Tooling
- Gradle wrapper 8.10.2, `build_apk.sh`, `sign_apk.sh`, `build_kernel.sh`,
  `test_app.sh`, `make_rootfs.py` (actualiza/verifica pins), `check_tree.py`
  (auditoría implemented vs scaffold).
- Suite de tests JVM: 34 (incluye E2E con ISO real y protocolo VNC contra
  servidor RFB falso).
