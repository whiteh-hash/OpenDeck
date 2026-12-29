# Matriz de hardware y compatibilidad

Estado: requisitos de validación; ningún dispositivo se declara compatible hasta completar las pruebas.

## Plataforma objetivo inicial

Referencia de laboratorio propuesta: Samsung Galaxy S20 FE 5G, Snapdragon 865, Adreno 650, Android 13 (dato de objetivo, no evidencia de prueba ejecutada). ABI requerida: `arm64-v8a`.

## Capacidades a detectar

| Área | Detección | Criterio |
|---|---|---|
| ABI | `Build.SUPPORTED_ABIS`, ELF headers | arm64-v8a obligatorio para MVP |
| Android | SDK, permisos, políticas foreground service | instalación e inicio sin APIs no disponibles |
| Memoria | ActivityManager + memoria del proceso | no prometer perfiles que excedan memoria libre |
| Almacenamiento | StatFs en destino privado | espacio mínimo calculado del manifiesto + margen |
| Kernel | `uname`, procfs permitido, page size | diagnóstico; no inferir namespaces por versión |
| PRoot | ejecutar prueba mínima real | shell, fork, execve, señales, symlinks y apt |
| Red | ConnectivityManager + DNS/TCP | conectividad documentada, sin capacidades raw asumidas |
| GPU | renderer EGL/Vulkan consultado desde backend | aceleración solo si el backend informa renderer y prueba |
| Audio | enumerar dispositivos y permiso | reproducción/captura probadas con latencia |
| Teclado/ratón | Android InputDevice y KeyEvent | layout, IME, teclas especiales, mouse y resize |

## Perfil de prueba de dispositivo

Registrar en cada ejecución:
- fabricante/modelo, SoC y GPU;
- versión/build Android, ABI y page size;
- versión OpenDeck, backend y versión PRoot;
- rootfs release, perfil, hash y espacio ocupado;
- memoria libre/peak RSS, CPU y temperatura;
- renderer gráfico real, resolución y FPS si GUI está activa;
- resultado, logs y pasos reproducibles.

## Dispositivos y estados

| Dispositivo | Estado |
|---|---|
| Galaxy S20 FE 5G / Snapdragon 865 / Android 13 | objetivo de validación; aún no verificado en este ciclo |
| Otros ARM64 | no evaluados |
| x86/x86_64 | fuera del MVP |
| Android con root | backend alternativo no implementado |

No publicar "compatible" hasta pasar instalación limpia, arranque, terminal, apt, suspensión/reanudación, almacenamiento, red, actualización y recuperación.
