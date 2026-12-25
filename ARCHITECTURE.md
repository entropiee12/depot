# Architecture

`depot` is the main Android application in the Depot ecosystem. It pairs a
Kotlin/Jetpack Compose UI (`app/`) with a frontend-specific Rust bridge crate
(`rust/depot-jni/`) that exposes `libdepot` over JNI.

```text
  depot (Android app, GPL-3.0-or-later)
    ├── app/ (Kotlin, Material 3 Compose, PackageManager / PackageInstaller)
    └── rust/depot-jni/ (JNI/FFI bridge)
          └── libdepot (GPL-3.0-or-later)
                └── depot-format (Apache-2.0)

  depot-cli (GPL-3.0-or-later) ──► libdepot ──► depot-format
  depot-sdk (Apache-2.0)       ────────────────► depot-format
```

## Application layers

- **UI (`org.depot.android.ui`)**: Material 3 screens for Installed, Browse,
  Updates, Sources, and Settings backed by `StateFlow` ViewModels.
- **Android integration (`org.depot.android.android.apk`)**: ordinary APK
  discovery via `PackageManager` and installation via `PackageInstaller`
  sessions with `REQUEST_INSTALL_PACKAGES` and user confirmation handling. No
  root, privilege escalation, or security-control bypasses are used.
- **Native bridge (`org.depot.android.data.bridge` + `rust/depot-jni`)**:
  clean JNI/FFI boundary to `libdepot`. When the native library is not bundled
  (e.g., JVM unit tests or UI-only builds), `DepotBridge` reports an
  unavailable status rather than crashing.

## Boundaries

- Shared `.dpk` archive/manifest logic lives in `depot-format`, not here.
- Core repository, verification, resolver, database, and transaction logic live
  in `libdepot`, not here.
- Authoritative format and protocol specifications live in `depot-spec`.
- Supported ABIs are `arm64-v8a` and `x86_64`.
- Depot must remain fully usable without Anna.
