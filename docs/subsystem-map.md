# OpenDeck — correspondencia de subsistemas y rediseño propio

Estado: análisis de estructura y propuesta de arquitectura. No es una copia funcional de PocketNT.

## Principio

PocketNT es un runtime de user-mode NT para ejecutar programas Windows sobre Android. OpenDeck ejecuta un userland Kali Linux ARM64 sobre el kernel Android. La coincidencia de nombres de carpetas no significa equivalencia técnica. Se conserva la idea de separar responsabilidades, pero se rediseñan los contratos y las implementaciones.

## Correspondencia de subsistemas

| Estructura estudiada en PocketNT | Qué hace en PocketNT (según su árbol/documentación) | Subsistema OpenDeck correcto | Decisión |
|---|---|---|---|
| `app/` | Android UI, descarga, sesión y servicio | Android app + coordinadores | Reimplementar Kotlin; UI no contiene runtime |
| `app/Flow.java` | Estado de red, velocidad, stall y mensajes de descarga | `DownloadMonitor` + typed progress events | Reimplementar; sin copiar código |
| `app/Download.java` | Descarga de imagen y verificación | `ArtifactDownloader` | HTTP Range/ETag, hash y firma |
| `app/Session.java` | Estado compartido de la sesión Windows | `SessionController` | Máquina de estados Linux, una sesión/rootfs |
| `app/SessionService.java` | Servicio foreground para sesión y setup | `ForegroundWorkService` | Cumplir restricciones Android actuales |
| `app/Kernel.java` | Wrapper del runtime NT nativo | `RuntimeSupervisor` | No kernel propio; backend PRoot inicialmente |
| `kernel/` | Kernel NT en user mode: procesos, objetos, syscalls, memoria, registry, etc. | `runtime/` + `process/` + `filesystem/` | No portar subsistemas NT; el kernel real es Android |
| `kernel/src/boot.*` | Inicialización del runtime NT | `UserlandBootstrap` | Construir entorno Kali y ejecutar init de sesión |
| `kernel/src/syscall.*` | Dispatch de syscalls NT | Kernel Android + ABI Linux vía backend | No reimplementar syscalls Linux |
| `kernel/src/spawn.*`, `nt/process.*` | Creación de procesos Windows | `ProcessLauncher` | execve/argv/ELF ARM64, supervisión de hijos |
| `kernel/src/fs.*`, `nt/file.*`, `nt/mount.*` | Objetos y filesystem Windows | `RootfsManager`, `MountPlanner`, `StorageBroker` | Rootfs privado y SAF explícito |
| `setup/` | Construcción/extracción de imagen Windows (WIM/ISO/LZX/LZMS) | `RootfsInstaller` | Descargar rootfs Kali ARM64; no usar parser WIM |
| `shell/` | Shell/desktop Windows y programas | `Terminal` + `LinuxDesktopBridge` | Terminal primero; GUI por separado |
| `driver/audio/` | Audio Windows/guest | `AndroidAudioBridge` | AudioTrack/AudioRecord, experimental |
| `driver/vulkan/`, `driver/gpu/`, `driver/gl/` | Driver gráfico NT/D3D sobre Vulkan | `GraphicsBridge` | No portar D3D/UMD; validar EGL/Vulkan/Wayland |
| `driver/ui/` | Integración UI de Windows | Android input/display bridge | APIs Android, sin driver Windows |
| `scripts/make_rootfs.py` | Construye rootfs Windows desde archivos del SO | `rootfs-manifest` + pipeline de Kali | Usar artefactos Kali verificados, no Windows |
| `scripts/build_*.sh` | Compila runtime/driver/shell APK | Gradle + CMake/NDK pipeline | Toolchain propia y builds por ABI |
| `scripts/test_device.sh`, `test_gpu.sh` | Pruebas de dispositivo/GPU | device test suite | Pruebas reales, sin emulador como sustituto |
| `tests/guest/` | Suite de compatibilidad de programas Windows | runtime/rootfs/session integration tests | Casos Linux: shell, apt, ELF, mounts, señales |

## Subsistemas OpenDeck que deben existir

### A. Android application layer
- Application bootstrap, navegación, onboarding y settings.
- SetupViewModel y SessionViewModel.
- InstallCoordinator y SessionController.
- ForegroundWorkService.
- Permission/SAF broker.
- Diagnostics, logs y export.

### B. Artifact and rootfs pipeline
- ReleaseManifest parser/schema.
- SignatureVerifier y SHA-256 verifier.
- Download manager con reanudación segura.
- SafeExtractor.
- RootfsValidator.
- Generation/slot manager.
- Install journal y crash recovery.
- Backup/restore de datos de usuario.

### C. Linux runtime
- RuntimeBackend interface.
- PRootBackend ARM64.
- CapabilityProbe.
- EnvironmentBuilder.
- MountPlanner.
- ProcessLauncher.
- PTY broker y signal routing.
- Process reaper y session shutdown.
- Runtime diagnostics.

### D. Kali userland integration
- Release/profile manifests.
- apt source policy y package task runner.
- locales, timezone, certificates, DNS.
- HOME y permisos.
- import/export de archivos.
- configuración de shell y perfiles.

### E. Terminal and graphical session
- Terminal emulator Android.
- PTY resize, UTF-8, IME, shortcuts, mouse/keyboard.
- Optional GUI server/compositor.
- Display/input bridge.
- Audio bridge.
- GPU capability bridge.
- Clipboard bridge.

### F. Reliability and security
- typed events and operation IDs.
- durable state machine.
- bounded logs and redaction.
- signed artifacts and SBOM.
- path traversal/symlink defenses.
- no host-root claims, no broad storage grants.
- integration tests and device evidence.

## Nombres heredados del scaffold

Las rutas `kernel/`, `setup/`, `shell/` y `driver/` existen porque el árbol inicial se replicó estructuralmente. Antes de escribir implementaciones, deben renombrarse o documentarse para que no sugieran un kernel NT/Windows:
- `kernel/` → `runtime/` (recomendado).
- `setup/` → `installer/` o `rootfs/`.
- `shell/` → `terminal/` y `desktop/`.
- `driver/` → `bridges/`.

No hacer un rename masivo sin migrar referencias de build, CI y documentación. Esta es una decisión de migración previa al primer código nativo.

## Qué no se traslada

- NT syscall dispatcher, NT object manager, registry, PE loader, Windows services, WIM/ISO Windows parser.
- Direct3D UMD, DXBC/DXIL translation, Windows Vulkan ICD.
- Windows shell, taskbar, Explorer y Win32 UI.
- Prism/x64 Windows translation.

## Orden de implementación con dependencias

1. Repo hygiene: retirar placeholders y sustituir scaffold por layout OpenDeck claro.
2. Build base Android + CI + unit tests.
3. Manifest, verifier, downloader, extractor, journal y rootfs validator.
4. RuntimeBackend + PRoot ARM64 + shell smoke test.
5. SessionController + PTY + terminal.
6. apt task runner, storage SAF, networking diagnostics.
7. shutdown/recovery/update/rollback.
8. GUI bridge experimental.
9. audio/input/clipboard integration.
10. GPU acceleration only after a working GUI and hardware proof.

No saltar al escritorio o GPU antes de tener instalación, arranque, sesión y recuperación fiables.
