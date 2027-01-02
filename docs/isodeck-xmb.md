# ISODECK-XMB vigilado desde OpenDeck

Estado: **copia fijada y vigilada, compilación y tests VERIFICADOS dentro
de este repositorio** (run verde completo en GitHub Actions, ver
«Estado de compilación»).

## Qué se copió

| Campo | Valor |
|---|---|
| Repositorio upstream | https://github.com/whiteh-hash/ISODECK-XMB |
| Copia local | `external/ISODECK-XMB/` (submódulo de Git, no código vendorizado) |
| Rama vigilada | `main` |
| Commit fijado al copiar (2027-01-01) | `0171b48c14197de73671c8de65d75662a93d170b` |
| Último mensaje upstream al copiar | `Fix Android SDK setup without obsolete tools package` |
| Descripción upstream | «ISODECK XMB» (`com.vertil.isodeck`, Android/Kotlin + C++/CMake) |

El submódulo no se mezcla con el APK de OpenDeck (no está incluido en el
`settings.gradle` de OpenDeck; son dos builds Gradle separados), pero su
**compilación sí ocurre dentro de este repositorio**: el workflow
`.github/workflows/build-isodeck-xmb.yml` y el script
`scripts/build-isodeck-xmb.sh` compilan la copia tal cual está fijada,
con la misma ruta en local y en CI. Es una copia fijada a un commit
exacto, para resolverla, vigilarla y compilarla de forma deliberada.

## Licencia: sin licencia detectada

Al copiarlo, GitHub no reportaba licencia para `whiteh-hash/ISODECK-XMB` y el
árbol no contiene un archivo `LICENSE`. Sin una licencia expresa, el código
se considera **todos los derechos reservados por defecto**: esta copia sirve
para referencia y vigilancia, pero **no debe copiarse código de ISODECK-XMB
a OpenDeck** sin permiso expreso del autor.

## Compilación dentro de este repositorio

La copia se compila desde OpenDeck, no solo en su repo de origen:

```bash
# En un checkout de OpenDeck con submodule inicializado.
# Tests unitarios + APK Release de la copia fijada (ver requirements abajo):
./scripts/build-isodeck-xmb.sh

# APK Debug en vez de Release, o instalando el SDK 37 antes:
./scripts/build-isodeck-xmb.sh --debug
./scripts/build-isodeck-xmb.sh --install-sdk
```

- **Requisitos:** JDK 21 (compila con 17+, pero los tests Robolectric
  SDK 36 de la copia exigen 21) y Android SDK (`platforms;android-37.0`,
  `build-tools;37.0.0`). Si faltan, el script sale con `BLOCKED` y código 1
  en vez de fingir éxito.
- **Firma:** sin keystore propio, el script genera una **firma efímera de
  CI** en un directorio temporal (se borra al terminar). El APK sirve para
  verificar que la copia compila; no es distribuible como identidad
  estable. Con `KEYSTORE_PATH`/`STORE_PASSWORD`/`KEY_PASSWORD` definidos,
  se usa esa firma.
- **Parches locales:** las correcciones aún no presentes en el pin fijado
  viven en `patches/isodeck-xmb/*.patch` (versionadas en este repo) y el
  script las aplica sobre el checkout del submódulo al compilar, de forma
  idempotente. Si upstream las integra, el parche se retira al bumpear el
  pin (el script falla avisando si un parche deja de aplicar limpio).
  Parche actual: `0001-imported-iso-appears-in-library.patch` (ver abajo).
- **Nativo:** se compila con `enableNativeBuild=false` (sin el motor QEMU
  embebido, igual que el fallback del workflow upstream), así que no
  requiere NDK ni la compilación cruzada de QEMU. **Consecuencia:** este
  APK importa, lista e inspecciona ISOs, pero al *arrancar* un contenedor
  muestra la pantalla «motor no embebido» en vez de ejecutar la VM: para
  arrancar Kali hace falta además el job de compilación cruzada de QEMU
  (NDK r28) y compilar con `enableNativeBuild=true`.
