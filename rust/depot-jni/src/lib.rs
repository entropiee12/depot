// SPDX-License-Identifier: GPL-3.0-or-later

//! Frontend-specific JNI/FFI bridge crate for the Depot Android application.
//!
//! Wraps `libdepot` (`depot_engine::ffi::EngineHandle` and `depot_engine::trust`)
//! behind a panic-guarded, thread-safe interface matching
//! `org.depot.android.data.bridge.DepotBridge`.
//!
//! Distribution model:
//! - `depot.apk` bundles `libdepot` inside `libdepot_jni.so` per ABI (`arm64-v8a`, `x86_64`).
//! - `depot.dpk` declares `libdepot` as a versioned runtime dependency rather than bundling it.

use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::OnceLock;

#[cfg(feature = "libdepot-engine")]
use std::path::PathBuf;
#[cfg(feature = "libdepot-engine")]
use std::sync::Mutex;

#[cfg(feature = "libdepot-engine")]
use depot_engine::abi::Arch;
#[cfg(feature = "libdepot-engine")]
use depot_engine::db::{ConfigPolicy, InstalledPackage};
#[cfg(feature = "libdepot-engine")]
use depot_engine::ffi::{EngineHandle, LIBDEPOT_ABI_VERSION};
#[cfg(feature = "libdepot-engine")]
use depot_engine::resolver::PackageCandidate;
#[cfg(feature = "libdepot-engine")]
use depot_engine::trust::{validate_repo_url, VerifiedRepository};

#[cfg(feature = "libdepot-engine")]
const MAX_INDEX_BYTES: u64 = 16 * 1024 * 1024;
#[cfg(feature = "libdepot-engine")]
const MAX_TARGET_BYTES: u64 = 128 * 1024 * 1024;

#[cfg(feature = "libdepot-engine")]
static LAST_PROGRESS_JSON: OnceLock<Mutex<String>> = OnceLock::new();

#[cfg(feature = "libdepot-engine")]
fn record_progress(stage: &str, current: u64, total: u64, message: &str) {
    let payload = serde_json::json!({
        "stage": stage,
        "current": current,
        "total": total,
        "message": message,
    })
    .to_string();
    let lock = LAST_PROGRESS_JSON.get_or_init(|| Mutex::new("{}".to_owned()));
    if let Ok(mut guard) = lock.lock() {
        *guard = payload;
    }
}

/// Returns the most recent progress event JSON emitted by native bridge operations.
pub fn last_progress_json() -> String {
    #[cfg(feature = "libdepot-engine")]
    {
        let lock = LAST_PROGRESS_JSON.get_or_init(|| Mutex::new("{}".to_owned()));
        lock.lock()
            .map(|g| g.clone())
            .unwrap_or_else(|_| "{}".to_owned())
    }
    #[cfg(not(feature = "libdepot-engine"))]
    {
        "{}".to_owned()
    }
}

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
    /// The engine has not yet been initialized with an app-private root directory.
    NotInitialized,
    /// An operation was cancelled via [`request_cancel`].
    Cancelled,
    /// A `libdepot` engine call returned an error.
    Engine(String),
    /// The engine mutex was poisoned by an earlier panic.
    Poisoned,
}

impl std::fmt::Display for BridgeError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Self::InvalidInput(msg) => write!(f, "invalid input: {msg}"),
            Self::EngineUnavailable(msg) => write!(f, "engine unavailable: {msg}"),
            Self::NotInitialized => write!(f, "engine not initialized"),
            Self::Cancelled => write!(f, "operation cancelled"),
            Self::Engine(msg) => write!(f, "engine error: {msg}"),
            Self::Poisoned => write!(f, "engine lock poisoned"),
        }
    }
}

impl std::error::Error for BridgeError {}

fn cancel_flag() -> &'static AtomicBool {
    static CANCEL: OnceLock<AtomicBool> = OnceLock::new();
    CANCEL.get_or_init(|| AtomicBool::new(false))
}

/// Signals any in-flight bridge operation to abort cleanly.
pub fn request_cancel() {
    cancel_flag().store(true, Ordering::SeqCst);
    #[cfg(feature = "libdepot-engine")]
    if let Ok(guard) = engine_slot().lock() {
        if let Some(state) = guard.as_ref() {
            state.handle.cancel();
        }
    }
}

/// Clears the cancellation flag before starting a new operation.
pub fn reset_cancel() {
    cancel_flag().store(false, Ordering::SeqCst);
    #[cfg(feature = "libdepot-engine")]
    if let Ok(guard) = engine_slot().lock() {
        if let Some(state) = guard.as_ref() {
            state.handle.reset_cancel();
        }
    }
}

/// Returns `true` if cancellation has been requested.
pub fn is_cancelled() -> bool {
    cancel_flag().load(Ordering::SeqCst)
}

#[cfg(feature = "libdepot-engine")]
fn check_cancelled() -> Result<(), BridgeError> {
    if is_cancelled() {
        Err(BridgeError::Cancelled)
    } else {
        Ok(())
    }
}

#[cfg(feature = "libdepot-engine")]
struct EngineState {
    handle: EngineHandle,
    #[allow(dead_code)]
    root: PathBuf,
}

#[cfg(feature = "libdepot-engine")]
fn engine_slot() -> &'static Mutex<Option<EngineState>> {
    static ENGINE: OnceLock<Mutex<Option<EngineState>>> = OnceLock::new();
    ENGINE.get_or_init(|| Mutex::new(None))
}

#[cfg(feature = "libdepot-engine")]
fn with_engine<T>(
    f: impl FnOnce(&mut EngineHandle) -> Result<T, BridgeError>,
) -> Result<T, BridgeError> {
    let mut guard = engine_slot().lock().map_err(|_| BridgeError::Poisoned)?;
    let state = guard.as_mut().ok_or(BridgeError::NotInitialized)?;
    f(&mut state.handle)
}

#[cfg(feature = "libdepot-engine")]
fn parse_config_policy(value: &str) -> Result<ConfigPolicy, BridgeError> {
    match value.trim().to_ascii_lowercase().as_str() {
        "preserve" => Ok(ConfigPolicy::Preserve),
        "replace" => Ok(ConfigPolicy::Replace),
        "remove" => Ok(ConfigPolicy::Remove),
        other => Err(BridgeError::InvalidInput(format!(
            "unknown config policy '{other}' (expected preserve|replace|remove)"
        ))),
    }
}

