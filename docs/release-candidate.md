# Android Release Candidate (RC) Build

`.github/workflows/android-rc.yml` is a **manual (`workflow_dispatch`),
non-publishing** workflow that builds a signed `depot.apk` release candidate
with embedded `libdepot` (`arm64-v8a` and `x86_64`) and uploads only the APK
and its `SHA256SUMS` as workflow artifacts. It does not create git tags,
GitHub Releases, or publish packages.

Ordinary PR and debug CI (`.github/workflows/ci.yml`) is unchanged and does
not require signing secrets.

## Required GitHub Actions secrets

Configure all four secrets in repository or GitHub Environment settings before
running `android-rc.yml`:

| Secret | Description |
|---|---|
| `ANDROID_KEYSTORE_BASE64` | Base64-encoded Android release keystore file |
| `ANDROID_KEYSTORE_PASSWORD` | Password for the keystore |
| `ANDROID_KEY_ALIAS` | Signing key alias inside the keystore |
| `ANDROID_KEY_PASSWORD` | Password for the signing key |

If any secret is missing or empty, the workflow fails immediately before
building so an unsigned or debug-signed APK cannot be mistaken for a signed
release candidate.

Never commit keystores, passwords, or private keys to the repository.

## Triggering a build

1. Open **Actions → android-rc** in GitHub.
2. Select **Run workflow** and choose the target branch.
3. Download the `depot-apk-rc` workflow artifact once complete.

## Verifying the downloaded artifact

Verify the SHA-256 checksum against the exact uploaded APK filename:

```sh
sha256sum -c SHA256SUMS
# or on macOS:
shasum -a 256 -c SHA256SUMS
```

Verify the APK signature and certificate fingerprint with Android `apksigner`:

```sh
apksigner verify --print-certs --verbose app-apk-release.apk
```
