# Packaging and Distribution

Depot supports two distribution forms for the Android frontend:

| Artifact | Bundles `libdepot` | Dependency declaration | Primary use |
|---|---|---|---|
| `depot.apk` | Yes (per ABI) | Self-contained | Ordinary Android installation via `PackageInstaller` |
| `depot.dpk` | No | Runtime dependency on `libdepot` | Installation inside a Depot-managed environment |

## Supported ABIs

- `arm64-v8a` (`aarch64-linux-android` / `.dpk` architecture `arm64`)
- `x86_64` (`x86_64-linux-android` / `.dpk` architecture `x86_64`)

## `depot.dpk` manifest expectations

When packaged as `depot.dpk`, `depot.toml` MUST declare a versioned runtime
dependency on `libdepot` with an explicit ABI constraint rather than bundling
`libdepot` inside the `.dpk` archive.

```toml
[package]
id = "org.depot.android"
name = "Depot"
version = "0.1.0-alpha.1"
category = "system"
tags = ["package-manager", "android"]
architectures = ["arm64", "x86_64"]

[dependencies]
libdepot = { version = ">=0.1.0, <0.2.0", optional = false }
```

## Android sandbox considerations

Android application sandboxes isolate app-private data directories, SELinux
contexts, and dynamic linker namespaces. A separately installed `libdepot.dpk`
native shared library is not automatically `dlopen`-able across unrelated app
sandboxes on ordinary unrooted Android devices.

- For `depot.apk`, `libdepot` and `libdepot_jni.so` are packaged inside the
  APK's native library directories (`lib/arm64-v8a/`, `lib/x86_64/`).
- For `depot.dpk`, cross-package runtime loading requires either a supported
  service/IPC boundary or environment-provided library placement.
