# OpenDeck

**OpenDeck is an independent project.** It is being developed as a native Android application and runtime for bringing a Kali Linux ARM64 environment to Android devices.

## Project direction

OpenDeck owns its architecture, implementation, roadmap, branding, and engineering decisions. Its goal is to provide a carefully integrated Linux environment on Android, including lifecycle and session management, root filesystem installation and maintenance, terminal access, and (where supported and validated) graphical, audio, input, and device integration.

The implementation must target Linux and Kali Linux ARM64. It must not import PocketNT's Windows/NT execution model, kernel, drivers, loader, or userland.

## Repository organization

The repository currently contains an initial architecture scaffold. Its directory layout was informed by a structural study of PocketNT, but OpenDeck is not a fork, port, derivative implementation, or rebranded version of PocketNT. The scaffold is an organizational starting point only; all OpenDeck code and subsystem designs are to be developed for this project's own requirements.

## Engineering principles

- **Independent implementation:** OpenDeck code, interfaces, and architecture are designed for OpenDeck.
- **Linux-first:** target Kali Linux ARM64 and Android integration; do not assume Windows compatibility layers.
- **Evidence-based support:** hardware, graphics acceleration, audio, networking, isolation, and performance claims require testing on supported devices.
- **Explicit limitations:** distinguish implemented features from prototypes, placeholders, and planned work.
- **Security and maintainability:** treat rootfs lifecycle, permissions, updates, process management, and data boundaries as core engineering concerns.

## Project status

This repository is at the initial structure/scaffolding stage. The presence of a directory or placeholder does not mean its subsystem is implemented or functional. Feature status must be established by source code, tests, and reproducible device validation.

