#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Builds a disposable, throwaway-signed test APK (org.depot.sample v1.0.0) and
# signs it + index.json into a TUF 1.0 repository using depot-sdk.
# Never commits keys or generated repositories.

set -euo pipefail

OUT_DIR="${1:-}"
if [ -z "${OUT_DIR}" ]; then
  echo "Usage: $0 <output-dir>" >&2
  exit 1
fi

SDK_ROOT="${ANDROID_HOME:-/usr/local/lib/android/sdk}"
BUILD_TOOLS="${SDK_ROOT}/build-tools/${ANDROID_BUILD_TOOLS_VERSION:-35.0.0}"
ANDROID_JAR="${SDK_ROOT}/platforms/android-${ANDROID_COMPILE_SDK:-35}/android.jar"
DEPOT_SDK_REV="${DEPOT_SDK_REV:-afdd4f0}"

TMP_DIR="$(mktemp -d)"
trap 'rm -rf "${TMP_DIR}"' EXIT

rm -rf "${OUT_DIR}/valid" "${OUT_DIR}/tampered"
mkdir -p "${OUT_DIR}/valid/metadata" "${OUT_DIR}/valid/targets/apks"

# 1. Build minimal disposable APK (org.depot.sample, v1.0.0)
APP_DIR="${TMP_DIR}/sample-app"
mkdir -p "${APP_DIR}/src/org/depot/sample" "${APP_DIR}/compiled" "${APP_DIR}/dex"

cat > "${APP_DIR}/AndroidManifest.xml" <<'XML'
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    package="org.depot.sample"
    android:versionCode="1"
    android:versionName="1.0.0">
    <uses-sdk android:minSdkVersion="26" android:targetSdkVersion="35" />
    <application android:label="Sample App">
        <activity
            android:name=".MainActivity"
            android:exported="true">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>
    </application>
</manifest>
XML

cat > "${APP_DIR}/src/org/depot/sample/MainActivity.java" <<'JAVA'
package org.depot.sample;

import android.app.Activity;
import android.os.Bundle;
import android.widget.TextView;

public class MainActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        TextView view = new TextView(this);
        view.setText("Depot Sample App");
        setContentView(view);
    }
}
JAVA

"${BUILD_TOOLS}/aapt2" link \
  -I "${ANDROID_JAR}" \
  --manifest "${APP_DIR}/AndroidManifest.xml" \
  -o "${APP_DIR}/unsigned.apk"

javac -source 11 -target 11 \
  -classpath "${ANDROID_JAR}" \
  -d "${APP_DIR}/compiled" \
  "${APP_DIR}/src/org/depot/sample/MainActivity.java"

"${BUILD_TOOLS}/d8" \
  --output "${APP_DIR}/dex" \
  "${APP_DIR}/compiled/org/depot/sample/MainActivity.class"

(cd "${APP_DIR}/dex" && zip -u "${APP_DIR}/unsigned.apk" classes.dex)

"${BUILD_TOOLS}/zipalign" -f 4 "${APP_DIR}/unsigned.apk" "${APP_DIR}/aligned.apk"

# Throwaway keystore in TMP_DIR (deleted by EXIT trap).
KEYSTORE="${TMP_DIR}/throwaway-e2e.keystore"
KEY_PASS="$(openssl rand -hex 16)"
keytool -genkeypair \
  -keystore "${KEYSTORE}" \
  -storepass "${KEY_PASS}" \
  -keypass "${KEY_PASS}" \
  -alias e2e-sample \
  -keyalg RSA \
  -keysize 2048 \
  -validity 7 \
  -dname "CN=Depot E2E Disposable" >/dev/null 2>&1

APK_OUT="${OUT_DIR}/valid/targets/apks/org.depot.sample-1.0.0.apk"
"${BUILD_TOOLS}/apksigner" sign \
  --ks "${KEYSTORE}" \
  --ks-pass "pass:${KEY_PASS}" \
  --key-pass "pass:${KEY_PASS}" \
  --ks-key-alias e2e-sample \
  --out "${APK_OUT}" \
  "${APP_DIR}/aligned.apk"