/// Returns the version string of the linked `libdepot` engine ABI.
pub fn engine_version() -> &'static str {
    #[cfg(feature = "libdepot-engine")]
    {
        LIBDEPOT_ABI_VERSION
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

/// Initializes the persistent `libdepot` engine inside `root_dir` for `arch`.
///
/// Opens the SQLite database inside `root_dir`, recovers any interrupted
/// transactions, and runs `PRAGMA integrity_check`.
pub fn init_engine(root_dir: &str, arch: &str) -> Result<String, BridgeError> {
    let root = root_dir.trim();
    if root.is_empty() {
        return Err(BridgeError::InvalidInput(
            "root_dir must not be empty".to_owned(),
        ));
    }
    reset_cancel();

    #[cfg(feature = "libdepot-engine")]
    {
        let parsed_arch =
            Arch::parse(arch).map_err(|e| BridgeError::InvalidInput(e.to_string()))?;
        let path = PathBuf::from(root);
        let mut handle = EngineHandle::open(&path, parsed_arch)
            .map_err(|e| BridgeError::Engine(e.to_string()))?;
        let recovered = handle
            .recover()
            .map_err(|e| BridgeError::Engine(e.to_string()))?;
        handle
            .integrity_check()
            .map_err(|e| BridgeError::Engine(e.to_string()))?;
        let schema_version = handle.schema_version().unwrap_or(0);
        let mut guard = engine_slot().lock().map_err(|_| BridgeError::Poisoned)?;
        *guard = Some(EngineState { handle, root: path });
        let payload = serde_json::json!({
            "initialized": true,
            "engine_version": LIBDEPOT_ABI_VERSION,
            "schema_version": schema_version,
            "arch": parsed_arch.as_str(),
            "recovered_transactions": recovered,
        });
        serde_json::to_string(&payload).map_err(|e| BridgeError::Engine(e.to_string()))
    }
    #[cfg(not(feature = "libdepot-engine"))]
    {
        let _ = arch;
        Err(BridgeError::EngineUnavailable(
            "built without libdepot-engine feature",
        ))
    }
}

/// Shuts down the active engine handle and releases its SQLite connection.
pub fn shutdown_engine() -> Result<(), BridgeError> {
    #[cfg(feature = "libdepot-engine")]
    {
        let mut guard = engine_slot().lock().map_err(|_| BridgeError::Poisoned)?;
        *guard = None;
        Ok(())
    }
    #[cfg(not(feature = "libdepot-engine"))]
    {
        Ok(())
    }
}

/// Returns whether the engine is currently initialized.
pub fn is_initialized() -> bool {
    #[cfg(feature = "libdepot-engine")]
    {
        engine_slot().lock().map(|g| g.is_some()).unwrap_or(false)
    }
    #[cfg(not(feature = "libdepot-engine"))]
    {
        false
    }
}

/// Returns all installed Depot packages serialized as a JSON array.
pub fn list_installed_json() -> Result<String, BridgeError> {
    #[cfg(feature = "libdepot-engine")]
    {
        check_cancelled()?;
        with_engine(|handle| {
            let pkgs = handle
                .list_installed()
                .map_err(|e| BridgeError::Engine(e.to_string()))?;
            serde_json::to_string(&pkgs).map_err(|e| BridgeError::Engine(e.to_string()))
        })
    }
    #[cfg(not(feature = "libdepot-engine"))]
    {
        Err(BridgeError::EngineUnavailable(
            "built without libdepot-engine feature",
        ))
    }
}

/// Searches installed Depot packages by ID, name, category, or tag.
pub fn search_installed_json(query: &str) -> Result<String, BridgeError> {
    #[cfg(feature = "libdepot-engine")]
    {
        check_cancelled()?;
        with_engine(|handle| {
            let filtered = handle
                .search_installed(query)
                .map_err(|e| BridgeError::Engine(e.to_string()))?;
            serde_json::to_string(&filtered).map_err(|e| BridgeError::Engine(e.to_string()))
        })
    }
    #[cfg(not(feature = "libdepot-engine"))]
    {
        let _ = query;
        Err(BridgeError::EngineUnavailable(
            "built without libdepot-engine feature",
        ))
    }
}

/// Returns full details for a single installed package as JSON (`null` if absent).
pub fn get_package_json(package_id: &str) -> Result<String, BridgeError> {
    let id = package_id.trim();
    if id.is_empty() {
        return Err(BridgeError::InvalidInput(
            "package_id must not be empty".to_owned(),
        ));
    }

    #[cfg(feature = "libdepot-engine")]
    {
        check_cancelled()?;
        with_engine(|handle| {
            let pkg = handle
                .get_installed(id)
                .map_err(|e| BridgeError::Engine(e.to_string()))?;
            serde_json::to_string(&pkg).map_err(|e| BridgeError::Engine(e.to_string()))
        })
    }
    #[cfg(not(feature = "libdepot-engine"))]
    {
        Err(BridgeError::EngineUnavailable(
            "built without libdepot-engine feature",
        ))
    }
}

/// Places a hold/pin on `package_id`.
pub fn hold_package(package_id: &str, reason: Option<&str>) -> Result<(), BridgeError> {
    let id = package_id.trim();
    if id.is_empty() {
        return Err(BridgeError::InvalidInput(
            "package_id must not be empty".to_owned(),
        ));
    }

    #[cfg(feature = "libdepot-engine")]
    {
        with_engine(|handle| {
            handle
                .hold(id, reason)
                .map_err(|e| BridgeError::Engine(e.to_string()))
        })
    }
    #[cfg(not(feature = "libdepot-engine"))]
    {
        let _ = reason;
        Err(BridgeError::EngineUnavailable(
            "built without libdepot-engine feature",
        ))
    }
}

/// Removes a hold/pin from `package_id`.
pub fn unhold_package(package_id: &str) -> Result<bool, BridgeError> {
    let id = package_id.trim();
    if id.is_empty() {
        return Err(BridgeError::InvalidInput(
            "package_id must not be empty".to_owned(),
        ));
    }

    #[cfg(feature = "libdepot-engine")]
    {
        with_engine(|handle| {
            handle
                .unhold(id)
                .map_err(|e| BridgeError::Engine(e.to_string()))
        })
    }
    #[cfg(not(feature = "libdepot-engine"))]
    {
        Err(BridgeError::EngineUnavailable(
            "built without libdepot-engine feature",
        ))
    }
}

/// Lists all held/pinned packages as JSON.
pub fn list_holds_json() -> Result<String, BridgeError> {
    #[cfg(feature = "libdepot-engine")]
    {
        with_engine(|handle| {
            let holds = handle
                .list_holds()
                .map_err(|e| BridgeError::Engine(e.to_string()))?;
            serde_json::to_string(&holds).map_err(|e| BridgeError::Engine(e.to_string()))
        })
    }
    #[cfg(not(feature = "libdepot-engine"))]
    {
        Err(BridgeError::EngineUnavailable(
            "built without libdepot-engine feature",
        ))
    }
}

/// Persists a user-defined configuration preservation policy (`preserve` or `replace`).
pub fn set_config_pref(package_id: &str, rel_path: &str, policy: &str) -> Result<(), BridgeError> {
    let id = package_id.trim();
    let path = rel_path.trim();
    if id.is_empty() || path.is_empty() {
        return Err(BridgeError::InvalidInput(
            "package_id and rel_path must not be empty".to_owned(),
        ));
    }

    #[cfg(feature = "libdepot-engine")]
    {
        let parsed = parse_config_policy(policy)?;
        with_engine(|handle| {
            handle
                .set_config_pref(id, path, parsed)
                .map_err(|e| BridgeError::Engine(e.to_string()))
        })
    }
    #[cfg(not(feature = "libdepot-engine"))]
    {
        let _ = policy;
        Err(BridgeError::EngineUnavailable(
            "built without libdepot-engine feature",
        ))
    }
}

/// Reads a persisted user-defined config policy override, returning JSON string or `null`.
pub fn get_config_pref_json(package_id: &str, rel_path: &str) -> Result<String, BridgeError> {
    let id = package_id.trim();
    let path = rel_path.trim();
    if id.is_empty() || path.is_empty() {
        return Err(BridgeError::InvalidInput(
            "package_id and rel_path must not be empty".to_owned(),
        ));
    }

    #[cfg(feature = "libdepot-engine")]
    {
        with_engine(|handle| {
            let pref = handle
                .get_config_pref(id, path)
                .map_err(|e| BridgeError::Engine(e.to_string()))?;
            let wire = pref.map(ConfigPolicy::as_str);
            serde_json::to_string(&wire).map_err(|e| BridgeError::Engine(e.to_string()))
        })
    }
    #[cfg(not(feature = "libdepot-engine"))]
    {
        Err(BridgeError::EngineUnavailable(
            "built without libdepot-engine feature",
        ))
    }
}

/// Recovers any interrupted transactions and returns the recovered transaction IDs as JSON.
pub fn recover_json() -> Result<String, BridgeError> {
    #[cfg(feature = "libdepot-engine")]
    {
        with_engine(|handle| {
            let recovered = handle
                .recover()
                .map_err(|e| BridgeError::Engine(e.to_string()))?;
            serde_json::to_string(&recovered).map_err(|e| BridgeError::Engine(e.to_string()))
        })
    }
    #[cfg(not(feature = "libdepot-engine"))]
    {
        Err(BridgeError::EngineUnavailable(
            "built without libdepot-engine feature",
        ))
    }
}

/// Runs SQLite `PRAGMA integrity_check` on the engine database.
pub fn integrity_check() -> Result<(), BridgeError> {
    #[cfg(feature = "libdepot-engine")]
    {
        with_engine(|handle| {
            handle
                .integrity_check()
                .map_err(|e| BridgeError::Engine(e.to_string()))
        })
    }
    #[cfg(not(feature = "libdepot-engine"))]
    {
        Err(BridgeError::EngineUnavailable(
            "built without libdepot-engine feature",
        ))
    }
}

/// Verifies repository metadata using `tough` 0.24 and returns the verified
/// target summary as JSON. Refuses plaintext `http://` URLs.
pub fn sync_repo_json(
    repo_id: &str,
    metadata_base_url: &str,
    targets_base_url: &str,
    trusted_root_json: &str,
) -> Result<String, BridgeError> {
    let rid = repo_id.trim();
    if rid.is_empty() {
        return Err(BridgeError::InvalidInput(
            "repo_id must not be empty".to_owned(),
        ));
    }

    #[cfg(feature = "libdepot-engine")]
    {
        check_cancelled()?;
        let meta_url = url::Url::parse(metadata_base_url)
            .map_err(|e| BridgeError::InvalidInput(format!("invalid metadata URL: {e}")))?;
        let targets_url = url::Url::parse(targets_base_url)
            .map_err(|e| BridgeError::InvalidInput(format!("invalid targets URL: {e}")))?;
        let targets = with_engine(|handle| {
            handle
                .sync_repo(rid, meta_url, targets_url, trusted_root_json.as_bytes())
                .map_err(|e| BridgeError::InvalidInput(e.to_string()))
        })?;
        let target_values: Vec<_> = targets
            .into_iter()
            .map(|t| {
                serde_json::json!({
                    "name": t.name,
                    "length": t.length,
                    "sha256": t.sha256,
                })
            })
            .collect();
        let summary = serde_json::json!({
            "repo_id": rid,
            "targets": target_values,
        });
        serde_json::to_string(&summary).map_err(|e| BridgeError::Engine(e.to_string()))
    }
    #[cfg(not(feature = "libdepot-engine"))]
    {
        let _ = (metadata_base_url, targets_base_url, trusted_root_json);
        Err(BridgeError::EngineUnavailable(
            "built without libdepot-engine feature",
        ))
    }
}

/// Loads a verified TUF repository and returns the raw verified index JSON
/// target (e.g. `index.json`). Refuses plaintext `http://` URLs.
pub fn fetch_repo_index_json(
    repo_id: &str,
    metadata_base_url: &str,
    targets_base_url: &str,
    trusted_root_json: &str,
    index_target_path: &str,
) -> Result<String, BridgeError> {
    let rid = repo_id.trim();
    let target = index_target_path.trim();
    if rid.is_empty() || target.is_empty() {
        return Err(BridgeError::InvalidInput(
            "repo_id and index_target_path must not be empty".to_owned(),
        ));
    }
    if target.starts_with('/') || target.split('/').any(|seg| seg == "..") {
        return Err(BridgeError::InvalidInput(
            "index_target_path must be a safe relative path".to_owned(),
        ));
    }

    #[cfg(feature = "libdepot-engine")]
    {
        check_cancelled()?;
        let meta_url = url::Url::parse(metadata_base_url)
            .map_err(|e| BridgeError::InvalidInput(format!("invalid metadata URL: {e}")))?;
        let targets_url = url::Url::parse(targets_base_url)
            .map_err(|e| BridgeError::InvalidInput(format!("invalid targets URL: {e}")))?;
        validate_repo_url(rid, &meta_url).map_err(|e| BridgeError::InvalidInput(e.to_string()))?;
        validate_repo_url(rid, &targets_url)
            .map_err(|e| BridgeError::InvalidInput(e.to_string()))?;
        let datastore = with_engine(|handle| Ok(handle.repo_datastore_dir(rid)))?;
        let repo = VerifiedRepository::load_blocking(
            rid,
            meta_url,
            targets_url,
            trusted_root_json.as_bytes(),
            &datastore,
        )
        .map_err(|e| BridgeError::Engine(e.to_string()))?;
        let bytes = repo
            .read_target_bytes_blocking(target, MAX_INDEX_BYTES)
            .map_err(|e| BridgeError::Engine(e.to_string()))?;
        let value: serde_json::Value = serde_json::from_slice(&bytes)
            .map_err(|e| BridgeError::Engine(format!("invalid index JSON: {e}")))?;
        serde_json::to_string(&value).map_err(|e| BridgeError::Engine(e.to_string()))
    }
    #[cfg(not(feature = "libdepot-engine"))]
    {
        let _ = (metadata_base_url, targets_base_url, trusted_root_json);
        Err(BridgeError::EngineUnavailable(
            "built without libdepot-engine feature",
        ))
    }
}

/// Downloads a TUF-verified target file (length + SHA-256 verified by `tough`)
/// and writes it atomically to `dest_path`. Refuses plaintext `http://` URLs.
pub fn fetch_target_to_file(
    repo_id: &str,
    metadata_base_url: &str,
    targets_base_url: &str,
    trusted_root_json: &str,
    target_path: &str,
    dest_path: &str,
) -> Result<String, BridgeError> {
    let rid = repo_id.trim();
    let target = target_path.trim();
    let dest = dest_path.trim();
    if rid.is_empty() || target.is_empty() || dest.is_empty() {
        return Err(BridgeError::InvalidInput(
            "repo_id, target_path, and dest_path must not be empty".to_owned(),
        ));
    }
    if target.starts_with('/') || target.split('/').any(|seg| seg == "..") {
        return Err(BridgeError::InvalidInput(
            "target_path must be a safe relative path".to_owned(),
        ));
    }

    #[cfg(feature = "libdepot-engine")]
    {
        check_cancelled()?;
        let meta_url = url::Url::parse(metadata_base_url)
            .map_err(|e| BridgeError::InvalidInput(format!("invalid metadata URL: {e}")))?;
        let targets_url = url::Url::parse(targets_base_url)
            .map_err(|e| BridgeError::InvalidInput(format!("invalid targets URL: {e}")))?;
        validate_repo_url(rid, &meta_url).map_err(|e| BridgeError::InvalidInput(e.to_string()))?;
        validate_repo_url(rid, &targets_url)
            .map_err(|e| BridgeError::InvalidInput(e.to_string()))?;
        let datastore = with_engine(|handle| Ok(handle.repo_datastore_dir(rid)))?;
        record_progress(
            "verifying",
            0,
            0,
            &format!("Verifying TUF metadata for {rid}"),
        );
        let repo = VerifiedRepository::load_blocking(
            rid,
            meta_url,
            targets_url,
            trusted_root_json.as_bytes(),
            &datastore,
        )
        .map_err(|e| BridgeError::Engine(e.to_string()))?;
        record_progress("downloading", 0, 0, &format!("Downloading {target}"));
        let bytes = repo
            .read_target_bytes_blocking(target, MAX_TARGET_BYTES)
            .map_err(|e| BridgeError::Engine(e.to_string()))?;
        record_progress(
            "verifying",
            bytes.len() as u64,
            bytes.len() as u64,
            &format!("Finalizing {target}"),
        );
        let out_path = PathBuf::from(dest);
        if let Some(parent) = out_path.parent() {
            std::fs::create_dir_all(parent)
                .map_err(|e| BridgeError::Engine(format!("create dest dir: {e}")))?;
        }
        let tmp_path = out_path.with_extension("tmp");
        std::fs::write(&tmp_path, &bytes)
            .map_err(|e| BridgeError::Engine(format!("write verified target: {e}")))?;
        std::fs::rename(&tmp_path, &out_path)
            .map_err(|e| BridgeError::Engine(format!("finalize verified target: {e}")))?;
        record_progress(
            "completed",
            bytes.len() as u64,
            bytes.len() as u64,
            &format!("Verified {target}"),
        );
        let summary = serde_json::json!({
            "path": dest,
            "size_bytes": bytes.len(),
        });
        serde_json::to_string(&summary).map_err(|e| BridgeError::Engine(e.to_string()))
    }
    #[cfg(not(feature = "libdepot-engine"))]
    {
        let _ = (metadata_base_url, targets_base_url, trusted_root_json);
        Err(BridgeError::EngineUnavailable(
            "built without libdepot-engine feature",
        ))
    }
}

/// Parses and validates an F-Droid `index-v2.json` document using
/// `libdepot`'s `depot_engine::fdroid::parse_fdroid_index_v2`.
/// Rejects plaintext `http://` URLs, unsafe paths, and malformed SHA-256 digests.
pub fn fetch_fdroid_index_json(
    repo_id: &str,
    repo_url: &str,
    index_json: &str,
) -> Result<String, BridgeError> {
    let rid = repo_id.trim();
    if rid.is_empty() || repo_url.trim().is_empty() {
        return Err(BridgeError::InvalidInput(
            "repo_id and repo_url must not be empty".to_owned(),
        ));
    }

    #[cfg(feature = "libdepot-engine")]
    {
        check_cancelled()?;
        let parsed_url = url::Url::parse(repo_url.trim())
            .map_err(|e| BridgeError::InvalidInput(format!("invalid F-Droid URL: {e}")))?;
        let normalized = depot_engine::fdroid::parse_fdroid_index_v2(rid, &parsed_url, index_json)
            .map_err(|e| BridgeError::InvalidInput(e.to_string()))?;
        let packages: Vec<_> = normalized
            .packages
            .into_iter()
            .map(|p| {
                let archs: Vec<&str> = p.architectures.into_iter().map(Arch::as_str).collect();
                serde_json::json!({
                    "id": p.id,
                    "name": p.name,
                    "version": p.version.to_string(),
                    "summary": p.description.clone().unwrap_or_default(),
                    "description": p.description.unwrap_or_default(),
                    "primaryCategory": p.primary_category,
                    "tags": p.tags,
                    "architectures": archs,
                    "apkTargetPath": p.target_path,
                    "sha256": p.sha256.unwrap_or_default(),
                    "author": p.author.unwrap_or_default(),
                    "license": p.license.unwrap_or_default(),
                    "homepage": p.homepage.unwrap_or_default(),
                    "sourceCode": p.source_code.unwrap_or_default(),
                    "icon": p.icon.unwrap_or_default(),
                    "screenshots": p.screenshots,
                    "changelog": p.changelog.unwrap_or_default(),
                    "updatedAt": p.last_updated_ms.unwrap_or(0),
                })
            })
            .collect();
        let envelope = serde_json::json!({ "packages": packages });
        serde_json::to_string(&envelope).map_err(|e| BridgeError::Engine(e.to_string()))
    }
    #[cfg(not(feature = "libdepot-engine"))]
    {
        let _ = index_json;
        Err(BridgeError::EngineUnavailable(
            "built without libdepot-engine feature",
        ))
    }
}

/// Computes available upgrades by delegating directly to
/// `EngineHandle::plan_upgrade_all` (honoring SQLite holds, host architecture,
/// ABI constraints, repo priority ordering, and cancellation).
pub fn plan_upgrade_all_json(
    installed_json: &str,
    candidates_json: &str,
) -> Result<String, BridgeError> {
    #[cfg(feature = "libdepot-engine")]
    {
        #[derive(serde::Deserialize)]
        struct InstalledInput {
            id: String,
            name: Option<String>,
            version: String,
            #[serde(default)]
            primary_category: String,
            #[serde(default)]
            tags: Vec<String>,
            #[serde(default)]
            repo_id: String,
        }

        #[derive(serde::Deserialize)]
        struct CandidateInput {
            id: String,
            version: String,
            #[serde(default)]
            repo_id: String,
            #[serde(default)]
            repo_priority: i32,
            #[serde(default)]
            architectures: Vec<String>,
        }

        check_cancelled()?;
        let installed_raw: Vec<InstalledInput> = serde_json::from_str(installed_json)
            .map_err(|e| BridgeError::InvalidInput(format!("invalid installed_json: {e}")))?;
        let candidates_raw: Vec<CandidateInput> = serde_json::from_str(candidates_json)
            .map_err(|e| BridgeError::InvalidInput(format!("invalid candidates_json: {e}")))?;

        let now = chrono::Utc::now();
        let installed: Vec<InstalledPackage> = installed_raw
            .into_iter()
            .map(|p| InstalledPackage {
                name: p.name.unwrap_or_else(|| p.id.clone()),
                id: p.id,
                version: p.version,
                primary_category: if p.primary_category.is_empty() {
                    "apps".to_owned()
                } else {
                    p.primary_category
                },
                tags: p.tags,
                repo_id: p.repo_id,
                abi_name: None,
                abi_version: None,
                installed_at: now,
                files: Vec::new(),
            })
            .collect();

        let mut candidates = Vec::with_capacity(candidates_raw.len());
        for c in candidates_raw {
            let version = semver::Version::parse(&c.version).map_err(|e| {
                BridgeError::InvalidInput(format!("invalid candidate version '{}': {e}", c.version))
            })?;
            let mut architectures = Vec::new();
            for a in c.architectures {
                if let Ok(parsed) = Arch::parse(&a) {
                    architectures.push(parsed);
                }
            }
            candidates.push(PackageCandidate {
                id: c.id,
                version,
                repo_id: c.repo_id,
                repo_priority: c.repo_priority,
                architectures,
                abi_requires: Vec::new(),
                provides: Vec::new(),
                replaces: Vec::new(),
                dependencies: Vec::new(),
                conflicts: Vec::new(),
            });
        }

        with_engine(|handle| {
            let held_ids: std::collections::HashSet<String> = handle
                .list_holds()
                .map_err(|e| BridgeError::Engine(e.to_string()))?
                .into_iter()
                .map(|h| h.package_id)
                .collect();
            let upgrades = handle
                .plan_upgrade_all(&installed, &candidates, &[])
                .map_err(|e| BridgeError::Engine(e.to_string()))?;
            let values: Vec<_> = upgrades
                .into_iter()
                .filter(|u| !held_ids.contains(&u.package_id))
                .map(|u| {
                    serde_json::json!({
                        "package_id": u.package_id,
                        "from_version": u.from_version.to_string(),
                        "to_version": u.to_version.to_string(),
                        "repo_id": u.repo_id,
                    })
                })
                .collect();
            serde_json::to_string(&values).map_err(|e| BridgeError::Engine(e.to_string()))
        })
    }
    #[cfg(not(feature = "libdepot-engine"))]
    {
        let _ = (installed_json, candidates_json);
        Err(BridgeError::EngineUnavailable(
            "built without libdepot-engine feature",
        ))
    }
}

/// Validates and produces a structured install plan JSON for `(package_id, version)`.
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
        check_cancelled()?;
        with_engine(|handle| {
            let held = handle
                .list_holds()
                .map_err(|e| BridgeError::Engine(e.to_string()))?
                .into_iter()
                .any(|h| h.package_id == id);
            let existing = handle
                .get_installed(id)
                .map_err(|e| BridgeError::Engine(e.to_string()))?;
            let action = match existing {
                Some(_) if held => "blocked_by_hold",
                Some(_) => "upgrade",
                None => "install",
            };
            let plan = serde_json::json!({
                "action": action,
                "package_id": id,
                "version": ver,
                "held": held,
                "host_arch": handle.host_arch().as_str(),
            });
            serde_json::to_string(&plan).map_err(|e| BridgeError::Engine(e.to_string()))
        })
    }
    #[cfg(not(feature = "libdepot-engine"))]
    {
        Err(BridgeError::EngineUnavailable(
            "built without libdepot-engine feature",
        ))
    }
}

