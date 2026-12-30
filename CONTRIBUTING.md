# Contribuir

## Regla número uno

**No se copia código de PocketNT** (ni de otros proyectos GPL que se hayan
estudiado). La estructura se estudió para separar responsabilidades; los
contratos y las implementaciones de OpenDeck son propios. Si necesitas
inspirarte de una implementación GPL ajena, documenta el enfoque en
`docs/subsystem-map.md` y escríbelo de cero.

## Flujo

1. Rama por feature/fix: `fix/…` o `feat/…`.
2. Cada cambio debe compilar y pasar tests: `scripts/test_app.sh`
   (necesita `mksquashfs` + `xorriso` para los E2E).
3. Los cambios de runtime nativo compilan standalone:
   `scripts/build_kernel.sh`.
4. Criterio de "implementado" (arquitectura §12): código + prueba
   automatizada + build reproducible. Carpetas y docs no cuentan.
5. PR con descripción de qué subsistema del mapa corresponde.

## Pines y verificación

- Toda URL de artefacto externo lleva SHA-256 fijado en el código
  (`KaliIso`, `ProotArtifacts`). Nunca autodescubras URLs.
- Para un nuevo release de Kali usa `scripts/make_rootfs.py <release>` y
  revisa el diff (incluye `TORRENT_TRACKERS`).
- `scripts/check_tree.py --strict` en CI evita que el scaffold placeholder
  vuelva a crecer sin notarse.

## Estilo

Java compacto como el repo actual, C++17 con `-Wall -Wextra`, scripts POSIX
bash. Mensajes de commit en inglés; UI en español.
