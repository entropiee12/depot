// SPDX-License-Identifier: GPL-3.0-or-later

//! Frontend-specific JNI/FFI bridge crate for the Depot Android application.
//!
//! This crate exposes a narrow, stable surface matching
//! `org.depot.android.data.bridge.DepotBridge`. Core package-management logic
//! lives in `libdepot` (and shared `.dpk` format types live in `depot-format`),
//! never here.
//!
//! Distribution model:
//! - `depot.apk` bundles `libdepot` and `libdepot_jni.so` per ABI (`arm64-v8a`, `x86_64`).
//! - `depot.dpk` declares `libdepot` as a versioned runtime dependency rather than bundling it.

/// Canonical mapping between `.dpk` architecture names, Android ABIs, and Rust
/// Android target triples (matching `depot-format`).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct AbiMapping {
    /// `.dpk` manifest architecture name (e.g. `arm64`).
    pub dpk_arch: &'static str,
    /// Android NDK / APK ABI directory name (e.g. `arm64-v8a`).
    pub android_abi: &'static str,
    /// Rust compilation target triple (e.g. `aarch64-linux-android`).
    pub rust_android_target: &'static str,
}

/// All supported Android ABI mappings for the Depot ecosystem.
pub const ABI_MAPPINGS: &[AbiMapping] = &[
    AbiMapping {
        dpk_arch: "arm64",
        android_abi: "arm64-v8a",
        rust_android_target: "aarch64-linux-android",
    },
    AbiMapping {
        dpk_arch: "x86_64",
        android_abi: "x86_64",
        rust_android_target: "x86_64-linux-android",
    },
];

/// Supported Android ABIs for the Depot ecosystem.
pub const SUPPORTED_ABIS: &[&str] = &["arm64-v8a", "x86_64"];

/// Looks up a canonical [`AbiMapping`] from any recognized ABI, `.dpk` arch,
/// alias, or Rust Android target triple.
pub fn mapping_for(value: &str) -> Option<&'static AbiMapping> {
    match value.trim() {
        "arm64" | "aarch64" | "arm64-v8a" | "aarch64-linux-android" => Some(&ABI_MAPPINGS[0]),
        "x86_64" | "amd64" | "x86_64-linux-android" => Some(&ABI_MAPPINGS[1]),
        _ => None,
    }
}

/// Compile-time distribution mode reported by this bridge build.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum DistributionMode {
    /// Self-contained `depot.apk` bundling `libdepot`.
    Apk,
    /// `depot.dpk` declaring `libdepot` as a runtime dependency.
    Dpk,
}

impl DistributionMode {
    /// Wire identifier shared with the Kotlin frontend.
    pub const fn as_str(self) -> &'static str {
        match self {
            Self::Apk => "depot.apk",
            Self::Dpk => "depot.dpk",
        }
    }

    /// Whether this distribution bundles `libdepot` natively.
    pub const fn bundles_libdepot(self) -> bool {
        matches!(self, Self::Apk)
    }
}

/// Bridge error type returned before marshaling across JNI.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum BridgeError {
    /// Input from the Kotlin layer was empty or malformed.
    InvalidInput(String),
    /// The underlying `libdepot` engine feature is not linked in this build.
    EngineUnavailable(&'static str),
}

impl std::fmt::Display for BridgeError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Self::InvalidInput(msg) => write!(f, "invalid input: {msg}"),
            Self::EngineUnavailable(msg) => write!(f, "engine unavailable: {msg}"),
        }
    }
}

impl std::error::Error for BridgeError {}

/// Returns the version string of the linked engine, or a skeleton marker when
/// built without the `libdepot-engine` feature.
pub fn engine_version() -> &'static str {
    #[cfg(feature = "libdepot-engine")]
    {
        // Wired to `libdepot::ENGINE_VERSION` once cross-repo dependency merges.
        "0.1.0-alpha.1"
    }
    #[cfg(not(feature = "libdepot-engine"))]
    {
        "skeleton-no-engine"
    }
}

/// Returns the comma-separated list of supported Android ABIs.
pub fn supported_abis_csv() -> String {
    SUPPORTED_ABIS.join(",")
}

/// Returns the distribution mode string for this build.
pub fn distribution_mode() -> DistributionMode {
    DistributionMode::Apk
}

/// Validates and plans an install request before handing it to `libdepot`.
pub fn plan_install(package_id: &str, version: &str) -> Result<String, BridgeError> {
    let id = package_id.trim();
    let ver = version.trim();
    if id.is_empty() {
        return Err(BridgeError::InvalidInput(
            "package_id must not be empty".to_owned(),
        ));
    }
    if ver.is_empty() {
        return Err(BridgeError::InvalidInput(
            "version must not be empty".to_owned(),
        ));
    }

    #[cfg(feature = "libdepot-engine")]
    {
        Ok(format!("install {id}@{ver}"))
    }
    #[cfg(not(feature = "libdepot-engine"))]
    {
        Err(BridgeError::EngineUnavailable(
            "built without libdepot-engine feature",
        ))
    }
}

/// Validates and plans a removal request before handing it to `libdepot`.
pub fn plan_remove(package_id: &str) -> Result<String, BridgeError> {
    let id = package_id.trim();
    if id.is_empty() {
        return Err(BridgeError::InvalidInput(
            "package_id must not be empty".to_owned(),
        ));
    }

    #[cfg(feature = "libdepot-engine")]
    {
        Ok(format!("remove {id}"))
    }
    #[cfg(not(feature = "libdepot-engine"))]
    {
        Err(BridgeError::EngineUnavailable(
            "built without libdepot-engine feature",
        ))
    }
}