/// Validates and produces a structured removal plan JSON for `package_id`.
pub fn plan_remove(package_id: &str) -> Result<String, BridgeError> {
    let id = package_id.trim();
    if id.is_empty() {
        return Err(BridgeError::InvalidInput(
            "package_id must not be empty".to_owned(),
        ));
    }

    #[cfg(feature = "libdepot-engine")]
    {
        check_cancelled()?;
        with_engine(|handle| {
            let held = handle
                .list_holds()
                .map_err(|e| BridgeError::Engine(e.to_string()))?
                .into_iter()
                .any(|h| h.package_id == id);
            let existing = handle
                .get_installed(id)
                .map_err(|e| BridgeError::Engine(e.to_string()))?;
            let action = match existing {
                Some(_) if held => "blocked_by_hold",
                Some(_) => "remove",
                None => "not_installed",
            };
            let plan = serde_json::json!({
                "action": action,
                "package_id": id,
                "held": held,
            });
            serde_json::to_string(&plan).map_err(|e| BridgeError::Engine(e.to_string()))
        })
    }
    #[cfg(not(feature = "libdepot-engine"))]
    {
        Err(BridgeError::EngineUnavailable(
            "built without libdepot-engine feature",
        ))
    }
}

#[cfg(all(feature = "libdepot-engine", feature = "jni-bindings"))]
fn wrap_json_result(res: Result<String, BridgeError>) -> String {
    match res {
        Ok(json) => format!("{{\"ok\":true,\"data\":{json}}}"),
        Err(err) => {
            let escaped = serde_json::to_string(&err.to_string())
                .unwrap_or_else(|_| "\"internal error\"".to_owned());
            format!("{{\"ok\":false,\"error\":{escaped}}}")
        }
    }
}

