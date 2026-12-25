# Changelog

All notable changes to this project are documented here.
Format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/); versioning follows SemVer.

## [Unreleased]

### Added
- Kotlin Android application foundation (`org.depot.android`) with Gradle Kotlin DSL, Material 3 Compose screens (Installed, Browse, Updates, Sources, Settings), and `PackageManager`/`PackageInstaller` integration.
- Frontend-specific Rust bridge crate skeleton (`rust/depot-jni`).
- Packaging notes for `depot.apk` vs `depot.dpk` and ABI constraints (`arm64-v8a`, `x86_64`).
- `rust-bridge` CI job and Android XML validation.

### Changed
- Licensing reconciled to `GPL-3.0-or-later` for code and `CC BY-SA 4.0` for documentation (removed provisional dual-license files `LICENSE-APACHE` and `LICENSE-MIT`).
- `README.md`, `ARCHITECTURE.md`, `PROJECT.md`, `AGENTS.md`, and `ROADMAP.md` updated to reflect `depot` as the Android application repository.
