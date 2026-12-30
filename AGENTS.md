# OpenDeck

OpenDeck installs and runs Kali Linux 2026.4 ARM64 (Live) on an Android ARM64
device without rooting, using a proot-style runtime.

## Project status

All the app's subsystems are implemented end-to-end:

- installer (verified official torrent, SquashFS extraction, atomic
  activation, recovery journal),
- pinned PRoot engine (ProotArtifacts/ProotInstaller),
- interactive terminal (native PTY through `RuntimeService`),
- graphical desktop (`ShellLibrary` desktop.sh + `VncClient`/`VncView`/
  `DesktopActivity`, with keyboard/mouse/clipboard/resize),
- audio bridge (`AudioBridgeServer` + AudioTrack sink + audio.sh),
- guest tool profiles (`GuestExecutor` + profiles.sh),
- real scripts (build_apk, sign_apk, build_kernel, test_app, make_rootfs,
  check_tree), README/LICENSE/CHANGELOG/SECURITY/CONTRIBUTING,
  ADDITIONAL-TERMS and a static site.

The Windows-driver subsystems of the PocketNT reference (`driver/`, `setup/`,
`shell/`, `tests/guest`, docusaurus site scaffold, kernel NT mirror) are
**not ported by design** (see `docs/subsystem-map.md`): each directory keeps
a README documenting the mapping. `scripts/check_tree.py --strict` passes
with zero placeholder files.

## Build

```bash
scripts/build_apk.sh        # debug APK -> app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:assembleDebug  # equivalent
./gradlew test               # unit tests
```

Requirements: JDK 17+, Android SDK (compileSdk 35, NDK, CMake 3.22.1+),
`arm64-v8a` target device or emulator.

## Test

`./gradlew test` runs the pure-JVM unit tests. The two integration tests
(`InstallCoordinatorE2ETest`, `SquashFsImageIntegrationTest`) additionally
need `mksquashfs` and `xorriso` on PATH (squashfs-tools, xorriso packages).

## Layout

- `app/src/main/java` — installer app: torrent download (`KaliTorrentDownloader`,
  `KaliIso`), ISO/SquashFS extraction, install coordination/recovery, PRoot
  engine install, terminal, VNC desktop, audio bridge, guest executor, tool
  profiles.
- `kernel/runtime` — C++ runtime bridge (proot command builder, process
  supervisor with PTY, JNI bridge); `kernel/tests` host-side C++ tests
  (`ctest`).
- `driver/`, `setup/`, `shell/`, `tests/` — README-only: PocketNT subsystems
  not ported by design.
- `docs/` — architecture, subsystem map, roadmap, install.
- `site/` — static single page.

## Critical knowledge

- **libtorrent4j 2.1.0-38/39 does not apply a torrent file's trackers** when
  adding it via `SessionManager.download()` (upstream issue #304). The
  installer therefore pins the official trackers in `KaliIso.TORRENT_TRACKERS`
  and registers them on the handle after adding the torrent. Keep that
  workaround when upgrading the dependency; remove it only after confirming
  the upstream fix.
- **The default mmap disk backend aborts on Android 15 FUSE-backed storage**
  (upstream issue #317); the downloader forces POSIX disk I/O via
  `SessionParams.setPosixDiskIO()`.
- 2.1.0-39 also carries an OpenSSL `no-threads` refcount race (issue #318)
  that can still crash the native library mid-download; partial pieces are
  preserved on removal, so "retry" resumes where it crashed. Until a fixed
  libtorrent4j release exists, keep the retry-friendly flow.
- All official identities are pinned in `KaliIso.java` (ISO SHA-256, torrent
  SHA-256, exact byte size, tracker URLs). A new Kali release means updating
  that file deliberately; never autodiscover URLs.
- The Kali live ISO is **only distributed via .torrent** (no direct HTTPS from
  cdimage.kali.org/kali.download) — the torrent path is the only official one.
- The PRoot engine pins live in `ProotArtifacts.java` (Termux stable repo,
  aarch64 debs). `ProotInstaller` verifies SHA-256 and extracts only the four
  mapped entries. `PROOT_LOADER`/`LD_LIBRARY_PATH` must be passed as **host**
  environment (before the guest `env -i`): see `ProotInstaller.hostEnvironment`
  and `RuntimeSpec.hostEnvironment`.
- `ProcessSupervisor::spawn_with_pty` requires `grantpt()`/`unlockpt()` before
  the child opens the slave, and the parent must NOT race a `setpgid` against
  the child's `setsid()` (the child then fails setsid with EPERM). On a pty
  master, `EIO` is the end-of-stream signal and is translated to EOF.
- The on-screen terminal is a plain text view with ANSI-escape sanitization
  (`OpenDeckActivity.sanitize`), not a full VT emulator.
