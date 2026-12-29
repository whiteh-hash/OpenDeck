# OpenDeck — arquitectura técnica

Estado: diseño propuesto, no implementación. Última revisión: 2026-12-29.

## 1. Objetivo y límites

OpenDeck es una aplicación Android que administra y presenta un userland Kali Linux ARM64 dentro del UID de la aplicación. Android conserva el kernel, el control de dispositivos, el framework y el aislamiento por UID. Kali aporta el filesystem de usuario, paquetes, herramientas y procesos Linux ARM64.

OpenDeck **no** implementa un kernel Linux, no arranca un segundo kernel y no ejecuta el modelo NT/Windows de PocketNT. Un rootfs Kali bajo PRoot sigue usando el kernel Android; PRoot no es una máquina virtual ni un kernel.

Objetivo inicial: Android ARM64, sin root obligatorio, instalación privada, terminal estable y ciclo de vida recuperable. Root, namespaces, montajes avanzados, aceleración GPU y escritorio completo son capacidades opcionales que deben detectarse y probarse, nunca asumirse.

## 2. Arquitectura lógica

```text
┌──────────────────────────── Android host ────────────────────────────┐
│ OpenDeck UI (Kotlin) ── Repository / UseCases ── Session Controller   │
│       │                    │                         │                │
│ SAF / Storage broker   Install & Update         Foreground Service   │
│       │                    │                         │                │
│       └────────────── Native Runtime Supervisor (JNI) ───────────────┤
│                                  │                                    │
│                         Runtime backend interface                    │
│                       ┌──────────┴───────────┐                        │
│                       │ PRoot backend (MVP)  │ Native backend (opt-in)│
│                       └──────────┬───────────┘                        │
│                                  │                                    │
│                      Kali ARM64 root filesystem                      │
│                      /bin /usr /etc /var /home                       │
│                                  │                                    │
│                PTY / process / signals / exit status                 │
│                                  │                                    │
│               Terminal renderer / optional GUI bridge                │
└──────────────────────────────────┴────────────────────────────────────┘
                 Android kernel, Binder, graphics, audio, network
```

### Componentes y responsabilidades

| Componente | Responsabilidad | Contrato verificable |
|---|---|---|
| UI Android | Inicio, instalación, perfiles, estado, logs, terminal | No ejecuta shell ni extrae rootfs en el hilo UI |
| Session Controller | Máquina de estados y exclusión de sesiones | Una sesión activa por rootfs; transiciones persistidas |
| Foreground Service | Mantener trabajo/sesión visible según políticas Android | Notificación, acción detener y recuperación |
| Runtime Supervisor | Crear procesos, PTY, señales, entorno y recolección | PID, exit code, stdout/stderr y cierre sin huérfanos |
| Backend PRoot | Traducir operaciones de filesystem y ejecutar rootfs | Backend aislado detrás de interfaz común |
| Rootfs Manager | Descargar, validar, extraer, instalar, actualizar y revertir | Manifiesto firmado, hashes, instalación atómica |
| Storage Broker | Exponer directorios elegidos por SAF | Solo URI/árbol concedido; no acceso global implícito |
| Network Broker | Diagnóstico y configuración de red del userland | Usa red Android; no promete interfaces privilegiadas |
| Terminal | PTY, teclado, IME, selección, scroll, colores y sesiones | Pruebas de UTF-8, resize, señales y procesos largos |
| GUI Bridge (experimental) | Presentar escritorio Linux en una superficie Android | Proceso separado; fallback a terminal |
| Device Bridges | Audio, input, USB y GPU opcionales | Cada bridge tiene detección, permiso y fallback |

## 3. Runtime y decisión de aislamiento

### MVP: PRoot ARM64

PRoot es el backend inicial porque puede ejecutar un userland ARM64 en espacio de usuario sin exigir root ni cambiar el kernel del teléfono. El coste es traducción de syscalls mediante ptrace, limitaciones de compatibilidad y rendimiento inferior al nativo.

