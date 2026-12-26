# Android Release Candidate (RC) Build

`.github/workflows/android-rc.yml` is a **manual (`workflow_dispatch`),
non-publishing** workflow that builds a signed `depot.apk` release candidate
with embedded `libdepot` (`arm64-v8a` and `x86_64`), signs `SHA256SUMS` with
Sigstore `cosign` keyless OIDC, and uploads `app-apk-release.apk`,
`SHA256SUMS`, `SHA256SUMS.sig`, and `SHA256SUMS.pem` as the `depot-apk-rc`
workflow artifact. It does not create git tags, GitHub Releases, or publish
packages.

Ordinary PR and debug CI (`.github/workflows/ci.yml`) is unchanged and does
not require signing secrets.

## Creating an Android release keystore safely

Generate a dedicated release keystore offline (never commit it to git) and back
it up encrypted:

```sh
keytool -genkeypair \
  -v \
  -keystore depot-release.keystore \
  -alias depot-release \
  -keyalg RSA \
  -keysize 4096 \
  -validity 10000
```

Base64-encode the keystore without line wraps when uploading to GitHub Secrets:

```sh
base64 < depot-release.keystore | tr -d '\n'
```

## Required GitHub Actions secrets

Configure all four secrets in repository or GitHub Environment settings before
running `android-rc.yml`:

| Secret | Description |
|---|---|
| `ANDROID_KEYSTORE_BASE64` | Base64-encoded Android release keystore file |
| `ANDROID_KEYSTORE_PASSWORD` | Password for the keystore |
| `ANDROID_KEY_ALIAS` | Signing key alias inside the keystore |
| `ANDROID_KEY_PASSWORD` | Password for the signing key |

If any secret is missing or whitespace-only, the workflow fails immediately
before checkout/building so an unsigned or debug-signed APK cannot be mistaken
for a signed release candidate.

## Triggering a build

1. Open **Actions → android-rc** in GitHub.
2. Select **Run workflow** and choose the target branch.
3. Download the `depot-apk-rc` workflow artifact once complete.

## Verifying the downloaded artifact

Verify the detached keyless OIDC signature on `SHA256SUMS`:

```sh
cosign verify-blob \
  --certificate SHA256SUMS.pem \
  --signature SHA256SUMS.sig \
  --certificate-identity-regexp "^https://github.com/entropiee12/depot/" \
  --certificate-oidc-issuer "https://token.actions.githubusercontent.com" \
  SHA256SUMS
```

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
