// SPDX-License-Identifier: GPL-3.0-or-later

package org.depot.android.data.model

enum class DistributionMode(val wireName: String, val bundlesLibdepot: Boolean) {
    APK("depot.apk", true),
    DPK("depot.dpk", false),
}

enum class PackageOrigin {
    ANDROID_PACKAGE_MANAGER,
    DEPOT_ENGINE,
}

data class InstalledEntry(
    val id: String,
    val name: String,
    val versionName: String,
    val versionCode: Long,
    val origin: PackageOrigin,
    val category: String = "apps",
)

data class PackageSummary(
    val id: String,
    val name: String,
    val version: String,
    val summary: String,
    val primaryCategory: String,
    val tags: List<String>,
    val repositoryId: String,
    val architectures: List<String>,
)

data class UpdateItem(
    val id: String,
    val name: String,
    val currentVersion: String,
    val availableVersion: String,
    val repositoryId: String,
)

data class RepositorySource(
    val id: String,
    val name: String,
    val url: String,
    val priority: Int,
    val enabled: Boolean = true,
) {
    companion object {
        /**
         * Returns enabled repositories ordered by ascending priority value
         * (lower number = higher precedence), breaking ties by id.
         */
        fun orderedEnabled(sources: List<RepositorySource>): List<RepositorySource> =
            sources
                .filter { it.enabled }
                .sortedWith(compareBy<RepositorySource> { it.priority }.thenBy { it.id })
    }
}

data class BridgeStatus(
    val nativeLoaded: Boolean,
    val engineVersion: String,
    val distributionMode: String,
    val supportedAbis: List<String>,
    val detail: String,
)

sealed interface InstallResult {
    data class PendingUserAction(val sessionId: Int) : InstallResult
    data class Success(val sessionId: Int, val packageName: String?) : InstallResult
    data class Failure(val sessionId: Int, val status: Int, val message: String) : InstallResult
}
