# tests/ — sustituido por la suite real

La referencia tenía `tests/guest` (compatibilidad de programas Windows) y
`tests/apps`. Los tests reales de OpenDeck (34: contrato, seguridad de
extracción, E2E del instalador con ISO real, protocolo VNC, puente de audio)
viven en `app/src/test/java/com/opendeck/app/` y se ejecutan con
`scripts/test_app.sh`.
