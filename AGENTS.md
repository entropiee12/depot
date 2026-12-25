# AGENTS.md — depot

This repository contains the Kotlin Android application (`app/`), its
frontend-specific Rust bridge crate (`rust/depot-jni/`), and packaging notes
(`packaging/`).

- Keep `README.md`, `ARCHITECTURE.md`, and `ROADMAP.md` concise and accurate.
- Do not duplicate `libdepot` engine logic or `depot-format` archive/manifest
  code in this repository.
- Use only supported Android platform APIs (`PackageManager`,
  `PackageInstaller`). Do not add privilege escalation or security-control
  bypasses.
- No secrets, signing keys, local paths, or machine-specific configuration.
