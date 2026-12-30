# kernel/

OpenDeck **no implementa un kernel**: el kernel real es Android y el userland
corre vía PRoot. Este directorio solo contiene el runtime nativo propio:

- `runtime/` — C++: supervisor de procesos (spawn/execve, PTY con
  grantpt/unlockpt, señales al grupo), constructor de comandos PRoot validado,
  y el puente JNI. Compila para `arm64-v8a` (vía Gradle o
  `scripts/build_kernel.sh`).
- `CMakeLists.txt` — build real (solo compila `runtime/`).

El espejo de subsistemas NT (src/, tests/: syscalls, objetos, registry,
WIM, LZX/LZMS, NLS…) de la referencia PocketNT se retiró: ver
`docs/subsystem-map.md` — no se portan.
