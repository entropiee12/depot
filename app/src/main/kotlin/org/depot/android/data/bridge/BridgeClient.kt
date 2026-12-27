// SPDX-License-Identifier: GPL-3.0-or-later

package org.depot.android.data.bridge

import org.depot.android.data.model.BridgeStatus

/**
 * Abstraction over [DepotBridge] so [org.depot.android.viewmodel.DepotViewModel]
 * can be unit-tested on the JVM without loading native `.so` libraries.
 */
interface BridgeClient {
    fun status(): BridgeStatus
    fun holdPackage(packageId: String, reason: String = ""): String
    fun unholdPackage(packageId: String): String
    fun setConfigPref(packageId: String, relPath: String, policy: String): String
    fun recoverJson(): String
    fun integrityCheck(): String
    fun syncRepoJson(
        repoId: String,
        metadataBaseUrl: String,
        targetsBaseUrl: String,
        trustedRootJson: String,
    ): String
    fun fetchRepoIndexJson(
        repoId: String,
        metadataBaseUrl: String,
        targetsBaseUrl: String,
        trustedRootJson: String,
        indexTargetPath: String = "index.json",
    ): String
    fun fetchTargetToFile(
        repoId: String,
        metadataBaseUrl: String,
        targetsBaseUrl: String,
        trustedRootJson: String,
        targetPath: String,
        destPath: String,
    ): String
    fun fetchFdroidIndexJson(
        repoId: String,
        repoUrl: String,
        indexJson: String,
    ): String = "{\"ok\":false,\"error\":\"fdroid bridge unavailable\"}"
    fun lastProgressJson(): String = "{}"
    fun planUpgradeAllJson(
        installedJson: String,
        candidatesJson: String,
    ): String
    fun planInstall(packageId: String, version: String): String
    fun planRemove(packageId: String): String
}