/// JNI symbol exports matching `org.depot.android.data.bridge.DepotBridge`.
/// Every entrypoint is guarded by `std::panic::catch_unwind`.
#[cfg(feature = "jni-bindings")]
#[allow(unsafe_code)]
pub mod jni_exports {
    use std::panic::{catch_unwind, AssertUnwindSafe};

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

    fn guarded_json(
        env: &JNIEnv<'_>,
        f: impl FnOnce() -> Result<String, super::BridgeError>,
    ) -> jstring {
        let out = match catch_unwind(AssertUnwindSafe(f)) {
            Ok(res) => super::wrap_json_result(res),
            Err(_) => "{\"ok\":false,\"error\":\"native panic caught at JNI boundary\"}".to_owned(),
        };
        to_jstring(env, &out)
    }

    /// Returns the linked `libdepot` engine ABI version string.
    #[no_mangle]
    pub extern "system" fn Java_org_depot_android_data_bridge_DepotBridge_nativeEngineVersion(
        env: JNIEnv<'_>,
        _obj: JObject<'_>,
    ) -> jstring {
        let value = catch_unwind(|| super::engine_version()).unwrap_or("panic");
        to_jstring(&env, value)
    }

    /// Returns the active distribution mode (`depot.apk` or `depot.dpk`).
    #[no_mangle]
    pub extern "system" fn Java_org_depot_android_data_bridge_DepotBridge_nativeDistributionMode(
        env: JNIEnv<'_>,
        _obj: JObject<'_>,
    ) -> jstring {
        let value = catch_unwind(|| super::distribution_mode().as_str()).unwrap_or("depot.apk");
        to_jstring(&env, value)
    }

