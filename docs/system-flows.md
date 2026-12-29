# OpenDeck — flujos del sistema y cableado entre subsistemas

Estado: especificación de integración. No implica que el código esté implementado.

Este documento define el recorrido de datos y control entre la app Android, el runtime y Kali ARM64. La referencia PocketNT se estudió por sus flujos de descarga, servicio de sesión, arranque del runtime, loader, shell y drivers; sus implementaciones Windows/NT no se reutilizan.

## 1. Mapa de cableado

```text
Android UI
  ├── SetupViewModel ── InstallCoordinator
  │                       ├── Network/Download
  │                       ├── ManifestVerifier
  │                       ├── SafeExtractor
  │                       ├── RootfsValidator
  │                       ├── AtomicActivator
  │                       └── InstallJournal + ProgressEvents
  │
  ├── SessionViewModel ── SessionController
  │                         ├── CapabilityProbe
  │                         ├── RuntimeSupervisor
  │                         │     └── RuntimeBackend (PRoot MVP)
  │                         ├── EnvironmentBuilder
  │                         ├── MountPlanner
  │                         ├── PtyBroker
  │                         └── Process/Signal Monitor
  │
  ├── Settings / Profiles ── ConfigRepository
  └── Diagnostics ── LogStore / Exporter

ForegroundService
  ├── owns visible long-running work notification
  ├── observes install/session controller
  └── stop / return / recovery actions

Rootfs (private app storage)
  ├── base Kali filesystem
  ├── user data (/home)
  ├── runtime metadata + manifest
  └── update staging + rollback slot

Android host services
  ├── SAF storage grants
  ├── ConnectivityManager / DNS
  ├── Audio APIs (optional bridge)
  ├── Input / display APIs
  └── GPU APIs (experimental bridge)
```

### Reglas de conexión

- UI nunca realiza descarga, hash, extracción ni espera de procesos en el hilo principal.
- Los ViewModels consumen un flujo tipado de eventos; no inspeccionan texto de logs para calcular progreso.
- InstallCoordinator y SessionController son dueños exclusivos de sus respectivas máquinas de estado.
- RuntimeSupervisor solo conoce la interfaz RuntimeBackend; no conoce pantallas Android.
- El rootfs activo es inmutable durante instalación/actualización; se escribe a staging y se activa después de validar.
- El ForegroundService muestra trabajo visible; no es dueño de la lógica de instalación ni guarda estado crítico.
- Cada operación recibe un operationId y emite eventos con ese mismo ID. Eventos viejos no pueden actualizar una operación nueva.

## 2. Primer arranque de OpenDeck (APK → estado listo)

1. Android instala el APK firmado.
2. Application crea repositorios, almacén de configuración y LogStore; no descarga Kali en el arranque de la app.
3. CapabilityProbe detecta ABI, versión Android, espacio libre, permisos y restricciones relevantes.
4. La UI lee InstallJournal y rootfs metadata.
5. Si no hay instalación válida, muestra onboarding y tamaño/perfil estimado.
6. Si hay instalación, valida metadatos y ofrece iniciar sesión.
7. Si el journal indica operación interrumpida, RecoveryManager resuelve staging/backup antes de permitir Start.

Salida: `APP_READY`, `NEEDS_INSTALL`, `RECOVERY_REQUIRED` o `UNSUPPORTED_DEVICE`.

## 3. Flujo completo de instalación Kali

```text
User selects profile
       |
Preflight (ABI / free space / network / consent)
       |
Create operationId + durable install journal
       |
Foreground work notification
       |
Resolve signed manifest + pinned artifact
       |
Download to .part (resume with HTTP Range if valid)
       |
Verify length + SHA-256 + manifest signature
       |
Extract to rootfs.staging (safe path policy)
       |
Validate ELF/ARM64 + /bin/sh + dpkg + apt + release
       |
Create metadata + fsync + close handles
       |
Atomic activation (old rootfs -> backup; staging -> active)
       |
Runtime smoke test (backend probe + /bin/sh -lc true)
       |
Commit install journal; remove backup only after success
       |
INSTALL_READY
```

### Contratos de cada fase

| Fase | Entrada | Salida válida | Fallo y recuperación |
|---|---|---|---|
| Preflight | perfil, device facts | espacio y ABI compatibles | no iniciar descarga; explicar causa |
| Manifest | release/profile | manifiesto firmado y soportado | rechazar; nunca fallback silencioso |
| Download | URL del manifiesto | archivo parcial reanudable | conservar parcial solo si ETag/Range coinciden |
| Verify | archivo + digest | artefacto verificado | eliminar/cuarentenar parcial corrupto |
| Extract | artefacto verificado | staging contenido en destino | borrar solo staging; proteger contra traversal/symlink |
| Validate | staging | rootfs ARM64 funcional | staging queda inválido; no activar |
| Activate | staging + active | active nuevo y backup anterior | journal permite completar o revertir |
| Smoke test | rootfs activo | shell inicia y termina exit 0 | restaurar backup |
| Commit | journal + test | instalación READY | conservar backup hasta commit durable |

