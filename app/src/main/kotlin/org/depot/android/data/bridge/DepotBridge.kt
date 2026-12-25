// SPDX-License-Identifier: GPL-3.0-or-later

package org.depot.android.data.bridge

import android.os.Build
import org.depot.android.BuildConfig
import org.depot.android.data.model.AbiMapping
import org.depot.android.data.model.BridgeStatus

/**
 * JNI bridge to `rust/depot-jni` (`libdepot_jni.so`), which wraps `libdepot`.
 *
 * When the native library is not packaged (for example in JVM unit tests or
 * UI-only builds without the Android NDK), calls degrade cleanly and report
 * [BridgeStatus.nativeLoaded] = false.
 */
object DepotBridge {
    private val loadError: Throwable? = try {
        System.loadLibrary("depot_jni")
        null
    } catch (t: UnsatisfiedLinkError) {
        t
    } catch (t: SecurityException) {
        t
    }

    val isNativeLoaded: Boolean
        get() = loadError == null

    fun supportedDeviceAbis(): List<String> =
        Build.SUPPORTED_ABIS.filter { it in AbiMapping.supportedAndroidAbis }

    fun status(): BridgeStatus {
        if (!isNativeLoaded) {
            return BridgeStatus(
                nativeLoaded = false,
                engineVersion = "unavailable",
                distributionMode = BuildConfig.DISTRIBUTION_MODE,
                supportedAbis = supportedDeviceAbis(),
                detail = loadError?.message ?: "libdepot_jni.so not loaded",
            )
        }
        return BridgeStatus(
            nativeLoaded = true,
            engineVersion = nativeEngineVersion(),
            distributionMode = nativeDistributionMode(),
            supportedAbis = nativeSupportedAbis().split(",").filter { it.isNotBlank() },
            detail = "connected",
        )
    }

    fun planInstall(packageId: String, version: String): String =
        if (isNativeLoaded) {
            nativePlanInstall(packageId, version)
        } else {
            "native bridge unavailable (planned $packageId@$version)"
        }

    fun planRemove(packageId: String): String =
        if (isNativeLoaded) {
            nativePlanRemove(packageId)
        } else {
            "native bridge unavailable (planned remove $packageId)"
        }

    private external fun nativeEngineVersion(): String
    private external fun nativeDistributionMode(): String
    private external fun nativeSupportedAbis(): String
    private external fun nativePlanInstall(packageId: String, version: String): String
    private external fun nativePlanRemove(packageId: String): String
}
