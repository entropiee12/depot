# First-Install End-to-End Verification

`scripts/e2e/build-test-repo.sh` generates a disposable, throwaway-signed test
APK (`org.depot.sample` v1.0.0) and signs it alongside `index.json` into a TUF
1.0 repository using `depot-sdk`. Throwaway keys are created in a temporary
directory and deleted on exit; nothing is committed to git.

## What `FirstInstallE2EInstrumentedTest` verifies

On the API 34 `x86_64` KVM emulator in `.github/workflows/ci.yml`:

1. **Tampered metadata fails closed**: `DepotBridge.fetchRepoIndexJson` rejects
   a modified `targets.json` with a clear error.
2. **Unavailable repository fails cleanly**: missing `file://` path fails
   without fake success.
3. **Valid repo recovery & search**: valid TUF 1.0 repo syncs via `tough` 0.24,
   parses `index.json` into `PackageSummary` (`org.depot.sample`, `1.0.0`,
   `utilities`, `demo`, `sample`), and filters cleanly.
4. **Cancelled install recovery**: `PackageInstaller.STATUS_FAILURE_ABORTED`
   transitions to `InstallFlowState.Cancelled` (never stuck, retryable).
5. **Verified download & `PackageInstaller` handoff**: downloads the verified
   APK into `cacheDir/verified-apks/`, wraps it with `FileProvider`, opens an
   ordinary `PackageInstaller` session, and attempts UIAutomator confirmation
   on the system installer prompt without root or privilege escalation.

## Running locally (requires Android SDK + NDK + Rust + emulator)

```sh
./scripts/e2e/build-test-repo.sh /tmp/depot-e2e
adb push /tmp/depot-e2e /data/local/tmp/depot-e2e
./gradlew --no-daemon connectedApkDebugAndroidTest
```
