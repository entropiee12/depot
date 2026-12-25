# Project: Depot

## Purpose
Main Kotlin Android application (`org.depot.android`) and frontend-specific Rust
bridge (`rust/depot-jni`) for the Depot package manager.

## Scope
In scope: Android UI, `PackageManager`/`PackageInstaller` integration,
frontend-specific JNI bridge, packaging notes for `depot.apk` and `depot.dpk`.

Out of scope: core engine (`libdepot`), shared format library (`depot-format`),
CLI (`depot-cli`), SDK (`depot-sdk`), and authoritative specs (`depot-spec`).

## License
Code: `GPL-3.0-or-later`. Documentation: `CC BY-SA 4.0`.
