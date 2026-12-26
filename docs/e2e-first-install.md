# Mobile Lifecycle End-to-End Verification

`scripts/e2e/build-test-repo.sh` generates disposable test APKs
(`org.depot.sample` v1.0.0 `versionCode=1` and v2.0.0 `versionCode=2`) signed
with the **same** throwaway keystore so Android allows a real version upgrade,
then signs them alongside `index.json` into TUF 1.0 repositories (`valid-v1`,
`valid-v2`, and `tampered`) using `depot-sdk`. All throwaway keys are deleted
on exit; nothing is committed to git.

## What `FirstInstallE2EInstrumentedTest` verifies

On the API 34 `x86_64` KVM emulator in `.github/workflows/ci.yml`:

1. **Tampered metadata fails closed**: rejects modified `targets.json`.
2. **Unavailable repository fails cleanly**: missing `file://` path fails
   without fake success.
3. **Valid v1 repo recovery & search**: syncs `valid-v1` via `tough` 0.24,
   parses `index.json` with `org.json`, and filters by query/category/tag.
4. **Cancelled install recovery**: `PackageInstaller.STATUS_FAILURE_ABORTED`
   transitions to retryable `InstallFlowState.Cancelled`.
5. **First install `1.0.0`**: downloads verified `1.0.0` APK via `FileProvider`,
   allows `REQUEST_INSTALL_PACKAGES` via `appops` (test-harness only), taps
   **Install** via UIAutomator, and **asserts `org.depot.sample` `1.0.0`
   (`longVersionCode == 1L`) via `PackageManager.getPackageInfo`**.
6. **Upgrade detection via `EngineHandle::plan_upgrade_all`**: syncs `valid-v2`,
   calls `DepotBridge.planUpgradeAllJson`, and asserts `1.0.0 -> 2.0.0`.
7. **Upgrade `1.0.0 → 2.0.0`**: downloads verified `2.0.0` APK, taps **Update**
   via UIAutomator, and **asserts `org.depot.sample` `2.0.0`
   (`longVersionCode == 2L`) via `PackageManager.getPackageInfo`**.
8. **Uninstall prompt**: launches ordinary `Intent.ACTION_DELETE` confirmation
   and taps OK/Uninstall when shown (`pm uninstall` runs only in `finally`
   cleanup).

## Running locally (requires Android SDK + NDK + Rust + emulator)

```sh
./scripts/e2e/build-test-repo.sh /tmp/depot-e2e
adb push /tmp/depot-e2e /data/local/tmp/depot-e2e
./gradlew --no-daemon connectedApkDebugAndroidTest
```
