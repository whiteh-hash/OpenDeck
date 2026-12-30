# Términos adicionales (artefactos de terceros)

OpenDeck descarga y verifica artefactos de terceros en tiempo de instalación.
El código de OpenDeck es de este repositorio (ver `LICENSE`), pero el
contenido del rootfs y los binarios del runtime conservan sus licencias
originales; este archivo resume las obligaciones relevantes.

## Kali Linux (rootfs)

- Kali es una distribución con miles de paquetes: Debian (GPL y afines) +
  herramientas de auditoría con licencias variadas (incluidas comerciales
  en `everything`). El uso del userland lo gobiernan esas licencias y la
  política de Offensive Security.
- La app descarga la imagen **oficial** (ISO live ARM64 por torrent) y
  verifica su SHA-256 contra el valor fijado. No redistribuye la imagen.

## PRoot y sus librerías (binario + loader + libtalloc + libandroid-shmem)

- Fuentes: repositorio estable de Termux (`packages.termux.dev`, aarch64),
  hashes SHA-256 fijados en `ProotArtifacts` y verificados antes de extraer.
- Licencias: PRoot es GPL-2.0(+) — se usa el **binario** como proceso
  separado (no se enlaza), igual que lo hacen las apps de la categoría;
  libtalloc LGPL-3.0; libandroid-shmem Apache-2.0. No se modifica el código:
  cualquier cambio requeriría publicar fuentes bajo GPL/LGPL.
- Los .deb originales se conservan disponibles públicamente en el repo de
  Termux; OpenDeck los re-descarga, no los redistribuye.

## libtorrent4j (motor de descarga)

- MIT; la nota de licencia ya va embebida en el APK
  (`res/raw/libtorrent4j_license.txt`).

## Reconocimiento de estructura

La separación de subsistemas se estudió sobre el árbol público de PocketNT
(GPL-3.0). No se copia su código; ver `docs/subsystem-map.md`.
