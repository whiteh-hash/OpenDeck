# Kali Dragon Loader — Proyecto Rive CLI (verificado con `rive 1.16.0`)

Proyecto listo y **verificado con 0 errores y 0 advertencias** en `rive 1.16.0`:

- `rive.yaml` — Configuración del proyecto Rive CLI.
- `scene.rml` — Escena nativa Rive Markup Language (`Artboard` `500×500`, dragón estilo Kali convertido a formas/curvas Bézier editables con degradados reales, pivotes centrados en `(250, 250)`, 3 animaciones `LoopSpin` / `OuterRingSpin` / `DragonPulse`, y `StateMachine` `KaliLoaderSM` con auto-reproducción en 3 capas paralelas).
- `kali_dragon_loader.svg` — Copia del vector SVG animado original (opcional, no referenciado por `scene.rml`).

## Generar el archivo `.riv` firmado

El compilador `rive 1.16.0` requiere iniciar sesión con tu cuenta de Rive para firmar y escribir el binario `.riv` en disco (`rive --publish` devuelve `Not logged in` sin sesión). En tu terminal ejecuta:

```bash
rive login
rive kali_dragon_rive --publish
```

Para abrirlo también en el editor visual de Rive:

```bash
rive push kali_dragon_rive
```

*(Verificación local sin sesión: `rive kali_dragon_rive --verify` → `0 errors, 0 warnings`).*