    /// Returns supported Android ABIs as a comma-separated string.
    #[no_mangle]
    pub extern "system" fn Java_org_depot_android_data_bridge_DepotBridge_nativeSupportedAbis(
        env: JNIEnv<'_>,
        _obj: JObject<'_>,
    ) -> jstring {
        let value = catch_unwind(super::supported_abis_csv).unwrap_or_default();
        to_jstring(&env, &value)
    }

    /// Initializes persistent `libdepot` state in `root_dir` for `arch`.
    #[no_mangle]
    pub extern "system" fn Java_org_depot_android_data_bridge_DepotBridge_nativeInitEngine(
        mut env: JNIEnv<'_>,
        _obj: JObject<'_>,
        root_dir: JString<'_>,
        arch: JString<'_>,
    ) -> jstring {
        let root = read_jstring(&mut env, &root_dir);
        let abi = read_jstring(&mut env, &arch);
        guarded_json(&env, || super::init_engine(&root, &abi))
    }

    /// Shuts down the active `libdepot` engine handle.
    #[no_mangle]
    pub extern "system" fn Java_org_depot_android_data_bridge_DepotBridge_nativeShutdownEngine(
        env: JNIEnv<'_>,
        _obj: JObject<'_>,
    ) -> jstring {
        guarded_json(&env, || {
            super::shutdown_engine()?;
            Ok("{\"shutdown\":true}".to_owned())
        })
    }

