# OpenDeck

**OpenDeck is an independent Android project for running a Kali Linux ARM64 userland on Android.** It is not a Windows compatibility layer, a virtual machine, or a Linux kernel replacement.

## Technical direction

- Android remains the host OS and supplies the Linux kernel, process isolation by app UID, device APIs, graphics, audio and network connectivity.
- Kali supplies the ARM64 userland and packages.
- The first runtime backend is planned around PRoot for unrooted devices. PRoot is not a kernel or a VM, and its performance and compatibility limits are explicit.
- Rootfs installation is designed to be signed, hash-verified, staged, validated and recoverable.
- Terminal and session lifecycle are the first product milestones. Graphical desktop, GPU, audio and advanced device access are separate capabilities and remain experimental until tested on real hardware.

## Architecture and engineering documents

- [Architecture](docs/architecture.md)
- [Rootfs installation and recovery](docs/install.md)
- [End-to-end system flows: install, loading, boot, services and shutdown](docs/system-flows.md)
- [Subsystem mapping and independent redesign](docs/subsystem-map.md)
- [Hardware compatibility and test matrix](docs/hardware.md)
- [Build, development and verification process](docs/development.md)
- [ISODECK-XMB copy watched from OpenDeck](docs/isodeck-xmb.md)

## External watched repository: ISODECK-XMB

A pinned copy of [whiteh-hash/ISODECK-XMB](https://github.com/whiteh-hash/ISODECK-XMB) lives at `external/ISODECK-XMB/` as a Git submodule on its `main` branch (pinned at `0171b48` when copied on 2027-01-01) and is **compiled from inside this repository**: `./scripts/build-isodeck-xmb.sh` and the `build-isodeck-xmb.yml` workflow build that pinned copy as its own separate Gradle project (not merged into the OpenDeck APK). Having no detected licence, its code must not be copied into OpenDeck itself. `./scripts/watch-isodeck-xmb.sh` reports upstream drift, and a scheduled workflow opens a tracking issue when upstream moves. See [docs/isodeck-xmb.md](docs/isodeck-xmb.md).

## Repository status

The current repository is a **structural scaffold**, not a working application. Its path layout was informed by a structural study of PocketNT, but OpenDeck is independently designed and implemented. The earlier tree replication reused a placeholder blob across many paths; those paths do not contain PocketNT source code and must not be mistaken for working modules.

The architecture documents are design specifications. No APK, runtime backend, Kali rootfs installer, GUI bridge, GPU bridge or device compatibility claim is considered implemented until code is present, CI passes and device evidence is recorded.

## Project boundaries

- Target: Kali Linux ARM64 userland on Android ARM64.
- Not in scope: PocketNT's Windows/NT kernel, Windows loader, Windows drivers, Windows userland or Windows application compatibility.
- No claim of root access from inside PRoot.
- No claim of raw networking, monitor mode, packet injection, GPU acceleration, Wayland integration or audio support without capability detection and device testing.
- No silent access to shared phone storage; user-granted Storage Access Framework access only.

## Verification policy

Every feature must be labelled as designed, prototype, implemented, tested on a named device, blocked or unsupported. A directory, placeholder, diagram or design document is not evidence of implementation.
