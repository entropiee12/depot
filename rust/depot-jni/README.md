# `depot-jni`

Frontend-specific Rust JNI/FFI bridge crate for the Depot Android application
(`org.depot.android`).

## Dependency & merge order

`depot-jni` is designed to depend on [`libdepot`](https://github.com/entropiee12/libdepot)
(`GPL-3.0-or-later`), which in turn depends on
[`depot-format`](https://github.com/entropiee12/depot-format) (`Apache-2.0`).

Expected merge order:
1. `depot-format`
2. `libdepot`
3. `depot` (wire `libdepot` via the `libdepot-engine` feature and `jni` via `jni-bindings`)

## Distribution

- `depot.apk` bundles `libdepot` and `libdepot_jni.so` for `arm64-v8a` and `x86_64`.
- `depot.dpk` declares `libdepot` as a versioned runtime dependency rather than bundling it.

## Verification

```sh
cargo fmt --all -- --check
cargo clippy --all-targets -- -D warnings
cargo test
```