    /// Lists installed Depot packages as wrapped JSON.
    #[no_mangle]
    pub extern "system" fn Java_org_depot_android_data_bridge_DepotBridge_nativeListInstalledJson(
        env: JNIEnv<'_>,
        _obj: JObject<'_>,
    ) -> jstring {
        guarded_json(&env, super::list_installed_json)
    }

    /// Searches installed Depot packages by query as wrapped JSON.
    #[no_mangle]
    pub extern "system" fn Java_org_depot_android_data_bridge_DepotBridge_nativeSearchInstalledJson(
        mut env: JNIEnv<'_>,
        _obj: JObject<'_>,
        query: JString<'_>,
    ) -> jstring {
        let q = read_jstring(&mut env, &query);
        guarded_json(&env, || super::search_installed_json(&q))
    }

    /// Fetches full installed details for `package_id` as wrapped JSON.
    #[no_mangle]
    pub extern "system" fn Java_org_depot_android_data_bridge_DepotBridge_nativeGetPackageJson(
        mut env: JNIEnv<'_>,
        _obj: JObject<'_>,
        package_id: JString<'_>,
    ) -> jstring {
        let id = read_jstring(&mut env, &package_id);
        guarded_json(&env, || super::get_package_json(&id))
    }

    /// Places a hold/pin on `package_id`.
    #[no_mangle]
    pub extern "system" fn Java_org_depot_android_data_bridge_DepotBridge_nativeHoldPackage(
        mut env: JNIEnv<'_>,
        _obj: JObject<'_>,
        package_id: JString<'_>,
        reason: JString<'_>,
    ) -> jstring {
        let id = read_jstring(&mut env, &package_id);
        let r = read_jstring(&mut env, &reason);
        let reason_opt = if r.trim().is_empty() { None } else { Some(r) };
        guarded_json(&env, || {
            super::hold_package(&id, reason_opt.as_deref())?;
            Ok("{\"held\":true}".to_owned())
        })
    }

    /// Removes a hold/pin from `package_id`.
    #[no_mangle]
    pub extern "system" fn Java_org_depot_android_data_bridge_DepotBridge_nativeUnholdPackage(
        mut env: JNIEnv<'_>,
        _obj: JObject<'_>,
        package_id: JString<'_>,
    ) -> jstring {
        let id = read_jstring(&mut env, &package_id);
        guarded_json(&env, || {
            let removed = super::unhold_package(&id)?;
            Ok(format!("{{\"unheld\":{removed}}}"))
        })
    }

    /// Persists a user-defined config preservation policy override.
    #[no_mangle]
    pub extern "system" fn Java_org_depot_android_data_bridge_DepotBridge_nativeSetConfigPref(
        mut env: JNIEnv<'_>,
        _obj: JObject<'_>,
        package_id: JString<'_>,
        rel_path: JString<'_>,
        policy: JString<'_>,
    ) -> jstring {
        let id = read_jstring(&mut env, &package_id);
        let rel = read_jstring(&mut env, &rel_path);
        let pol = read_jstring(&mut env, &policy);
        guarded_json(&env, || {
            super::set_config_pref(&id, &rel, &pol)?;
            Ok("{\"saved\":true}".to_owned())
        })
    }

