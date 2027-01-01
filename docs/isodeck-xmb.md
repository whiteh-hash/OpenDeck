# ISODECK-XMB vigilado desde OpenDeck

Estado: **copia fijada y vigilada — compilación NO verificada** (ver abajo).

## Qué se copió

| Campo | Valor |
|---|---|
| Repositorio upstream | https://github.com/whiteh-hash/ISODECK-XMB |
| Copia local | `external/ISODECK-XMB/` (submódulo de Git, no código vendorizado) |
| Rama vigilada | `main` |
| Commit fijado al copiar (2027-01-01) | `0171b48c14197de73671c8de65d75662a93d170b` |
| Último mensaje upstream al copiar | `Fix Android SDK setup without obsolete tools package` |
| Descripción upstream | «ISODECK XMB» (`com.vertil.isodeck`, Android/Kotlin + C++/CMake) |

El submódulo no forma parte del build de OpenDeck: no está incluido en
`settings.gradle` y ningún job de OpenDeck compila código de ISODECK-XMB.
Es una copia de referencia fijada a un commit exacto, para poder revisarla
y actualizarla de forma deliberada.

## Licencia: sin licencia detectada

Al copiarlo, GitHub no reportaba licencia para `whiteh-hash/ISODECK-XMB` y el
árbol no contiene un archivo `LICENSE`. Sin una licencia expresa, el código
se considera **todos los derechos reservados por defecto**: esta copia sirve
para referencia y vigilancia, pero **no debe copiarse código de ISODECK-XMB
a OpenDeck** sin permiso expreso del autor.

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

## Estado de compilación al copiar — NO verificado

Siguiendo la convención de estados de `docs/development.md`:
**`BLOCKED` / NO VERIFICADO**. No se afirma que ISODECK-XMB compile.

- **Entorno local del sandbox:** no hay JDK ni Android SDK instalados
  (`java: command not found`), por lo que no se ejecutó Gradle sobre la copia.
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

Cuando el CI upstream vuelva a verde, actualizar esta sección con la
evidencia (run, fecha y artefacto) antes de marcar nada como implementado.
