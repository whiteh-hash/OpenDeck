# Roadmap

Estado real del proyecto; cada fase solo se declara DONE cuando cumple el
criterio de `architecture.md` §12 (código + prueba automatizada + build
reproducible).

## Fases

### 1. Instalación y base — DONE (0.1.0)
- Torrent oficial verificado, extracción SquashFS, activación atómica,
  journal de recuperación, instalador del motor PRoot anclado.

### 2. Terminal — DONE (0.1.0)
- PTY nativo C++ con entorno host, `RuntimeService` foreground, terminal en
  la app con reanudación tras reinicio del proceso.

### 3. Escritorio gráfico — DONE (0.1.0)
- X + tigervnc + openbox en el guest (script `desktop.sh`), cliente VNC/RFB
  propio (Raw/CopyRect/DesktopSize), teclado, ratón táctil, clipboard
  bidireccional, resize.

### 4. Puentes de dispositivo — PARCIAL
- Audio: DONE para reproducción (pulseaudio monitor → AudioTrack).
- Captura de micrófono (AudioRecord → guest): pendiente.
- GPU nativa (EGL/Vulkan al rootfs en vez de VNC): tras spike §11.

## Siguientes hitos candidatos
1. Captura de audio y visión general de latencia del puente.
2. Emulación VT completa en la terminal (hoy es texto plano sanitizado).
3. Spike GUI nativa (EGL/Vulkan + compositor) — decisión §11 abierta.
4. Backend no-PRoot (namespaces) tras matriz de capacidades.
5. Encodings VNC adicionales (ZLIB/Tight) para ancho de banda reducido.

## Fuera de alcance explícito
- Portar drivers Windows de la referencia (ver `subsystem-map.md`).
- Prometer aislamiento tipo VM con PRoot.