- **CI en este repo:** `.github/workflows/build-isodeck-xmb.yml` corre al
  cambiar el pin (`external/ISODECK-XMB`), `.gitmodules` o la tubería de
  compilación, en PRs que tocan eso, semanalmente y con dispatch manual.
  Sube el APK como artefacto `ISODECK-XMB-inrepo-<sha>` (14 días).

## Cómo mantenerlo vigilado

Hay tres niveles, de local a automático:

1. **Script local** — compara el commit fijado con `main` en upstream:

   ```bash
   # Solo comparar (no mueve el checkout; exit 3 si hay novedades)
   ./scripts/watch-isodeck-xmb.sh

   # Salida máquina (CI): exit 0 = al día, 3 = hay commits nuevos, 1 = error
   ./scripts/watch-isodeck-xmb.sh --json

   # Fijar la copia al HEAD actual de upstream (no hace commit)
   ./scripts/watch-isodeck-xmb.sh --update
   git add external/ISODECK-XMB
   git commit -m "chore(external): bump ISODECK-XMB"
   ```

2. **GitHub Actions en OpenDeck** — `.github/workflows/watch-isodeck-xmb.yml`
   corre a diario (`cron 17 6 * * *`, solo desde la rama por defecto) y
   manualmente con `workflow_dispatch`. Si upstream avanza, abre o comenta
   un único issue «ISODECK-XMB: upstream update available» con los commits
   nuevos. Nunca actualiza el submódulo sin revisión humana.

3. **Suscripción Watch de GitHub** — la API rechazó activar la suscripción
   de watch con el token de integración disponible en el sandbox
   (`403 Resource not accessible by integration`), así que la vigilancia
   efectiva es la del punto 2, no una suscripción personal.

Inicializar o clonar la copia en un checkout nuevo:

```bash
git submodule update --init -- external/ISODECK-XMB
```

## Estado de compilación — verificada en CI dentro de este repo

Siguiendo la convención de estados de `docs/development.md`: compilación
del APK y tests unitarios upstream **`IMPLEMENTED` con evidencia de CI**
(run verde enlazado abajo, con artefacto). Cronología de runs y
correcciones:

- **Entorno local del sandbox:** no hay JDK ni Android SDK instalados
  (`java: command not found`, sin `JAVA_HOME`), por lo que
  `./scripts/build-isodeck-xmb.sh` sale con `BLOCKED` en este entorno y
  Gradle no llega a ejecutarse.
