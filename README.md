# Depot

Depot is a general-purpose package manager for Android, inspired by Sileo's
package management experience and F-Droid's application distribution ecosystem.
It works on ordinary, unrooted Android devices using supported platform APIs.

This repository contains the Kotlin Android application (`org.depot.android`)
and its frontend-specific Rust bridge crate (`rust/depot-jni`).

## Repositories

| Repository | Role | License |
|---|---|---|
| [depot](https://github.com/entropiee12/depot) | Android application and JNI bridge | GPL-3.0-or-later |
| [libdepot](https://github.com/entropiee12/libdepot) | Core package-management engine | GPL-3.0-or-later |
| [depot-cli](https://github.com/entropiee12/depot-cli) | Command-line frontend | GPL-3.0-or-later |
| [depot-sdk](https://github.com/entropiee12/depot-sdk) | Package and repository authoring tools | Apache-2.0 |
| [depot-format](https://github.com/entropiee12/depot-format) | Shared `.dpk` format library | Apache-2.0 |
| [depot-spec](https://github.com/entropiee12/depot-spec) | Public specifications | CC BY-SA 4.0 |

## Distribution model

- `depot.apk` — self-contained Android package that bundles `libdepot` and
  `libdepot_jni.so` for supported ABIs (`arm64-v8a`, `x86_64`).
- `depot.dpk` — Depot package that declares `libdepot` as a versioned runtime
  dependency rather than bundling it.

See [packaging/README.md](packaging/README.md) for details.

## Building

### Rust bridge (`rust/depot-jni`)

```sh
cd rust/depot-jni
cargo fmt --all -- --check
cargo clippy --all-targets -- -D warnings
cargo test
```

Building native Android shared libraries requires the Rust Android targets
(`aarch64-linux-android`, `x86_64-linux-android`) and the Android NDK.

### Android app (`app/`)

Building the Android APK requires JDK 17, Gradle (or a generated Gradle
wrapper), and the Android SDK (API 35).

```sh
gradle assembleDebug
gradle testDebugUnitTest
```

## Documentation

- [ARCHITECTURE.md](ARCHITECTURE.md) — application and ecosystem boundaries
- [packaging/README.md](packaging/README.md) — `depot.apk` vs `depot.dpk` and ABI constraints
- [docs/release-candidate.md](docs/release-candidate.md) — manual signed RC build and verification
- [ROADMAP.md](ROADMAP.md) — current implementation status

## License

Code in this repository is licensed under the
[GNU General Public License v3.0 or later](LICENSE) (`GPL-3.0-or-later`).
Documentation is licensed under
[CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/).