Reglas:
- El binario PRoot y sus dependencias se compilan para `arm64-v8a`, se versionan y se prueban.
- El rootfs se mantiene dentro del almacenamiento privado de OpenDeck.
- El usuario root que ve dentro de PRoot no es root del Android host.
- No se habilita acceso a /dev, /proc, /sys o rutas del host sin una lista explícita.
- No se vende PRoot como aislamiento equivalente a una VM o a namespaces.
- Se registran versión, argumentos y resultado de cada lanzamiento.

### Backend alternativo

Definir `RuntimeBackend` para que otro backend pueda añadirse sin cambiar UI ni Rootfs Manager. Un backend con namespaces/chroot solo se habilita cuando el dispositivo demuestra las capacidades requeridas (root, user namespaces, mount namespace, seccomp y política SELinux compatible). No se debe depender de que Android permita esas operaciones.

No implementar un kernel propio. No copiar el kernel user-mode NT de PocketNT.

### Interfaz mínima del backend

- `probeCapabilities()`: capacidades reales y motivo de no disponibilidad.
- `start(rootfs, command, env, cwd, mounts, pty)`: devuelve identificador de sesión.
- `sendSignal(session, signal)`, `resizePty(session, cols, rows)`.
- `readEvents(session)`: salida, estado, errores y métricas.
- `stop(session, gracefulTimeout)`: SIGTERM, espera, SIGKILL solo al vencer.
- `close()`: libera descriptores y procesos.

## 4. Root filesystem Kali

### Formato y perfiles

Distribución ARM64 oficial de Kali como origen del userland. Los perfiles son manifiestos reproducibles, no tres imágenes mantenidas manualmente:

- **Minimal:** base, shell, apt, certificados, locales mínimos y utilidades de diagnóstico.
- **Standard:** Minimal más conjunto de herramientas de uso general seleccionado por manifiesto.
- **Full:** no descargar por defecto; instalación bajo demanda por espacio, tamaño y duración.

El manifiesto fija release/snapshot, arquitectura, URL, tamaño, SHA-256, firma, lista de paquetes y versión de esquema. La descarga no se considera confiable solo por HTTPS: validar firma y hash antes de extraer.

### Instalación transaccional

1. Comprobar arquitectura ARM64, espacio libre, batería/estado de red y versión Android.
2. Descargar a archivo temporal reanudable.
3. Verificar firma, hash y tamaño.
4. Extraer a `files/rootfs.staging`, rechazando path traversal, enlaces peligrosos, dispositivos y permisos no permitidos.
5. Validar estructura: `/bin/sh`, loader ARM64, dpkg status, apt sources y paquetes esenciales.
6. Escribir marcador de instalación con versión y manifiesto.
7. Renombrar staging a rootfs en operación recuperable; conservar backup hasta validar primer arranque.
8. Si el proceso se interrumpe, recuperar staging/backup al próximo inicio.

No modificar rootfs activo durante una extracción. No seguir symlinks fuera del staging. Mantener logs y razón de fallo.

### Persistencia y actualizaciones

Separar datos del usuario de la base del sistema. El MVP conserva `/home/opendeck` y configuración en el rootfs privado, con exportación/restauración antes de operaciones destructivas. APT opera dentro de PRoot y no actualiza el APK. Las actualizaciones del runtime/APK y del rootfs son canales distintos.

## 5. Sesiones y ciclo de vida

Máquina de estados:

```text
ABSENT -> DOWNLOADING -> VERIFYING -> EXTRACTING -> VALIDATING -> READY
READY -> STARTING -> RUNNING -> STOPPING -> READY
cualquier fase de instalación -> FAILED (staging conservado o limpiado de forma segura)
RUNNING -> INTERRUPTED -> RECOVERING -> READY
```

Persistir estado, versión de rootfs, hora, backend y último resultado. No persistir PIDs como identidad durable. Tras muerte del proceso Android, comprobar procesos por identidad/UID y limpiar únicamente hijos propios verificados. Una sola instancia de sesión por instalación. Stop ordenado, señales y timeout explícitos.