### Descarga, velocidad y loading

El downloader emite `DownloadProgress(bytesReceived, totalBytes?, instantaneousBytesPerSecond?, phase)`. La UI:
- muestra porcentaje solo si totalBytes es conocido y válido;
- si no hay Content-Length, muestra bytes recibidos y spinner indeterminado;
- calcula velocidad sobre ventana temporal monotónica, no sobre tiempo de pared;
- detecta estancamiento cuando los bytes no cambian durante el umbral configurable;
- distingue sin red, servidor silencioso, velocidad baja, respuesta HTTP inválida y hash incorrecto;
- no declara fallo por un único intervalo lento;
- permite pausar/cancelar cuando la fase lo permite;
- al reanudar, valida ETag/Last-Modified y Content-Range antes de anexar bytes.

El porcentaje es de la fase actual y no se debe fingir un progreso total lineal entre descarga, extracción y validación. Mostrar etapa con progreso propio: `Downloading 62%`, `Verifying`, `Extracting 38%`, `Validating`. No inventar ETA.

### Seguridad del extractor

- Rechazar rutas absolutas, `..`, nombres inválidos y cualquier destino fuera del staging.
- No seguir enlaces simbólicos durante extracción.
- Rechazar dispositivos, sockets y entradas especiales no necesarias.
- Limitar número de entradas, tamaño expandido y ratio de expansión.
- Preservar permisos solo dentro de una allowlist; normalizar propietario a UID de la app.
- Crear enlaces simbólicos solo tras validar destino y política.
- No ejecutar scripts de postinstalación durante extracción.
- No aceptar un manifiesto cuyo esquema, firma, release o arquitectura no coincidan.

## 4. Flujo de arranque de Kali (Start → shell)

El término "boot" en OpenDeck significa iniciar un userland dentro del kernel Android, no bootloader ni kernel boot.

1. UI solicita Start con rootfsId, perfil y configuración.
2. SessionController adquiere lock exclusivo para esa instalación.
3. CapabilityProbe vuelve a comprobar backend y permisos requeridos.
4. RootfsValidator comprueba marker, versión y estructura mínima.
5. MountPlanner calcula mounts privados y SAF autorizados; no monta rutas globales del teléfono.
6. EnvironmentBuilder crea HOME, PATH, LANG, TMPDIR, TERM, TZ y variables de runtime con valores validados.
7. RuntimeSupervisor inicia el backend PRoot y lanza comando de init definido por OpenDeck.
8. Init del userland prepara directorios temporales y pseudo-filesystems solo donde PRoot y Android lo permitan; no simula systemd si no puede funcionar.
9. Se inicia shell interactivo/PTY y se comprueba handshake.
10. SessionController cambia a RUNNING y la UI habilita terminal.

### Secuencia conceptual

```text
Android Activity -> SessionController -> RuntimeSupervisor
       |                    |                   |
       |                lock rootfs             |
       |                    |              CapabilityProbe
       |                    |                   |
       |                    +--------------> MountPlanner
       |                    |                   |
       |                    +--------------> EnvironmentBuilder
       |                                        |
       |                                  PRoot execve
       |                                        |
       |                              Kali /bin/sh + PTY
       |                                        |
       <---------- SessionStarted + PTY events-+
```

No usar `systemd` como requisito por defecto dentro de PRoot. Servicios que no requieren PID 1 se ejecutan como procesos supervisados por OpenDeck. Si se añade un init compatible, debe probarse su comportamiento de PID, señales, reaping y apagado en el backend concreto.

## 5. Loader y lanzamiento de programas

OpenDeck no tiene un loader PE/NT. El loader de programas es el del userland Linux:
- El runtime invoca `execve` con argv separado, cwd y entorno explícitos.
- El kernel Android carga ELF ARM64 usando el intérprete ELF declarado (dynamic linker) del rootfs.
- Se valida arquitectura ELF antes de intentar ejecutar binarios descargados o importados.
- Scripts se ejecutan mediante su shebang solo si el intérprete existe.
- Los errores ENOENT, EACCES, ENOEXEC y missing shared library se muestran diferenciados.
- Para programas GUI, el proceso se conecta a un servidor gráfico Linux separado; no se afirma que cualquier app Linux abra como una app Android nativa.
- No hay soporte Windows/PE, Wine ni Prism en el alcance base.

## 6. Servicios del entorno (service wiring)

Modelo inicial sin systemd obligatorio:

| Servicio lógico | Dueño | Inicio | Detención |
|---|---|---|---|
| Session supervisor | Android RuntimeSupervisor | Start | Stop / process death |
| PTY shell | RuntimeSupervisor | después del backend | señal + cierre PTY |
| Optional GUI server | GuiBridge | bajo demanda | al cerrar sesión |
| Audio bridge | Android AudioBridge | bajo demanda | release AudioTrack/Record |
| Network diagnostics | Android NetworkBroker | al abrir diagnóstico | cancelar jobs |
| Package operations | PackageTaskRunner | solicitud apt | SIGTERM/timeout |
| Log collector | Android LogStore | Application | rotación/cierre |
| Foreground notification | ForegroundService | operación larga activa | fin de operación |

