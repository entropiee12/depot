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

/// Supported Android ABIs for the Depot ecosystem.
pub const SUPPORTED_ABIS: &[&str] = &["arm64-v8a", "x86_64"];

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

/// Documents the exact JNI symbol contract expected by
/// `org.depot.android.data.bridge.DepotBridge`:
///
/// - `Java_org_depot_android_data_bridge_DepotBridge_nativeEngineVersion`
/// - `Java_org_depot_android_data_bridge_DepotBridge_nativeDistributionMode`
/// - `Java_org_depot_android_data_bridge_DepotBridge_nativeSupportedAbis`
/// - `Java_org_depot_android_data_bridge_DepotBridge_nativePlanInstall`
/// - `Java_org_depot_android_data_bridge_DepotBridge_nativePlanRemove`
#[cfg(feature = "jni-bindings")]
pub mod jni_contract {
    /// Expected Kotlin class path for JNI symbol lookup.
    pub const KOTLIN_CLASS: &str = "org/depot/android/data/bridge/DepotBridge";
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn supported_abis_match_ecosystem_contract() {
        assert_eq!(SUPPORTED_ABIS, &["arm64-v8a", "x86_64"]);
        assert_eq!(supported_abis_csv(), "arm64-v8a,x86_64");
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
