# Desarrollo y verificación

Estado: proceso propuesto. No afirmar que exista ya una build funcional.

## Toolchain prevista

- Android Studio/Gradle para APK y UI Kotlin.
- Android SDK y NDK fijados por versión.
- CMake/Ninja para supervisor nativo y dependencias nativas.
- ABI inicial: arm64-v8a.
- JDK fijado en CI.
- Dependencias y descargas con versión/hash fijados.
- Build reproducible en Linux CI; sin binarios locales no declarados.

## Capas del repositorio

- `app/`: manifest, UI Android, navegación y permisos.
- `kernel/`: nombre histórico del scaffold; **no** alojará un kernel Linux propio. Renombrar conceptualmente como runtime/supervisor y decidir cambio físico antes de introducir código.
- `setup/`: instalador/validador de rootfs Kali; no parser WIM/Windows.
- `shell/`: terminal/launcher de sesiones Linux, no shell NT.
- `driver/`: bridges Android de display/audio/input/GPU; no drivers Windows.
- `scripts/`: build, empaquetado, rootfs y validación.
- `tests/`: pruebas unitarias, integración, rootfs y dispositivos.
- `docs/`: arquitectura, decisiones, hardware y procedimientos.

Los nombres de archivos heredados del árbol de referencia son rutas vacías/placeholder. No deben convertirse en contratos de OpenDeck por coincidencia de nombre.

## Puerta de calidad

1. Formato, lint y análisis estático.
2. Unit tests de state machine, manifiesto, extractor y seguridad de rutas.
3. Build APK arm64-v8a en CI.
4. Test del runtime en Linux ARM64 CI cuando sea posible.
5. Test de instalación/arranque/PTY/apt en dispositivo Android físico.
6. Test de actualización interrumpida, rollback y recuperación.
7. Revisión de permisos, SBOM, firmas y dependencias.
8. Publicar artefactos solo si todas las puertas obligatorias pasan.

Emulador Android no sustituye la validación de GPU, audio, kernel ni política del fabricante. Registrar las pruebas no ejecutadas como NO VERIFICADAS.

## Convención de estados

- `DESIGNED`: contrato y límites documentados.
- `PROTOTYPE`: código experimental, no apto para release.
- `IMPLEMENTED`: código integrado y build correcto.
- `TESTED_DEVICE`: probado en modelo/OS concretos con evidencia.
- `BLOCKED`: dependencia o capacidad ausente.
- `NOT_SUPPORTED`: explícitamente fuera de alcance.

No marcar una función como terminada por tener directorio, README o stub.