"${BUILD_TOOLS}/apksigner" verify "${APK_OUT}"

APK_SHA256="$(sha256sum "${APK_OUT}" | awk '{print $1}')"
APK_SIZE="$(wc -c < "${APK_OUT}" | tr -d '[:space:]')"

# 2. Generate index.json matching RepoIndexParser schema
cat > "${OUT_DIR}/valid/targets/index.json" <<JSON
{
  "packages": [
    {
      "id": "org.depot.sample",
      "name": "Sample App",
      "version": "1.0.0",
      "summary": "Disposable E2E test APK for Depot",
      "primaryCategory": "utilities",
      "tags": ["demo", "sample"],
      "architectures": ["arm64", "x86_64"],
      "license": "GPL-3.0-or-later",
      "apkTargetPath": "apks/org.depot.sample-1.0.0.apk",
      "sha256": "${APK_SHA256}",
      "sizeBytes": ${APK_SIZE}
    }
  ]
}
JSON

# 3. Sign repository using real depot-sdk TUF 1.0 signer (in TMP_DIR)
SIGNER_DIR="${TMP_DIR}/tuf-signer"
mkdir -p "${SIGNER_DIR}/src"

cat > "${SIGNER_DIR}/Cargo.toml" <<TOML
[package]
name = "depot-e2e-signer"
version = "0.1.0"
edition = "2021"

[dependencies]
depot-sdk = { git = "https://github.com/entropiee12/depot-sdk.git", rev = "${DEPOT_SDK_REV}" }
TOML

cat > "${SIGNER_DIR}/src/main.rs" <<'RUST'
use std::collections::BTreeMap;
use std::fs;
use std::path::PathBuf;
use depot_sdk::tuf::{generate_signing_key, sign_repository, SignRepoOptions};

fn main() {
    let args: Vec<String> = std::env::args().collect();
    let repo_dir = PathBuf::from(&args[1]);
    let targets_dir = repo_dir.join("targets");
    let metadata_dir = repo_dir.join("metadata");

    let key = generate_signing_key();
    let mut extra_targets = BTreeMap::new();
    extra_targets.insert(
        "index.json".to_owned(),
        fs::read(targets_dir.join("index.json")).expect("read index.json"),
    );
    extra_targets.insert(
        "apks/org.depot.sample-1.0.0.apk".to_owned(),
        fs::read(targets_dir.join("apks/org.depot.sample-1.0.0.apk")).expect("read sample apk"),
    );

    let mut opts = SignRepoOptions::with_expiry_days(1, 30);
    opts.extra_targets = extra_targets;

    let empty_dpk_dir = repo_dir.join("empty-dpks");
    fs::create_dir_all(&empty_dpk_dir).expect("create empty-dpks");
    sign_repository(&empty_dpk_dir, &metadata_dir, &key, &opts).expect("sign repository");
    fs::remove_dir_all(&empty_dpk_dir).expect("cleanup empty-dpks");
}
RUST

cargo run --quiet --manifest-path "${SIGNER_DIR}/Cargo.toml" -- "${OUT_DIR}/valid"

# 4. Create tampered copy (modified targets.json invalidates signature)
cp -R "${OUT_DIR}/valid" "${OUT_DIR}/tampered"
python3 - "${OUT_DIR}/tampered/metadata/targets.json" <<'PY'
import pathlib, sys
p = pathlib.Path(sys.argv[1])
text = p.read_text()
assert "org.depot.sample" in text
p.write_text(text.replace("org.depot.sample", "org.depot.tampered", 1))
PY

echo "Built disposable E2E repos at ${OUT_DIR}/{valid,tampered}"
ls -lh "${OUT_DIR}/valid/metadata" "${OUT_DIR}/valid/targets" "${OUT_DIR}/valid/targets/apks"