- **Compilación en CI dentro de OpenDeck:** la verifica el workflow
  `build-isodeck-xmb.yml` de este repositorio (disparos en la sección
  anterior). Su resultado —verde o rojo, con run y fecha— es la evidencia
  que debe quedar en esta sección; un directorio o un workflow presente
  no cuentan como compilación exitosa.
  - Run [`53215634409`](https://github.com/whiteh-hash/OpenDeck/actions/runs/53215634409)
    (2027-01-01, push `371ee8f`): **failure** en «Compile ISODECK-XMB inside
    this repository». Las annotations de GitHub muestran la causa previa:
    `sdkmanager no instaló android-37` — la instalación en bloque de
    paquetes falló entera (mismo síntoma que en upstream). Corrección
    aplicada en el workflow: instalación paquete a paquete (estable →
    canary), listado de paquetes 37 disponibles como warnings, y volcado
    del error de Gradle a annotations para poder corregirlo sin depender
    de descargar el log completo.
  - Run [`53216045868`](https://github.com/whiteh-hash/OpenDeck/actions/runs/53216045868)
    (2027-01-01, push `2405414`): **failure**, ya con el error de Gradle
    visible en annotations. Dos hallazgos: (1) el paquete
    `platforms;android-37` **no existe** — en canary están
    `platforms;android-37.0`/`37.1`/`37.2`, y el `compileSdk`
    `release(37){minorApiLevel=0}` de la copia se satisface con
    `android-37.0`; (2) Maven Central devolvió **429** descargando
    `org.robolectric:nativeruntime-dist-compat:1.0.18`. Corrección: instalar
    `platforms;android-37.0` y reintentar la compilación hasta 3 veces en
    el workflow (la caché de Gradle conserva lo descargado).
  - Run [`53216296915`](https://github.com/whiteh-hash/OpenDeck/actions/runs/53216296915)
    (2027-01-01, push `3ed6380`): **failure**, pero más avanzada — sin 429 y
    con `android-37.0` instalado, el código de la copia **sí compiló**
    (`compileDebugUnitTestKotlin` OK); lo que falló fue el runtime del test
    Robolectric upstream: `ExampleRobolectricTest > classMethod FAILED` con
    `java.lang.UnsupportedOperationException at DefaultSdkProvider.java:170`
    en `:app:testDebugUnitTest`. Es un problema de compatibilidad del test
    fijado (Robolectric frente a SDK 37), no de la compilación del APK.
    Corrección en el workflow: el paso bloqueante compila el APK
    (`--skip-tests`, con reintentos) y los tests upstream corren después
    como paso informativo no bloqueante, volcando el fallo completo del
    JUnit XML a annotations. Arreglarlo de raíz corresponde a upstream
    (versión/configuración de Robolectric en la copia fijada).
  - Run [`53217064428`](https://github.com/whiteh-hash/OpenDeck/actions/runs/53217064428)
    (2027-01-01, push `705071d`): **failure** ya en el paso bloqueante de
    compilación del APK, pero muy avanzada: en el último intento constan
    como `UP-TO-DATE` `compileReleaseKotlin`, `processReleaseResources`,
    `dexBuilderRelease` y `mergeDexRelease` — el código y los recursos
    compilan y dexan; el fallo está en la fase final del empaquetado
    (lintVital/package/sign). El extracto por annotations salió truncado,
    así que el workflow ahora vuelca el bloque completo
    `What went wrong` en una annotation multilínea y en el issue
    «ISODECK-XMB in-repo build: failure diagnostics» de este repo.
  - Run [`53217910780`](https://github.com/whiteh-hash/OpenDeck/actions/runs/53217910780)
    (2027-01-01, push `920e897`): **failure del paso, éxito de Gradle** —
    el issue de diagnóstico (`#4`) guarda el log con
    `BUILD SUCCESSFUL`, `lintVitalRelease`/`packageRelease`/`assembleRelease`
    ejecutados y `OK: APK compilado`. La causa era un bug de
    `scripts/build-isodeck-xmb.sh` de este repo: con `set -e`, el trap
    `cleanup` terminaba con estado 1 (test falso) y el script salía con 1
    pese al éxito. Corregido protegiendo la limpieza (`|| true` + `return 0`).
  - Run [`53218725378`](https://github.com/whiteh-hash/OpenDeck/actions/runs/53218725378)
    (2027-01-01, push `74263da`): **SUCCESS** — `Compile ISODECK-XMB inside
    this repository`, verificación de firma con `apksigner` y subida del
    artefacto `ISODECK-XMB-inrepo-74263da…` (16 639 406 bytes) en verde.
    **La copia fijada compila y firma dentro de OpenDeck.** El paso de
    tests (informativo en ese run) volcaba la causa raíz completa del
    fallo Robolectric: `Android SDK 36 requires Java 21 (have Java 17)`
    en `DefaultSdkProvider.verifySupportedSdk` — la copia pinea
    Robolectric a SDK 36 y ese sandbox exige JDK 21. Corrección aplicada
    en el workflow: JDK 21 y tests de nuevo como gate bloqueante.
  - Run [`53219356068`](https://github.com/whiteh-hash/OpenDeck/actions/runs/53219356068)
    (2027-01-01, push `02e2788`, intento 2 tras `gh run rerun`): **SUCCESS
    completo** — compilación del APK, tests unitarios upstream (incluido
    `ExampleRobolectricTest` con su sandbox SDK 36 sobre JDK 21), verificación
    de firma `apksigner` y artefacto
    `ISODECK-XMB-inrepo-02e27880…` (16 639 412 bytes).
    El intento 1 falló en resolución del plugin
    `foojay-resolver-convention` desde el portal de Gradle (fallo
    transitorio de red/caché al cambiar el JDK); el rerun lo resolvió sin
    cambios. Los reintentos del paso de compilación del workflow cubren
    esta clase de fallos transitorios (429 de Maven Central incluido).
    **La copia fijada compila, pasa sus tests y firma dentro de OpenDeck.**
    La firma es efímera de CI: el artefacto verifica la compilación, no
    es una identidad distribuible.
- **Reporte en dispositivo (2027-01-02): «importé mi ISO Kali Linux y no
  aparece nada»** al probar el APK. Causas en el flujo de importación de la
  copia fijada: (1) cualquier excepción leyendo el flujo SAF (USB/SD/nube)
  se propagaba fuera de `Iso9660Parser.inspectUri` y dejaba el inspector
  atrapado en el spinner «Leyendo cabecera ISO…» sin mostrar nada;
  (2) elegir la ISO solo la dejaba *preparada* en el inspector — sin pulsar
  además «Crear contenedor» no se creaba nada en la biblioteca y nada
  avisaba de ese paso; (3) un fallo al guardar tampoco se comunicaba.
  Corrección como parche local de este repo
  (`patches/isodeck-xmb/0001-imported-iso-appears-in-library.patch`,
  aplicado por `scripts/build-isodeck-xmb.sh`): el parser convierte todo
  fallo de lectura en error visible (y tolera lecturas `0` transitorias de
  proveedores SAF), el ViewModel atrapa cualquier fallo de inspección sin
  quedarse en `isParsing`, **la ISO importada crea su contenedor al momento
  y aparece en Sistemas** (quedando adoptada en edición para ajustar sin
  duplicar), el guardado muestra su error si falla, y el hub vacío gana un
  botón directo «Importar ISO». Pendiente de verificación en CI de este
  repo y de re-prueba en el dispositivo del usuario. Ojo: esto corrige la
  *aparición/importación*; el *arranque* de Kali en la consola sigue
  requiriendo el motor QEMU embebido (ver «Nativo» arriba), y la ISO debe
  ser ARM64 para ejecutarse en este host (una ISO amd64 se lista e
  inspecciona, pero no puede arrancar en QEMU aarch64).
- **CI upstream:** el último run de
  [`Build IsoDeck XMB (Signed Release ARM64)`](https://github.com/whiteh-hash/ISODECK-XMB/actions/runs/53215116799)
  sobre el commit fijado (`0171b48`) terminó en **failure** en el paso
  «Install required Android SDK packages»; los runs anteriores sobre los
  commits previos también fallaron y no hay releases publicados. El log
  detallado del paso fallido no se pudo descargar (`EOF` al obtenerlo), así
  que la causa concreta no está confirmada.
- **Cómo pretende compilar upstream** (según su propio workflow): instala
  `platforms;android-37`, `build-tools;37.0.0` y `cmake;3.22.1`, ejecuta
  `./gradlew :app:testDebugUnitTest` y después `:app:assembleRelease`
  (con `enableNativeBuild=false` si no hay motor QEMU embebido), verificando
  la firma con `apksigner`. Requiere JDK 17 y el Android SDK de esas
  versiones exactas.

Cuando el workflow de este repo (o el CI upstream) vuelva a verde,
actualizar esta sección con la evidencia (run, fecha y artefacto) antes
de marcar nada como implementado.
