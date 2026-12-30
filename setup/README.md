# setup/ — no portado por diseño

La referencia PocketNT traía el parser de imágenes Windows (WIM/ISO/LZX/LZMS)
aquí. OpenDeck instala artefactos Kali oficiales: el "setup" real es el
instalador de la app (`InstallCoordinator`, `KaliTorrentDownloader`,
`SquashFsExtractor`, `RootfsValidator`, `AtomicRootfsActivator` en
`app/src/main/java`). No se usa ni se portará un parser WIM.