No ejecutar daemon persistente como root. No abrir SSH/VNC o puertos de escucha por defecto. Los procesos deben quedar asociados a la sesión y ser detenidos/limpiados por el supervisor.

## 7. Sesión, procesos y terminal

- Cada sesión tiene sessionId y rootfsId.
- Cada proceso lanzado tiene processId lógico, PID host observado y comando redactado.
- PTY es el canal de terminal; stdout/stderr no se mezclan si se usa modo pipes.
- Resize actualiza winsize del PTY.
- Ctrl-C envía SIGINT al foreground process group; Ctrl-D cierra stdin; Stop inicia SIGTERM.
- Al vencer timeout, solo se termina el process group verificado que pertenece a la sesión.
- Al perder Activity, la sesión puede seguir según política del servicio y restricciones Android.
- Al morir proceso anfitrión, marcar INTERRUPTED; no declarar que la sesión sobrevivió.
- No usar PID como identidad permanente tras reinicio del proceso.

## 8. Shutdown ordenado

1. Deshabilitar nuevas órdenes.
2. Cerrar GUI bridge y tareas opcionales.
3. Enviar SIGHUP/SIGTERM al shell y grupos supervisados.
4. Esperar timeout configurable y recoger exit codes.
5. Cerrar PTY, pipes, sockets y mounts temporales.
6. Limpiar solo recursos creados por esa sesión.
7. Liberar lock rootfs y foreground service.
8. Persistir STOPPED y resumen de sesión.

No ejecutar limpieza agresiva del home ni de datos del usuario al detener.

## 9. Actualización y rollback

- APT modifica el rootfs activo mediante una tarea supervisada y con backup/export previo recomendado; nunca mientras otra sesión usa el mismo rootfs.
- Actualización de imagen base crea nueva generación en staging.
- Validación, activación y smoke test siguen el flujo de instalación.
- Datos de usuario se guardan fuera de la generación base o se migran con esquema versionado.
- Si falla el primer arranque, revertir generación; conservar logs.
- APK y rootfs tienen versiones y canales de actualización separados.

## 10. UI state / loading state

Estados de instalación:
`IDLE`, `PREFLIGHT`, `RESOLVING_MANIFEST`, `DOWNLOADING`, `PAUSED`, `VERIFYING`, `EXTRACTING`, `VALIDATING`, `ACTIVATING`, `SMOKE_TEST`, `READY`, `CANCELLED`, `FAILED`, `RECOVERING`.

Estados de sesión:
`STOPPED`, `CHECKING`, `PREPARING`, `STARTING_BACKEND`, `STARTING_USERLAND`, `STARTING_TERMINAL`, `RUNNING`, `STOPPING`, `INTERRUPTED`, `FAILED`.

Cada evento incluye `operationId/sessionId`, timestamp monotónico, phase, progress?, messageCode y recoverability. Mensajes visibles se localizan por messageCode; los logs técnicos no se muestran directamente al usuario.

## 11. Contrato de eventos tipados

- `OperationStarted(id, kind)`
- `PhaseChanged(id, phase)`
- `ProgressChanged(id, completed, total?, unit)`
- `ThroughputChanged(id, bytesPerSecond)`
- `WarningRaised(id, code, recoverable)`
- `OperationFailed(id, code, diagnosticId)`
- `OperationCompleted(id, result)`
- `SessionOutput(sessionId, stream, bytes)`
- `SessionExited(sessionId, exitCode, signal?)`

UI descarta eventos cuyo ID no coincide con la operación visible. Progreso siempre monotónico dentro de una fase; al cambiar de fase se reinicia el progreso de esa fase.

## 12. Pruebas de integración obligatorias

1. Instalación limpia con descarga completa.
2. Descarga sin Content-Length.
3. Pérdida de red, reanudación con ETag correcto e incorrecto.
4. Servidor lento/silencioso y cancelación.
5. Hash/firma inválidos.
6. Archivo comprimido con traversal, symlink escape y tamaño expandido excesivo.
7. Muerte de proceso en cada frontera de journal.
8. Espacio insuficiente durante descarga y extracción.
9. Activación fallida y rollback.
10. Start, shell, PTY, UTF-8, resize, Ctrl-C, Ctrl-D y proceso largo.
11. apt update/install/remove con resultado y salida capturados.
12. Stop con hijos activos y verificación de no dejar procesos huérfanos.
13. Suspensión Android, muerte del proceso app y recuperación.
14. Actualización con sesión activa (debe bloquearse o solicitar cierre).
15. SAF revocado y mounts inválidos.
16. Verificación de logs sin secretos ni datos privados.

## 13. Estados de implementación

Todo lo anterior está DESIGNED. Para declarar IMPLEMENTED hacen falta clases reales, pruebas y build. Para declarar TESTED_DEVICE se debe adjuntar modelo, versión Android, pasos, logs y resultado. Ningún diagrama es evidencia de ejecución.
