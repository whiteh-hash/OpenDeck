# Seguridad

## Modelo de amenaza

OpenDeck ejecuta un userland Kali dentro del UID de la app Android usando
PRoot: **traducción en espacio de usuario, no aislamiento**. Las fronteras
internas de Linux (permisos de archivo, usuarios del guest) se simulan, no se
imponen. No lo uses contra contenido hostil ni lo trates como sandbox.

Fuera del rootfs, la app solo toca: su almacenamiento privado, el cacheDir, y
directorios concedidos explícitamente (SAF). Sin root, sin ADB, sin
servicios de red expuestos.

## Cadena de suministro

- Todas las identidades están fijadas por SHA-256 en el código (`KaliIso`,
  `ProotArtifacts`): ISO, torrent y los 3 paquetes de PRoot. La descarga
  verifica el hash **antes** de usar el artefacto.
- Extracción restringida: del .deb de PRoot solo se extraen 4 entradas
  mapeadas y conocidas; el resto se ignora.
- Del ISO solo se extrae `live/filesystem.squashfs` con lector propio
  (sin traversal, sin symlinks peligrosos).
- Actualiza los pins con `scripts/make_rootfs.py <release>` y revisa el
  diff antes de firmar.

## Vulnerabilidades conocidas de dependencias

- libtorrent4j 2.1.0-39: OpenSSL compilado sin hilos puede crashear
  (issue #318); el diseño es reanudable (retry continúa la descarga).
  Vigilar una release corregida antes de actualizar.
- PRoot ejecuta con `PROOT_NO_SECCOMP=1` (mitigación de estabilidad en
  kernels Android): menos filtrado de syscalls, mismo modelo de "sin
  aislamiento real" descrito arriba.

## Reportes

Abre un issue privado o contacta al maintainer; incluye versión de la app,
modelo de dispositivo, versión de Android y log copiado con el botón
"Copiar error completo".
