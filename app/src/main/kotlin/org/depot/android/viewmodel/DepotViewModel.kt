// SPDX-License-Identifier: GPL-3.0-or-later

package org.depot.android.viewmodel

import android.content.pm.PackageInstaller
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.depot.android.android.apk.ApkDiscovery
import org.depot.android.data.bridge.BridgeClient
import org.depot.android.data.bridge.DepotBridge
import org.depot.android.data.model.BridgeResponse
import org.depot.android.data.model.BridgeStatus
import org.depot.android.data.model.InstallFlowState
import org.depot.android.data.model.InstallResult
import org.depot.android.data.model.InstalledEntry
import org.depot.android.data.model.PackageSummary
import org.depot.android.data.model.PendingConfirmation
import org.depot.android.data.model.RepoIndexParser
import org.depot.android.data.model.RepositorySource
import org.depot.android.data.model.TransactionState
import org.depot.android.data.model.UpdateItem
import org.depot.android.data.store.SourceStore

data class DepotUiState(
    val installed: List<InstalledEntry> = emptyList(),
    val browseQuery: String = "",
    val selectedCategory: String? = null,
    val selectedTag: String? = null,
    val catalog: List<PackageSummary> = emptyList(),
    val updates: List<UpdateItem> = emptyList(),
    val sources: List<RepositorySource> = emptyList(),
    val heldPackageIds: Set<String> = emptySet(),
    val preserveConfigByDefault: Boolean = true,
    val backgroundChecksEnabled: Boolean = false,
    val cacheSizeBytes: Long = 0L,
    val bridgeStatus: BridgeStatus = DepotBridge.status(),
    val selectedPackage: PackageSummary? = null,
    val pendingConfirmation: PendingConfirmation? = null,
    val transactionState: TransactionState = TransactionState.Idle,
    val installFlowState: InstallFlowState = InstallFlowState.Idle,
    val statusMessage: String? = null,
) {
    val filteredCatalog: List<PackageSummary>
        get() = filterCatalog(catalog, browseQuery, selectedCategory, selectedTag)

    val categories: List<String>
        get() = catalog.map { it.primaryCategory }.distinct().sorted()

    val availableTags: List<String>
        get() = catalog
            .filter { selectedCategory == null || it.primaryCategory == selectedCategory }
            .flatMap { it.tags }
            .distinct()
            .sorted()

    val orderedSources: List<RepositorySource>
        get() = RepositorySource.orderedEnabled(sources)

    companion object {
        fun filterCatalog(
            catalog: List<PackageSummary>,
            query: String,
            category: String?,
            tag: String?,
        ): List<PackageSummary> {
            val q = query.trim().lowercase()
            return catalog.filter { pkg ->
                val matchesCategory = category == null || pkg.primaryCategory == category
                val matchesTag = tag == null || pkg.tags.any { it.equals(tag, ignoreCase = true) }
                val matchesQuery = q.isEmpty() ||
                    pkg.name.lowercase().contains(q) ||
                    pkg.id.lowercase().contains(q) ||
                    pkg.summary.lowercase().contains(q) ||
                    pkg.tags.any { it.lowercase().contains(q) }
                matchesCategory && matchesTag && matchesQuery
            }
        }
    }
}