/// JNI symbol exports matching `org.depot.android.data.bridge.DepotBridge`.
#[cfg(feature = "jni-bindings")]
#[allow(unsafe_code)]
pub mod jni_exports {
    use jni::objects::{JObject, JString};
    use jni::sys::jstring;
    use jni::JNIEnv;

    /// Expected Kotlin class path for JNI symbol lookup.
    pub const KOTLIN_CLASS: &str = "org/depot/android/data/bridge/DepotBridge";

    fn to_jstring(env: &JNIEnv<'_>, value: &str) -> jstring {
        env.new_string(value)
            .map(JString::into_raw)
            .unwrap_or_else(|_| std::ptr::null_mut())
    }

    fn read_jstring(env: &mut JNIEnv<'_>, value: &JString<'_>) -> String {
        env.get_string(value).map(|s| s.into()).unwrap_or_default()
    }

    /// Returns the linked engine version string to Kotlin.
    #[no_mangle]
    pub extern "system" fn Java_org_depot_android_data_bridge_DepotBridge_nativeEngineVersion(
        env: JNIEnv<'_>,
        _obj: JObject<'_>,
    ) -> jstring {
        to_jstring(&env, super::engine_version())
    }

    /// Returns the active distribution mode (`depot.apk` or `depot.dpk`).
    #[no_mangle]
    pub extern "system" fn Java_org_depot_android_data_bridge_DepotBridge_nativeDistributionMode(
        env: JNIEnv<'_>,
        _obj: JObject<'_>,
    ) -> jstring {
        to_jstring(&env, super::distribution_mode().as_str())
    }

    /// Returns supported Android ABIs as a comma-separated string.
    #[no_mangle]
    pub extern "system" fn Java_org_depot_android_data_bridge_DepotBridge_nativeSupportedAbis(
        env: JNIEnv<'_>,
        _obj: JObject<'_>,
    ) -> jstring {
        to_jstring(&env, &super::supported_abis_csv())
    }

    /// Plans an install operation and returns a status message or error string.
    #[no_mangle]
    pub extern "system" fn Java_org_depot_android_data_bridge_DepotBridge_nativePlanInstall(
        mut env: JNIEnv<'_>,
        _obj: JObject<'_>,
        package_id: JString<'_>,
        version: JString<'_>,
    ) -> jstring {
        let id = read_jstring(&mut env, &package_id);
        let ver = read_jstring(&mut env, &version);
        let msg = match super::plan_install(&id, &ver) {
            Ok(plan) => plan,
            Err(err) => err.to_string(),
        };
        to_jstring(&env, &msg)
    }

    /// Plans a removal operation and returns a status message or error string.
    #[no_mangle]
    pub extern "system" fn Java_org_depot_android_data_bridge_DepotBridge_nativePlanRemove(
        mut env: JNIEnv<'_>,
        _obj: JObject<'_>,
        package_id: JString<'_>,
    ) -> jstring {
        let id = read_jstring(&mut env, &package_id);
        let msg = match super::plan_remove(&id) {
            Ok(plan) => plan,
            Err(err) => err.to_string(),
        };
        to_jstring(&env, &msg)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn supported_abis_match_ecosystem_contract() {
        assert_eq!(SUPPORTED_ABIS, &["arm64-v8a", "x86_64"]);
        assert_eq!(supported_abis_csv(), "arm64-v8a,x86_64");
        assert_eq!(
            mapping_for("arm64").map(|m| (m.android_abi, m.rust_android_target)),
            Some(("arm64-v8a", "aarch64-linux-android"))
        );
        assert_eq!(
            mapping_for("aarch64-linux-android").map(|m| m.dpk_arch),
            Some("arm64")
        );
        assert_eq!(
            mapping_for("x86_64-linux-android").map(|m| (m.dpk_arch, m.android_abi)),
            Some(("x86_64", "x86_64"))
        );
        assert_eq!(mapping_for("mips"), None);
    }

    #[test]
    fn distribution_mode_metadata() {
        assert_eq!(DistributionMode::Apk.as_str(), "depot.apk");
        assert!(DistributionMode::Apk.bundles_libdepot());
        assert_eq!(DistributionMode::Dpk.as_str(), "depot.dpk");
        assert!(!DistributionMode::Dpk.bundles_libdepot());
        assert_eq!(distribution_mode(), DistributionMode::Apk);
    }

    #[test]
    fn plan_install_rejects_empty_inputs() {
        assert!(matches!(
            plan_install("", "1.0.0"),
            Err(BridgeError::InvalidInput(_))
        ));
        assert!(matches!(
            plan_install("org.example.app", "  "),
            Err(BridgeError::InvalidInput(_))
        ));
    }

    #[test]
    fn plan_install_reports_unavailable_without_engine_feature() {
        assert_eq!(
            plan_install("org.example.app", "1.0.0"),
            Err(BridgeError::EngineUnavailable(
                "built without libdepot-engine feature"
            ))
        );
    }

    #[test]
    fn plan_remove_rejects_empty_and_reports_unavailable() {
        assert!(matches!(
            plan_remove("   "),
            Err(BridgeError::InvalidInput(_))
        ));
        assert_eq!(
            plan_remove("org.example.app"),
            Err(BridgeError::EngineUnavailable(
                "built without libdepot-engine feature"
            ))
        );
    }

    #[test]
    fn engine_version_reports_skeleton_marker() {
        assert_eq!(engine_version(), "skeleton-no-engine");
    }
}
