#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Builds disposable test APKs org.depot.sample v1.0.0 (versionCode=1) and
# v2.0.0 (versionCode=2) signed with the SAME throwaway keystore, then signs
# them into TUF 1.0 repos (valid-v1, valid-v2, tampered) using depot-sdk.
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

rm -rf "${OUT_DIR}/valid-v1" "${OUT_DIR}/valid-v2" "${OUT_DIR}/tampered"

# One throwaway keystore shared between v1.0.0 and v2.0.0 so Android allows
# upgrading 1.0.0 -> 2.0.0 as a real version replacement.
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

build_sample_repo() {
  local repo_name="$1"
  local ver_code="$2"
  local ver_name="$3"
  local repo_dir="${OUT_DIR}/${repo_name}"
  local app_dir="${TMP_DIR}/sample-${ver_name}"

  mkdir -p "${repo_dir}/metadata" "${repo_dir}/targets/apks"
  mkdir -p "${app_dir}/src/org/depot/sample" "${app_dir}/compiled" "${app_dir}/dex"

  cat > "${app_dir}/AndroidManifest.xml" <<XML
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    package="org.depot.sample"
    android:versionCode="${ver_code}"
    android:versionName="${ver_name}">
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

  cat > "${app_dir}/src/org/depot/sample/MainActivity.java" <<JAVA
package org.depot.sample;

import android.app.Activity;
import android.os.Bundle;
import android.widget.TextView;

public class MainActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        TextView view = new TextView(this);
        view.setText("Depot Sample App ${ver_name}");
        setContentView(view);
    }
}
JAVA

  "${BUILD_TOOLS}/aapt2" link \
    -I "${ANDROID_JAR}" \
    --manifest "${app_dir}/AndroidManifest.xml" \
    -o "${app_dir}/unsigned.apk"

  javac -source 11 -target 11 \
    -classpath "${ANDROID_JAR}" \
    -d "${app_dir}/compiled" \
    "${app_dir}/src/org/depot/sample/MainActivity.java"

  "${BUILD_TOOLS}/d8" \
    --output "${app_dir}/dex" \
    "${app_dir}/compiled/org/depot/sample/MainActivity.class"

  (cd "${app_dir}/dex" && zip -u "${app_dir}/unsigned.apk" classes.dex)
  "${BUILD_TOOLS}/zipalign" -f 4 "${app_dir}/unsigned.apk" "${app_dir}/aligned.apk"

  local apk_rel="apks/org.depot.sample-${ver_name}.apk"
  local apk_out="${repo_dir}/targets/${apk_rel}"
  "${BUILD_TOOLS}/apksigner" sign \
    --ks "${KEYSTORE}" \
    --ks-pass "pass:${KEY_PASS}" \
    --key-pass "pass:${KEY_PASS}" \
    --ks-key-alias e2e-sample \
    --out "${apk_out}" \
    "${app_dir}/aligned.apk"
  "${BUILD_TOOLS}/apksigner" verify "${apk_out}"

  local apk_sha256 apk_size
  apk_sha256="$(sha256sum "${apk_out}" | awk '{print $1}')"
  apk_size="$(wc -c < "${apk_out}" | tr -d '[:space:]')"

  cat > "${repo_dir}/targets/index.json" <<JSON
{
  "packages": [
    {
      "id": "org.depot.sample",
      "name": "Sample App",
      "version": "${ver_name}",
      "summary": "Disposable E2E test APK for Depot (${ver_name})",
      "primaryCategory": "utilities",
      "tags": ["demo", "sample"],
      "architectures": ["arm64", "x86_64"],
      "license": "GPL-3.0-or-later",
      "apkTargetPath": "${apk_rel}",
      "sha256": "${apk_sha256}",
      "sizeBytes": ${apk_size}
    }
  ]
}
JSON
}

build_sample_repo "valid-v1" "1" "1.0.0"
build_sample_repo "valid-v2" "2" "2.0.0"

# Sign both repos using real depot-sdk TUF 1.0 signer (in TMP_DIR)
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
use depot_sdk::tuf::{sign_repository, SignRepoOptions, SigningKeyFile};
use depot_sdk::RepoIndex;

fn sign_one(repo_dir: &PathBuf, apk_rel: &str, name: &str) {
    let targets_dir = repo_dir.join("targets");
    let metadata_dir = repo_dir.join("metadata");
    let key = SigningKeyFile::generate();
    let mut extra_targets = BTreeMap::new();
    extra_targets.insert(
        "index.json".to_owned(),
        fs::read(targets_dir.join("index.json")).expect("read index.json"),
    );
    extra_targets.insert(
        apk_rel.to_owned(),
        fs::read(targets_dir.join(apk_rel)).expect("read sample apk"),
    );
    let mut opts = SignRepoOptions::with_expiry_days(&metadata_dir, 1, 30);
    opts.extra_targets = extra_targets;
    let index = RepoIndex {
        schema: 1,
        repo_name: Some(name.to_owned()),
        packages: Vec::new(),
    };
    sign_repository(&index, &key, &opts).expect("sign repository");
}

fn main() {
    let args: Vec<String> = std::env::args().collect();
    sign_one(&PathBuf::from(&args[1]), "apks/org.depot.sample-1.0.0.apk", "Depot E2E v1");
    sign_one(&PathBuf::from(&args[2]), "apks/org.depot.sample-2.0.0.apk", "Depot E2E v2");
}
RUST

cargo run --quiet --manifest-path "${SIGNER_DIR}/Cargo.toml" -- "${OUT_DIR}/valid-v1" "${OUT_DIR}/valid-v2"

# Create tampered copy of valid-v1 (modified targets.json invalidates signature)
cp -R "${OUT_DIR}/valid-v1" "${OUT_DIR}/tampered"
python3 - "${OUT_DIR}/tampered/metadata/targets.json" <<'PY'
import pathlib, sys
p = pathlib.Path(sys.argv[1])
text = p.read_text()
assert "org.depot.sample" in text
p.write_text(text.replace("org.depot.sample", "org.depot.tampered", 1))
PY

echo "Built disposable E2E repos at ${OUT_DIR}/{valid-v1,valid-v2,tampered}"
ls -lh "${OUT_DIR}/valid-v1/targets/apks" "${OUT_DIR}/valid-v2/targets/apks"