    /// Runs interrupted transaction recovery and returns recovered IDs as JSON.
    #[no_mangle]
    pub extern "system" fn Java_org_depot_android_data_bridge_DepotBridge_nativeRecoverJson(
        env: JNIEnv<'_>,
        _obj: JObject<'_>,
    ) -> jstring {
        guarded_json(&env, super::recover_json)
    }

    /// Runs SQLite `PRAGMA integrity_check`.
    #[no_mangle]
    pub extern "system" fn Java_org_depot_android_data_bridge_DepotBridge_nativeIntegrityCheck(
        env: JNIEnv<'_>,
        _obj: JObject<'_>,
    ) -> jstring {
        guarded_json(&env, || {
            super::integrity_check()?;
            Ok("{\"integrity\":\"ok\"}".to_owned())
        })
    }

    /// Requests cancellation of any in-flight engine operation.
    #[no_mangle]
    pub extern "system" fn Java_org_depot_android_data_bridge_DepotBridge_nativeRequestCancel(
        env: JNIEnv<'_>,
        _obj: JObject<'_>,
    ) -> jstring {
        guarded_json(&env, || {
            super::request_cancel();
            Ok("{\"cancelled\":true}".to_owned())
        })
    }

    /// Resets the cancellation flag.
    #[no_mangle]
    pub extern "system" fn Java_org_depot_android_data_bridge_DepotBridge_nativeResetCancel(
        env: JNIEnv<'_>,
        _obj: JObject<'_>,
    ) -> jstring {
        guarded_json(&env, || {
            super::reset_cancel();
            Ok("{\"cancelled\":false}".to_owned())
        })
    }

    /// Verifies a repository via `tough` 0.24 and returns its target summary JSON.
    #[no_mangle]
    pub extern "system" fn Java_org_depot_android_data_bridge_DepotBridge_nativeSyncRepoJson(
        mut env: JNIEnv<'_>,
        _obj: JObject<'_>,
        repo_id: JString<'_>,
        metadata_base_url: JString<'_>,
        targets_base_url: JString<'_>,
        trusted_root_json: JString<'_>,
    ) -> jstring {
        let rid = read_jstring(&mut env, &repo_id);
        let meta = read_jstring(&mut env, &metadata_base_url);
        let targets = read_jstring(&mut env, &targets_base_url);
        let root = read_jstring(&mut env, &trusted_root_json);
        guarded_json(&env, || super::sync_repo_json(&rid, &meta, &targets, &root))
    }

    /// Fetches and verifies a repository index JSON target via `tough` 0.24.
    #[no_mangle]
    pub extern "system" fn Java_org_depot_android_data_bridge_DepotBridge_nativeFetchRepoIndexJson(
        mut env: JNIEnv<'_>,
        _obj: JObject<'_>,
        repo_id: JString<'_>,
        metadata_base_url: JString<'_>,
        targets_base_url: JString<'_>,
        trusted_root_json: JString<'_>,
        index_target_path: JString<'_>,
    ) -> jstring {
        let rid = read_jstring(&mut env, &repo_id);
        let meta = read_jstring(&mut env, &metadata_base_url);
        let targets = read_jstring(&mut env, &targets_base_url);
        let root = read_jstring(&mut env, &trusted_root_json);
        let index_path = read_jstring(&mut env, &index_target_path);
        guarded_json(&env, || {
            super::fetch_repo_index_json(&rid, &meta, &targets, &root, &index_path)
        })
    }

    /// Downloads a TUF-verified target file atomically to `dest_path`.
    #[no_mangle]
    pub extern "system" fn Java_org_depot_android_data_bridge_DepotBridge_nativeFetchTargetToFile(
        mut env: JNIEnv<'_>,
        _obj: JObject<'_>,
        repo_id: JString<'_>,
        metadata_base_url: JString<'_>,
        targets_base_url: JString<'_>,
        trusted_root_json: JString<'_>,
        target_path: JString<'_>,
        dest_path: JString<'_>,
    ) -> jstring {
        let rid = read_jstring(&mut env, &repo_id);
        let meta = read_jstring(&mut env, &metadata_base_url);
        let targets = read_jstring(&mut env, &targets_base_url);
        let root = read_jstring(&mut env, &trusted_root_json);
        let target = read_jstring(&mut env, &target_path);
        let dest = read_jstring(&mut env, &dest_path);
        guarded_json(&env, || {
            super::fetch_target_to_file(&rid, &meta, &targets, &root, &target, &dest)
        })
    }

    /// Computes available upgrades via `EngineHandle::plan_upgrade_all`.
    #[no_mangle]
    pub extern "system" fn Java_org_depot_android_data_bridge_DepotBridge_nativePlanUpgradeAllJson(
        mut env: JNIEnv<'_>,
        _obj: JObject<'_>,
        installed_json: JString<'_>,
        candidates_json: JString<'_>,
    ) -> jstring {
        let installed = read_jstring(&mut env, &installed_json);
        let candidates = read_jstring(&mut env, &candidates_json);
        guarded_json(&env, || {
            super::plan_upgrade_all_json(&installed, &candidates)
        })
    }

    /// Plans an install operation and returns wrapped JSON.
    #[no_mangle]
    pub extern "system" fn Java_org_depot_android_data_bridge_DepotBridge_nativePlanInstall(
        mut env: JNIEnv<'_>,
        _obj: JObject<'_>,
        package_id: JString<'_>,
        version: JString<'_>,
    ) -> jstring {
        let id = read_jstring(&mut env, &package_id);
        let ver = read_jstring(&mut env, &version);
        guarded_json(&env, || super::plan_install(&id, &ver))
    }

    /// Returns the most recent progress event JSON emitted by the native bridge.
    #[no_mangle]
    pub extern "system" fn Java_org_depot_android_data_bridge_DepotBridge_nativeLastProgressJson(
        env: JNIEnv<'_>,
        _obj: JObject<'_>,
    ) -> jstring {
        guarded_json(&env, || Ok(super::last_progress_json()))
    }

