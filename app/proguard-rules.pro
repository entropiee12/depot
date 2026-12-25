# SPDX-License-Identifier: GPL-3.0-or-later
# Keep JNI bridge entrypoints called from Rust (rust/depot-jni).
-keep class org.depot.android.data.bridge.DepotBridge {
    native <methods>;
}
