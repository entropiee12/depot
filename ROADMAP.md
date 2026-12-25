# Depot roadmap

Status legend: planned · in-progress · blocked · done

## Milestone 0 — Engineering foundation — done
- Repository structure, licensing (`GPL-3.0-or-later` / docs `CC BY-SA 4.0`),
  governance, and CI checks.

## Milestone 1 — Specifications (`depot-spec`) — in progress
- DPK format, manifest, repository trust, and distribution specifications.

## Milestone 2 — Format library and engine (`depot-format`, `libdepot`) — in progress
- Shared `.dpk` format library (`depot-format`).
- Repository priorities, TUF verification, PubGrub resolver, SQLite state, and
  transactional filesystem operations (`libdepot`).

## Milestone 3 — CLI and SDK (`depot-cli`, `depot-sdk`) — in progress
- Authoring and repository indexing tools (`depot-sdk`).
- Command-line frontend (`depot-cli`).

## Milestone 4 — Android application foundation (`depot`) — in progress
- Gradle Kotlin DSL project structure and Material 3 Compose UI skeleton.
- Ordinary `PackageManager` / `PackageInstaller` integration.
- `rust/depot-jni` bridge crate skeleton ready for `libdepot` wiring.
- Device/emulator build verification requires Android SDK + NDK + Gradle.

## Milestone 5 — End-to-end integration and hardening — planned
- Full JNI wiring to `libdepot`, TUF/F-Droid repository testing, emulator and
  physical device QA, reproducibility and security review.
