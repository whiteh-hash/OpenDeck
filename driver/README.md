# driver/ — no portado por diseño

Los drivers de la referencia PocketNT (WASAPI/wave, UMD/D3D, Vulkan ICD, SxS,
GL/OpenGL ES, tracker de UI) son subsistemas del modelo Windows. OpenDeck
ejecuta un userland **Linux**: según `docs/subsystem-map.md`, sus equivalentes
correctos ya existen a nivel de app Android:

| Referencia PocketNT | Equivalente OpenDeck | Dónde vive |
|---|---|---|
| `driver/audio/` (WASAPI) | puente de audio AudioTrack/AudioRecord | `AudioBridgeServer` + `DesktopActivity` |
| `driver/vulkan|gpu|gl/` | puente gráfico (visor VNC/RFB) | `VncClient` + `VncView` |
| `driver/ui/` | entrada táctil/teclado al guest | `VncView` + `DesktopActivity` |
| `driver/sxs/`, `umd/` | sin equivalente (registro/COM Windows) | — |

Los archivos placeholder espejados se retiraron (git history los conserva).
Un futuro bridge gráfico nativo (EGL/Vulkan directo al rootfs) arrancaría
aquí, tras el spike GUI de `docs/architecture.md` §11.