    /// Parses and validates an F-Droid `index-v2.json` payload via `libdepot`.
    #[no_mangle]
    pub extern "system" fn Java_org_depot_android_data_bridge_DepotBridge_nativeFetchFdroidIndexJson(
        mut env: JNIEnv<'_>,
        _obj: JObject<'_>,
        repo_id: JString<'_>,
        repo_url: JString<'_>,
        index_json: JString<'_>,
    ) -> jstring {
        let rid = read_jstring(&mut env, &repo_id);
        let url = read_jstring(&mut env, &repo_url);
        let json = read_jstring(&mut env, &index_json);
        guarded_json(&env, || super::fetch_fdroid_index_json(&rid, &url, &json))
    }

    /// Plans a removal operation and returns wrapped JSON.
    #[no_mangle]
    pub extern "system" fn Java_org_depot_android_data_bridge_DepotBridge_nativePlanRemove(
        mut env: JNIEnv<'_>,
        _obj: JObject<'_>,
        package_id: JString<'_>,
    ) -> jstring {
        let id = read_jstring(&mut env, &package_id);
        guarded_json(&env, || super::plan_remove(&id))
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
    fn rejects_empty_inputs() {
        assert!(matches!(
            plan_install("", "1.0.0"),
            Err(BridgeError::InvalidInput(_))
        ));
        assert!(matches!(
            plan_install("org.example.app", "  "),
            Err(BridgeError::InvalidInput(_))
        ));
        assert!(matches!(
            plan_remove("   "),
            Err(BridgeError::InvalidInput(_))
        ));
        assert!(matches!(
            init_engine("  ", "arm64-v8a"),
            Err(BridgeError::InvalidInput(_))
        ));
    }

    #[cfg(feature = "libdepot-engine")]
    #[test]
    fn engine_lifecycle_persistence_holds_config_and_cancel() {
        // Serialize tests touching the process-global engine handle.
        let tmp = tempfile::tempdir().expect("tempdir");
        let root = tmp.path().to_str().expect("utf-8 path");

        // Init -> verify ABI version
        let init_json = init_engine(root, "arm64-v8a").expect("init_engine");
        assert!(init_json.contains(LIBDEPOT_ABI_VERSION));
        assert!(is_initialized());
        assert_eq!(engine_version(), LIBDEPOT_ABI_VERSION);

        // Hold & config preference persist across shutdown/reopen
        hold_package("org.example.pkg", Some("pin test")).expect("hold");
        set_config_pref("org.example.pkg", "etc/app.conf", "replace").expect("set_config_pref");
        assert_eq!(list_installed_json().expect("list_installed"), "[]");
        integrity_check().expect("integrity_check");
        assert_eq!(recover_json().expect("recover"), "[]");

        shutdown_engine().expect("shutdown");
        assert!(!is_initialized());
        assert_eq!(
            plan_install("org.example.pkg", "1.0.0"),
            Err(BridgeError::NotInitialized)
        );

        // Reopen same dir and confirm SQLite persistence
        init_engine(root, "arm64-v8a").expect("reopen");
        let holds = list_holds_json().expect("list_holds");
        assert!(holds.contains("org.example.pkg"));
        assert_eq!(
            get_config_pref_json("org.example.pkg", "etc/app.conf").expect("get_config_pref"),
            "\"replace\""
        );
        assert!(unhold_package("org.example.pkg").expect("unhold"));

        // Cancellation guard
        request_cancel();
        assert!(is_cancelled());
        assert_eq!(
            plan_install("org.example.pkg", "1.0.0"),
            Err(BridgeError::Cancelled)
        );
        reset_cancel();
        let plan = plan_install("org.example.pkg", "1.0.0").expect("plan_install");
        assert!(plan.contains("\"action\":\"install\""));

        // plan_upgrade_all_json detects 1.0.0 -> 2.0.0 and skips held packages
        let installed_json = r#"[{"id":"org.depot.sample","name":"Sample","version":"1.0.0"}]"#;
        let candidates_json = r#"[{"id":"org.depot.sample","version":"2.0.0","repo_id":"v2","repo_priority":10,"architectures":["arm64","x86_64"]}]"#;
        let upgrades =
            plan_upgrade_all_json(installed_json, candidates_json).expect("plan_upgrade_all");
        assert!(upgrades.contains("\"to_version\":\"2.0.0\""), "{upgrades}");
        hold_package("org.depot.sample", Some("keep 1.0.0")).expect("hold sample");
        let held_upgrades =
            plan_upgrade_all_json(installed_json, candidates_json).expect("held upgrade");
        assert_eq!(held_upgrades, "[]");
        unhold_package("org.depot.sample").expect("unhold sample");

        // Plaintext HTTP downgrade and unsafe target paths rejected
        assert!(matches!(
            sync_repo_json(
                "test",
                "http://example.org/meta",
                "http://example.org/targets",
                "{}"
            ),
            Err(BridgeError::InvalidInput(_))
        ));
        assert!(matches!(
            fetch_repo_index_json(
                "test",
                "http://example.org/meta",
                "http://example.org/targets",
                "{}",
                "index.json"
            ),
            Err(BridgeError::InvalidInput(_))
        ));
        assert!(matches!(
            fetch_target_to_file(
                "test",
                "https://example.org/meta",
                "https://example.org/targets",
                "{}",
                "../escape.apk",
                "/tmp/out.apk"
            ),
            Err(BridgeError::InvalidInput(_))
        ));

        // F-Droid index-v2 parsing rejects http:// and normalizes valid entries
        assert!(matches!(
            fetch_fdroid_index_json("fdroid", "http://insecure.example.org/repo", "{}"),
            Err(BridgeError::InvalidInput(_))
        ));
        let valid_fdroid = r#"{
            "repo": { "address": "https://example.org/fdroid/repo" },
            "packages": {
                "org.example.notes": {
                    "metadata": {
                        "name": { "en-US": "Notes" },
                        "summary": { "en-US": "Simple notes" },
                        "authorName": "Example Author",
                        "license": "GPL-3.0-or-later",
                        "webSite": "https://example.org/notes",
                        "categories": ["productivity", "notes"]
                    },
                    "versions": {
                        "abc": {
                            "manifest": { "versionName": "1.2.3", "versionCode": 12, "nativecode": ["arm64-v8a"] },
                            "file": { "name": "/notes-1.2.3.apk", "sha256": "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef", "size": 1234 }
                        }
                    }
                }
            }
        }"#;
        let normalized =
            fetch_fdroid_index_json("fdroid", "https://example.org/fdroid/repo", valid_fdroid)
                .expect("valid fdroid v2");
        assert!(
            normalized.contains("\"id\":\"org.example.notes\""),
            "{normalized}"
        );
        assert!(
            normalized.contains("\"author\":\"Example Author\""),
            "{normalized}"
        );
        assert!(last_progress_json().starts_with('{'));

        shutdown_engine().expect("final shutdown");
    }
}
