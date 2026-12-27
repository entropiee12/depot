// SPDX-License-Identifier: GPL-3.0-or-later

package org.depot.android.data.bridge

import android.os.Build
import org.depot.android.BuildConfig
import org.depot.android.data.model.AbiMapping
import org.depot.android.data.model.BridgeStatus

/**
 * JNI bridge to `rust/depot-jni` (`libdepot_jni.so`), which embeds `libdepot`
 * (`depot_engine::ffi::EngineHandle` and `tough` 0.24 trust verification).
 *
 * When the native library is not packaged (for example in JVM unit tests),
 * calls degrade cleanly and report [BridgeStatus.nativeLoaded] = false.
 */
object DepotBridge : BridgeClient {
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

    fun primarySupportedAbi(): String =
        supportedDeviceAbis().firstOrNull() ?: AbiMapping.ARM64.androidAbi

    override fun status(): BridgeStatus {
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
            detail = "connected (libdepot embedded)",
        )
    }

    fun initEngine(rootDir: String, arch: String = primarySupportedAbi()): String =
        if (isNativeLoaded) nativeInitEngine(rootDir, arch) else unavailableJson()

    fun shutdownEngine(): String =
        if (isNativeLoaded) nativeShutdownEngine() else unavailableJson()

    fun listInstalledJson(): String =
        if (isNativeLoaded) nativeListInstalledJson() else unavailableJson()

    fun searchInstalledJson(query: String): String =
        if (isNativeLoaded) nativeSearchInstalledJson(query) else unavailableJson()

    fun getPackageJson(packageId: String): String =
        if (isNativeLoaded) nativeGetPackageJson(packageId) else unavailableJson()

    override fun holdPackage(packageId: String, reason: String): String =
        if (isNativeLoaded) nativeHoldPackage(packageId, reason) else unavailableJson()

    override fun unholdPackage(packageId: String): String =
        if (isNativeLoaded) nativeUnholdPackage(packageId) else unavailableJson()

    override fun setConfigPref(packageId: String, relPath: String, policy: String): String =
        if (isNativeLoaded) nativeSetConfigPref(packageId, relPath, policy) else unavailableJson()

    override fun recoverJson(): String =
        if (isNativeLoaded) nativeRecoverJson() else unavailableJson()

    override fun integrityCheck(): String =
        if (isNativeLoaded) nativeIntegrityCheck() else unavailableJson()

    fun requestCancel(): String =
        if (isNativeLoaded) nativeRequestCancel() else unavailableJson()

    fun resetCancel(): String =
        if (isNativeLoaded) nativeResetCancel() else unavailableJson()

    override fun syncRepoJson(
        repoId: String,
        metadataBaseUrl: String,
        targetsBaseUrl: String,
        trustedRootJson: String,
    ): String =
        if (isNativeLoaded) {
            nativeSyncRepoJson(repoId, metadataBaseUrl, targetsBaseUrl, trustedRootJson)
        } else {
            unavailableJson()
        }

    override fun fetchRepoIndexJson(
        repoId: String,
        metadataBaseUrl: String,
        targetsBaseUrl: String,
        trustedRootJson: String,
        indexTargetPath: String,
    ): String =
        if (isNativeLoaded) {
            nativeFetchRepoIndexJson(
                repoId,
                metadataBaseUrl,
                targetsBaseUrl,
                trustedRootJson,
                indexTargetPath,
            )
        } else {
            unavailableJson()
        }

    override fun fetchTargetToFile(
        repoId: String,
        metadataBaseUrl: String,
        targetsBaseUrl: String,
        trustedRootJson: String,
        targetPath: String,
        destPath: String,
    ): String =
        if (isNativeLoaded) {
            nativeFetchTargetToFile(
                repoId,
                metadataBaseUrl,
                targetsBaseUrl,
                trustedRootJson,
                targetPath,
                destPath,
            )
        } else {
            unavailableJson()
        }

    override fun fetchFdroidIndexJson(
        repoId: String,
        repoUrl: String,
        indexJson: String,
    ): String =
        if (isNativeLoaded) {
            nativeFetchFdroidIndexJson(repoId, repoUrl, indexJson)
        } else {
            unavailableJson()
        }

    override fun lastProgressJson(): String =
        if (isNativeLoaded) nativeLastProgressJson() else "{}"

    override fun planUpgradeAllJson(
        installedJson: String,
        candidatesJson: String,
    ): String =
        if (isNativeLoaded) {
            nativePlanUpgradeAllJson(installedJson, candidatesJson)
        } else {
            unavailableJson()
        }

    override fun planInstall(packageId: String, version: String): String =
        if (isNativeLoaded) {
            nativePlanInstall(packageId, version)
        } else {
            "{\"ok\":false,\"error\":\"native bridge unavailable (planned $packageId@$version)\"}"
        }

    override fun planRemove(packageId: String): String =
        if (isNativeLoaded) {
            nativePlanRemove(packageId)
        } else {
            "{\"ok\":false,\"error\":\"native bridge unavailable (planned remove $packageId)\"}"
        }

    private fun unavailableJson(): String =
        "{\"ok\":false,\"error\":\"libdepot_jni.so not loaded\"}"

    private external fun nativeEngineVersion(): String
    private external fun nativeDistributionMode(): String
    private external fun nativeSupportedAbis(): String
    private external fun nativeInitEngine(rootDir: String, arch: String): String
    private external fun nativeShutdownEngine(): String
    private external fun nativeListInstalledJson(): String
    private external fun nativeSearchInstalledJson(query: String): String
    private external fun nativeGetPackageJson(packageId: String): String
    private external fun nativeHoldPackage(packageId: String, reason: String): String
    private external fun nativeUnholdPackage(packageId: String): String
    private external fun nativeSetConfigPref(packageId: String, relPath: String, policy: String): String
    private external fun nativeRecoverJson(): String
    private external fun nativeIntegrityCheck(): String
    private external fun nativeRequestCancel(): String
    private external fun nativeResetCancel(): String
    private external fun nativeSyncRepoJson(
        repoId: String,
        metadataBaseUrl: String,
        targetsBaseUrl: String,
        trustedRootJson: String,
    ): String
    private external fun nativeFetchRepoIndexJson(
        repoId: String,
        metadataBaseUrl: String,
        targetsBaseUrl: String,
        trustedRootJson: String,
        indexTargetPath: String,
    ): String
    private external fun nativeFetchTargetToFile(
        repoId: String,
        metadataBaseUrl: String,
        targetsBaseUrl: String,
        trustedRootJson: String,
        targetPath: String,
        destPath: String,
    ): String
    private external fun nativeFetchFdroidIndexJson(
        repoId: String,
        repoUrl: String,
        indexJson: String,
    ): String
    private external fun nativeLastProgressJson(): String
    private external fun nativePlanUpgradeAllJson(
        installedJson: String,
        candidatesJson: String,
    ): String
    private external fun nativePlanInstall(packageId: String, version: String): String
    private external fun nativePlanRemove(packageId: String): String
}