Android puede matar procesos incluso con servicio; el diseño debe reanudar o declarar sesión interrumpida, no prometer continuidad absoluta. El servicio foreground solo se usa durante trabajo que cumple políticas Android y con notificación visible.

## 6. Sistema de archivos y permisos

- Rootfs y datos privados: `Context.getFilesDir()` o almacenamiento interno equivalente.
- Caché temporal: `cacheDir`; se puede borrar sin perder instalación.
- Importación/exportación: Storage Access Framework (SAF), no permisos amplios por defecto.
- Directorios compartidos: bind mount PRoot solo a URI/directorio que el usuario concedió y con modo lectura/escritura explícito.
- Bloquear enlaces simbólicos y rutas que escapen del rootfs.
- No montar el almacenamiento completo del teléfono por conveniencia.
- No compartir sockets abstractos sin token/ACL de proceso y nombre aleatorio.

## 7. Red

Los procesos heredan la conectividad disponible para la app Android. DNS, proxy, VPN y restricciones de datos siguen sujetos al host. En PRoot no prometer interfaces de red, raw sockets, monitor mode, packet injection, Bluetooth HCI o cambios de routing que requieran privilegios/capacidades del kernel.

La UI debe mostrar diagnóstico real: resolución DNS, conexión TCP, conectividad Android y permisos. Las funciones de pentesting que requieren hardware o privilegios se declaran no disponibles si no se detectan.

## 8. Gráficos, escritorio, audio e input

Orden de entrega:
1. Terminal nativa Android con PTY robusto.
2. Sesión gráfica experimental separada, inicialmente con servidor/compositor Linux validado en Android.
3. Integración de teclado/ratón, portapapeles y resize.
4. Audio y GPU como bridges independientes.

No asumir que Vulkan Android equivale a Vulkan dentro del rootfs. No asumir Turnip, Zink, VirGL, DMA-BUF, Wayland o aceleración Adreno sin prueba en dispositivo. Cada backend gráfico debe exponer capabilities, renderer y fallback software. LlvmPipe/softpipe puede servir para compatibilidad, no como promesa de rendimiento.

Audio: bridge opcional con API Android (AudioTrack/AudioRecord) o servidor de audio compatible, con latencia y permisos medidos. Input: mapear Android KeyEvent/IME y dispositivos externos sin interceptar globalmente entradas.

## 9. Observabilidad

Logs estructurados por instalación y sesión: timestamp monotónico y UTC, etapa, backend, PID hijo, exit code, error nativo y versión. Redactar tokens, URLs firmadas y datos personales. Rotación por tamaño y retención limitada. Exportar diagnóstico con consentimiento.

## 10. Seguridad

- APK firmado; dependencias y artefactos fijados por hash.
- Rootfs validado por firma/hash antes de extracción.
- No ejecutar scripts descargados fuera del manifiesto validado.
- Validar entradas de comandos; preferir argv separado a concatenación de shell.
- PTY/socket local con permisos y autenticación de proceso.
- Limitar mounts, rutas y acceso a Android.
- No exponer ADB, SSH ni servicios de red por defecto.
- Actualizaciones con rollback; no borrar datos del usuario por fallo.
- Modelo de amenaza y SBOM antes de release.

## 11. Decisiones no cerradas

- Backend no-PRoot: requiere prototipo y matriz de capacidades.
- GUI/Wayland: spike técnico separado; no bloquea terminal.
- Audio: medir latencia y compatibilidad.
- GPU: solo después de tener GUI funcional y pruebas Vulkan/EGL reales.
- Mínimo Android/API: fijar tras validar foreground service, SAF y ABI en dispositivos objetivo.
- Distribución y actualización del rootfs: manifiestos, mirror, firma y política de snapshots.

## 12. Criterio de terminado

Un subsistema solo cambia a IMPLEMENTED cuando existe código, prueba automatizada relevante, build reproducible y evidencia de dispositivo para las funciones dependientes de Android/hardware. Documentación y carpetas no cuentan como implementación.