class DepotViewModel(
    private val apkDiscovery: ApkDiscovery? = null,
    private val sourceStore: SourceStore? = null,
    private val bridgeClient: BridgeClient = DepotBridge,
    private val verifiedApkDir: File? = null,
    private val apkInstallCallback: ((pkg: PackageSummary, localFile: File) -> Int)? = null,
    private val apkUninstallCallback: ((packageId: String) -> Unit)? = null,
) : ViewModel() {

    private var activeInstallPackageName: String? = null

    private val _uiState = MutableStateFlow(
        DepotUiState(
            sources = sourceStore?.load() ?: emptyList(),
            cacheSizeBytes = computeDirBytes(verifiedApkDir),
            bridgeStatus = bridgeClient.status(),
        ),
    )
    val uiState: StateFlow<DepotUiState> = _uiState.asStateFlow()

    fun refreshInstalled() {
        val discovery = apkDiscovery ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val entries = discovery.listLaunchableApps()
            _uiState.update { it.copy(installed = entries) }
        }
    }

    fun updateBrowseQuery(query: String) {
        _uiState.update { it.copy(browseQuery = query) }
    }

    fun selectCategory(category: String?) {
        _uiState.update { it.copy(selectedCategory = category, selectedTag = null) }
    }

    fun selectTag(tag: String?) {
        _uiState.update { it.copy(selectedTag = tag) }
    }

    fun showPackageDetails(pkg: PackageSummary?) {
        _uiState.update { it.copy(selectedPackage = pkg) }
    }

    fun requestConfirmation(confirmation: PendingConfirmation?) {
        _uiState.update { it.copy(pendingConfirmation = confirmation) }
    }

    fun confirmPendingAction() {
        val pending = _uiState.value.pendingConfirmation ?: return
        _uiState.update { it.copy(pendingConfirmation = null) }
        when (pending) {
            is PendingConfirmation.Install -> {
                if (pending.pkg.apkTargetPath.isNotBlank() && verifiedApkDir != null && apkInstallCallback != null) {
                    downloadAndInstallPackage(pending.pkg)
                } else {
                    executeBridgeAction("Installing ${pending.pkg.name}") {
                        bridgeClient.planInstall(pending.pkg.id, pending.pkg.version)
                    }
                }
            }
            is PendingConfirmation.Update -> {
                val candidate = _uiState.value.catalog.firstOrNull {
                    it.id == pending.item.id &&
                        it.version == pending.item.availableVersion &&
                        it.repositoryId == pending.item.repositoryId
                }
                if (candidate != null && candidate.apkTargetPath.isNotBlank() && verifiedApkDir != null && apkInstallCallback != null) {
                    downloadAndInstallPackage(candidate)
                } else {
                    executeBridgeAction("Updating ${pending.item.name}") {
                        bridgeClient.planInstall(pending.item.id, pending.item.availableVersion)
                    }
                }
            }
            is PendingConfirmation.UpdateAll -> {
                executeBatchInstall(pending.items)
            }
            is PendingConfirmation.Remove -> {
                if (apkUninstallCallback != null) {
                    try {
                        apkUninstallCallback.invoke(pending.entry.id)
                        _uiState.update {
                            it.copy(
                                transactionState = TransactionState.Completed(
                                    "Opened Android uninstall confirmation for ${pending.entry.name}",
                                ),
                            )
                        }
                    } catch (t: Throwable) {
                        val msg = t.message ?: "Unable to launch uninstall prompt"
                        _uiState.update {
                            it.copy(transactionState = TransactionState.Error(msg), statusMessage = msg)
                        }
                    }
                } else {
                    executeBridgeAction("Removing ${pending.entry.name}") {
                        bridgeClient.planRemove(pending.entry.id)
                    }
                }
            }
            is PendingConfirmation.RemoveSource -> {
                removeSource(pending.source.id)
                _uiState.update {
                    it.copy(
                        transactionState = TransactionState.Completed(
                            "Removed repository ${pending.source.name}",
                        ),
                    )
                }
            }
            PendingConfirmation.ClearCache -> {
                clearVerifiedCache()
            }
        }
    }

    private fun executeBatchInstall(items: List<UpdateItem>) {
        _uiState.update {
            it.copy(transactionState = TransactionState.InProgress("Updating ${items.size} package(s)"))
        }
        val errors = mutableListOf<String>()
        for (item in items) {
            val response = runCatching {
                BridgeResponse.parse(bridgeClient.planInstall(item.id, item.availableVersion))
            }.getOrElse { BridgeResponse(ok = false, raw = "", error = it.message ?: "Operation failed") }
            if (!response.ok) {
                errors += "${item.id}: ${response.error ?: "failed"}"
            }
        }
        if (errors.isEmpty()) {
            val msg = "Planned updates for ${items.size} package(s)."
            _uiState.update {
                it.copy(transactionState = TransactionState.Completed(msg), statusMessage = msg)
            }
        } else {
            val msg = errors.joinToString("; ")
            _uiState.update {
                it.copy(transactionState = TransactionState.Error(msg), statusMessage = msg)
            }
        }
    }

    private fun executeBridgeAction(
        label: String,
        onSuccess: (() -> Unit)? = null,
        block: () -> String,
    ) {
        _uiState.update { it.copy(transactionState = TransactionState.InProgress(label)) }
        try {
            val response = BridgeResponse.parse(block())
            if (response.ok) {
                onSuccess?.invoke()
                _uiState.update {
                    it.copy(
                        transactionState = TransactionState.Completed(response.raw),
                        statusMessage = response.raw,
                    )
                }
            } else {
                val message = response.error ?: "Operation failed"
                _uiState.update {
                    it.copy(
                        transactionState = TransactionState.Error(message),
                        statusMessage = message,
                    )
                }
            }
        } catch (t: Throwable) {
            val message = t.message ?: "Operation failed"
            _uiState.update {
                it.copy(
                    transactionState = TransactionState.Error(message),
                    statusMessage = message,
                )
            }
        }
    }

    fun holdPackage(packageId: String, reason: String = "") {
        executeBridgeAction(
            label = "Holding $packageId",
            onSuccess = {
                _uiState.update { it.copy(heldPackageIds = it.heldPackageIds + packageId) }
            },
        ) {
            bridgeClient.holdPackage(packageId, reason)
        }
    }

    fun unholdPackage(packageId: String) {
        executeBridgeAction(
            label = "Unholding $packageId",
            onSuccess = {
                _uiState.update { it.copy(heldPackageIds = it.heldPackageIds - packageId) }
            },
        ) {
            bridgeClient.unholdPackage(packageId)
        }
    }

    fun setConfigPref(packageId: String, relPath: String, policy: String) {
        executeBridgeAction("Updating config policy for $packageId") {
            bridgeClient.setConfigPref(packageId, relPath, policy)
        }
    }

    fun fetchRepoIndex(source: RepositorySource, indexTargetPath: String = "index.json") {
        val base = source.url.trimEnd('/')
        _uiState.update { it.copy(transactionState = TransactionState.InProgress("Syncing ${source.name}")) }
        try {
            val response = BridgeResponse.parse(
                bridgeClient.fetchRepoIndexJson(
                    repoId = source.id,
                    metadataBaseUrl = "$base/metadata",
                    targetsBaseUrl = "$base/targets",
                    trustedRootJson = source.trustedRootPem,
                    indexTargetPath = indexTargetPath,
                ),
            )
            if (!response.ok) {
                val message = response.error ?: "Repository verification failed"
                _uiState.update {
                    it.copy(
                        transactionState = TransactionState.Error(message),
                        statusMessage = message,
                    )
                }
                return
            }
            val parsed = RepoIndexParser.parsePackages(response.raw, source.id)
            _uiState.update { state ->
                val remaining = state.catalog.filterNot { it.repositoryId == source.id }
                val msg = "Synced ${parsed.size} package(s) from ${source.name}"
                state.copy(
                    catalog = remaining + parsed,
                    transactionState = TransactionState.Completed(msg),
                    statusMessage = msg,
                )
            }
        } catch (t: Throwable) {
            val message = t.message ?: "Repository sync failed"
            _uiState.update {
                it.copy(
                    transactionState = TransactionState.Error(message),
                    statusMessage = message,
                )
            }
        }
    }

    fun downloadAndInstallPackage(pkg: PackageSummary) {
        val source = _uiState.value.sources.firstOrNull { it.id == pkg.repositoryId }
        if (source == null) {
            val msg = "Repository '${pkg.repositoryId}' not configured."
            _uiState.update {
                it.copy(
                    installFlowState = InstallFlowState.Failed(pkg.name, msg),
                    transactionState = TransactionState.Error(msg),
                    statusMessage = msg,
                )
            }
            return
        }
        val outDir = verifiedApkDir
        val installer = apkInstallCallback
        if (pkg.apkTargetPath.isBlank() || outDir == null || installer == null) {
            val msg = "No APK target or installer configured for ${pkg.name}."
            _uiState.update {
                it.copy(
                    installFlowState = InstallFlowState.Failed(pkg.name, msg),
                    transactionState = TransactionState.Error(msg),
                    statusMessage = msg,
                )
            }
            return
        }

        val base = source.url.trimEnd('/')
        val safeName = pkg.id.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val destFile = File(outDir, "$safeName-${pkg.version}.apk")
        activeInstallPackageName = pkg.name
        _uiState.update {
            it.copy(
                installFlowState = InstallFlowState.Downloading(pkg.name),
                transactionState = TransactionState.InProgress("Downloading verified ${pkg.name}"),
            )
        }
        try {
            val response = BridgeResponse.parse(
                bridgeClient.fetchTargetToFile(
                    repoId = source.id,
                    metadataBaseUrl = "$base/metadata",
                    targetsBaseUrl = "$base/targets",
                    trustedRootJson = source.trustedRootPem,
                    targetPath = pkg.apkTargetPath,
                    destPath = destFile.absolutePath,
                ),
            )
            if (!response.ok) {
                val message = response.error ?: "Verified download failed"
                activeInstallPackageName = null
                _uiState.update {
                    it.copy(
                        installFlowState = InstallFlowState.Failed(pkg.name, message),
                        transactionState = TransactionState.Error(message),
                        statusMessage = message,
                    )
                }
                return
            }
            val sessionId = installer(pkg, destFile)
            _uiState.update {
                it.copy(
                    installFlowState = InstallFlowState.AwaitingUserConfirmation(pkg.name, sessionId),
                    transactionState = TransactionState.InProgress(
                        "Awaiting Android confirmation for ${pkg.name}",
                    ),
                )
            }
        } catch (t: Throwable) {
            val message = t.message ?: "Install failed"
            activeInstallPackageName = null
            _uiState.update {
                it.copy(
                    installFlowState = InstallFlowState.Failed(pkg.name, message),
                    transactionState = TransactionState.Error(message),
                    statusMessage = message,
                )
            }
        }
    }

    fun onInstallResult(result: InstallResult) {
        val pkgName = activeInstallPackageName ?: "Package"
        when (result) {
            is InstallResult.PendingUserAction -> {
                _uiState.update {
                    it.copy(
                        installFlowState = InstallFlowState.AwaitingUserConfirmation(
                            pkgName,
                            result.sessionId,
                        ),
                        transactionState = TransactionState.InProgress(
                            "Awaiting Android confirmation for $pkgName",
                        ),
                    )
                }
            }
            is InstallResult.Success -> {
                activeInstallPackageName = null
                val name = result.packageName ?: pkgName
                val msg = "Installed $name"
                _uiState.update {
                    it.copy(
                        installFlowState = InstallFlowState.Installed(name),
                        transactionState = TransactionState.Completed(msg),
                        statusMessage = msg,
                    )
                }
                refreshInstalled()
            }
            is InstallResult.Failure -> {
                activeInstallPackageName = null
                if (result.status == PackageInstaller.STATUS_FAILURE_ABORTED) {
                    val msg = "Installation cancelled for $pkgName. You can retry."
                    _uiState.update {
                        it.copy(
                            installFlowState = InstallFlowState.Cancelled(pkgName),
                            transactionState = TransactionState.Completed(msg),
                            statusMessage = msg,
                        )
                    }
                } else {
                    val msg = result.message.ifBlank { "Installation failed (status ${result.status})" }
                    _uiState.update {
                        it.copy(
                            installFlowState = InstallFlowState.Failed(pkgName, msg),
                            transactionState = TransactionState.Error(msg),
                            statusMessage = msg,
                        )
                    }
                }
            }
        }
    }

    fun syncSource(source: RepositorySource) {
        fetchRepoIndex(source)
    }

    /**
     * Syncs all enabled persisted repositories without crashing on individual
     * network/metadata failures, then refreshes available upgrades via
     * `EngineHandle::plan_upgrade_all`.
     */
    fun syncAllEnabledSources() {
        val enabled = _uiState.value.orderedSources
        if (enabled.isEmpty()) return
        for (source in enabled) {
            fetchRepoIndex(source)
        }
        computeUpgrades()
    }

    /**
     * Queries `EngineHandle::plan_upgrade_all` via [BridgeClient.planUpgradeAllJson]
     * using current visible installed apps and catalog candidates.
     */
    fun computeUpgrades() {
        val state = _uiState.value
        if (state.installed.isEmpty() || state.catalog.isEmpty()) {
            _uiState.update { it.copy(updates = emptyList()) }
            return
        }
        val sourcePriorities = state.sources.associate { it.id to it.priority }
        val installedArray = org.json.JSONArray()
        for (entry in state.installed) {
            installedArray.put(
                org.json.JSONObject()
                    .put("id", entry.id)
                    .put("name", entry.name)
                    .put("version", entry.versionName)
                    .put("primary_category", entry.category),
            )
        }
        val candidatesArray = org.json.JSONArray()
        for (pkg in state.catalog) {
            val archArray = org.json.JSONArray()
            pkg.architectures.forEach { archArray.put(it) }
            candidatesArray.put(
                org.json.JSONObject()
                    .put("id", pkg.id)
                    .put("version", pkg.version)
                    .put("repo_id", pkg.repositoryId)
                    .put("repo_priority", sourcePriorities[pkg.repositoryId] ?: 100)
                    .put("architectures", archArray),
            )
        }

        val response = runCatching {
            BridgeResponse.parse(
                bridgeClient.planUpgradeAllJson(
                    installedArray.toString(),
                    candidatesArray.toString(),
                ),
            )
        }.getOrElse {
            BridgeResponse(ok = false, raw = "", error = it.message ?: "Upgrade check failed")
        }

        if (!response.ok) {
            val msg = response.error ?: "Upgrade check failed"
            _uiState.update {
                it.copy(transactionState = TransactionState.Error(msg), statusMessage = msg)
            }
            return
        }

        val parsedUpdates = runCatching {
            val envelope = org.json.JSONObject(response.raw)
            val data = envelope.optJSONArray("data") ?: org.json.JSONArray()
            buildList(data.length()) {
                for (i in 0 until data.length()) {
                    val obj = data.optJSONObject(i) ?: continue
                    val id = obj.optString("package_id")
                    val fromVer = obj.optString("from_version")
                    val toVer = obj.optString("to_version")
                    val repoId = obj.optString("repo_id")
                    val displayName = state.catalog.firstOrNull { it.id == id }?.name ?: id
                    if (id.isNotBlank() && toVer.isNotBlank()) {
                        add(
                            UpdateItem(
                                id = id,
                                name = displayName,
                                currentVersion = fromVer,
                                availableVersion = toVer,
                                repositoryId = repoId,
                            ),
                        )
                    }
                }
            }
        }.getOrDefault(emptyList())

        _uiState.update { it.copy(updates = parsedUpdates) }
    }

    fun recoverEngine() {
        executeBridgeAction("Recovering interrupted transactions") {
            bridgeClient.recoverJson()
        }
    }

    fun verifyDatabaseIntegrity() {
        executeBridgeAction("Checking database integrity") {
            bridgeClient.integrityCheck()
        }
    }

    fun dismissTransactionState() {
        _uiState.update { it.copy(transactionState = TransactionState.Idle) }
    }

    private fun updateAndPersistSources(transform: (List<RepositorySource>) -> List<RepositorySource>) {
        var updated: List<RepositorySource> = emptyList()
        _uiState.update { state ->
            updated = transform(state.sources)
            state.copy(sources = updated)
        }
        sourceStore?.save(updated)
    }

    fun addSource(
        name: String,
        url: String,
        priority: Int,
        trustedRootPem: String = "",
    ) {
        val id = name.trim().lowercase().replace(Regex("[^a-z0-9-]+"), "-").trim('-')
        val trimmedUrl = url.trim()
        if (id.isEmpty() || trimmedUrl.isEmpty()) {
            _uiState.update {
                it.copy(
                    transactionState = TransactionState.Error(
                        "Repository name and URL are required.",
                    ),
                )
            }
            return
        }
        val newSource = RepositorySource(
            id = id,
            name = name.trim(),
            url = trimmedUrl,
            priority = priority,
            enabled = true,
            trustedRootPem = trustedRootPem.trim(),
        )
        updateAndPersistSources { sources -> sources.filterNot { it.id == id } + newSource }
        _uiState.update {
            it.copy(transactionState = TransactionState.Completed("Added repository ${newSource.name}"))
        }
    }

    fun toggleSourceEnabled(sourceId: String) {
        updateAndPersistSources { sources ->
            sources.map { source ->
                if (source.id == sourceId) source.copy(enabled = !source.enabled) else source
            }
        }
    }

    fun adjustSourcePriority(sourceId: String, delta: Int) {
        updateAndPersistSources { sources ->
            sources.map { source ->
                if (source.id == sourceId) {
                    source.copy(priority = (source.priority + delta).coerceAtLeast(1))
                } else {
                    source
                }
            }
        }
    }

    fun removeSource(sourceId: String) {
        updateAndPersistSources { sources -> sources.filterNot { it.id == sourceId } }
    }

    fun setPreserveConfigByDefault(preserve: Boolean) {
        _uiState.update { it.copy(preserveConfigByDefault = preserve) }
    }

    fun setBackgroundChecksEnabled(enabled: Boolean) {
        _uiState.update { it.copy(backgroundChecksEnabled = enabled) }
    }

    fun refreshCacheSize() {
        _uiState.update { it.copy(cacheSizeBytes = computeDirBytes(verifiedApkDir)) }
    }

    fun clearVerifiedCache() {
        val dir = verifiedApkDir
        if (dir == null || !dir.exists()) {
            _uiState.update {
                it.copy(
                    cacheSizeBytes = 0L,
                    transactionState = TransactionState.Completed("Cache is already empty."),
                )
            }
            return
        }
        val freed = computeDirBytes(dir)
        dir.listFiles()?.forEach { child ->
            child.deleteRecursively()
        }
        val remaining = computeDirBytes(dir)
        val msg = "Cleared cache (freed ${freed - remaining} bytes)."
        _uiState.update {
            it.copy(
                cacheSizeBytes = remaining,
                transactionState = TransactionState.Completed(msg),
                statusMessage = msg,
            )
        }
    }

    fun clearStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    private companion object {
        fun computeDirBytes(dir: File?): Long {
            if (dir == null || !dir.exists()) return 0L
            return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        }
    }
}
