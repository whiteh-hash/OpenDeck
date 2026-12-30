# shell/ — sustituido por scripts guest

En PocketNT este árbol era el shell/escritorio Windows. En OpenDeck el
"shell" del guest son scripts bash instalados y bind-montados en `/opendeck`
(desktop.sh, audio.sh, profiles.sh, firstboot.sh) — el contenido real vive
como código en `app/src/main/java/com/opendeck/app/ShellLibrary.java` y la
UI Android es la propia app.
