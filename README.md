# OpenDeck

**Kali Linux ARM64 en tu teléfono Android — sin root, sin VM, sin segundo kernel.**

OpenDeck instala el userland oficial de Kali Linux 2026.4 (live, ARM64) en el
almacenamiento privado de la app y lo ejecuta con el motor PRoot: el kernel
sigue siendo el de Android, los procesos de Kali corren nativos en el UID de
la aplicación, con terminal interactiva, escritorio gráfico por VNC, puente de
audio y perfiles de herramientas.

```text
Instalar (torrent oficial verificado) → Terminal Kali (PTY nativo)
                                      → Escritorio Kali (X+VNC en el guest, visor RFB en la app)
                                      → Audio Kali → Android (pulseaudio → AudioTrack)
                                      → Perfiles kali-linux-{headless,top10,default,everything}
```

## Estado

| Subsistema | Estado |
|---|---|
| Instalador por torrent oficial (SHA-256 fijados) | implementado |
| Extracción ISO9660/SquashFS + activación atómica con rollback | implementado |
| Motor PRoot fijado (binario+loader+libs desde Termux, verificado) | implementado |
| Terminal interactivo (PTY nativo C++ + JNI) | implementado |
| Escritorio gráfico (VNC/RFB) + teclado/ratón/clipboard/resize | implementado |
| Puente de audio (pulseaudio monitor → AudioTrack) | implementado |
| Perfiles de herramientas en el guest (apt) | implementado |
| Drivers Windows / D3D / WASAPI / SxS (`driver/`, `setup/`, `shell/` de la referencia PocketNT) | **no portados por diseño** (ver `docs/subsystem-map.md`) |

Rama de referencia de arquitectura: `docs/architecture.md`. La correspondencia
con la estructura estudiada de PocketNT y las decisiones de qué se porta y qué
no: `docs/subsystem-map.md`.

## Requisitos

- Teléfono Android **ARM64**, Android 9+ (API 28+).
- ~5 GiB libres para el ISO + rootfs (el ISO puede borrarse tras instalar).
- Red para el torrent (1.º arranque) y apt del guest.

## Build

```bash
scripts/build_apk.sh          # APK debug → app/build/outputs/apk/debug/
scripts/sign_apk.sh           # APK release firmado (genera keystore local si falta)
scripts/build_kernel.sh       # .so del runtime nativo standalone (NDK arm64-v8a)
scripts/test_app.sh           # suite de tests (necesita mksquashfs + xorriso)
python3 scripts/make_rootfs.py 2026.4 --check   # verifica los pins contra upstream
python3 scripts/check_tree.py                   # auditoría implemented vs scaffold
```

Toolchain: JDK 17+, Android SDK (compileSdk 35, NDK 27, CMake 3.22.1+). El
Gradle wrapper (8.10.2) está incluido.

## Uso

1. **Instalar Kali** — descarga el torrent oficial (verificado por SHA-256
   fijado) y activa el rootfs de forma atómica con journal de recuperación.
2. **Abrir Kali** — terminal de login interactivo en la propia app.
3. **Escritorio Kali (VNC)** — arranca X+tigervnc+openbox dentro del guest y
   muestra el escritorio; teclado, ratón táctil (tap=click, arrastrar=mover,
   pulsación larga=clic derecho) y portapapeles bidireccional.
4. **Audio** — puente pulseaudio→AudioTrack del teléfono.
5. **Conjuntos de herramientas** — instala metapaquetes de Kali en el rootfs
   (`headless`, `top10`, `default`, `everything`).

## Seguridad y honestidad del modelo

- Todas las identidades están **fijadas por hash**: ISO, torrent, paquetes
  PRoot (repo estable de Termux). Nada se autodescubre por URL.
- El "root" del guest no es root de Android: PRoot traduce en espacio de
  usuario; no hay aislamiento tipo VM/namespaces. Trátalo como una
  herramienta personal, no como un sandbox hostil.
- Los trackers del torrent se fijan en `KaliIso.TORRENT_TRACKERS` (workaround
  del bug libtorrent4j #304) — ver `AGENTS.md` antes de actualizar la
  dependencia.

## Licencias

Código de OpenDeck: ver `LICENSE`. Los artefactos de terceros que la app
descarga y verifica conservan sus licencias originales: Kali (paquetes GPL y
propios), PRoot/libtalloc/libandroid-shmem (GPL/LGPL, binarios del repo
estable de Termux), libtorrent4j (MIT, ya anotada en el APK). Detalles en
`ADDITIONAL-TERMS.md`.

## Créditos

La separación de responsabilidades se estudió sobre la estructura pública de
[PocketNT](https://github.com/everettjf/PocketNT) (runtime de user-mode NT
para Windows sobre Android). **No se copia ni una línea de su código**: la
correspondencia de subsistemas y qué se rediseña está documentada en
`docs/subsystem-map.md`.
