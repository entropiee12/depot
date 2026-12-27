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
import org.depot.android.data.model.BrowseInstallFilter
import org.depot.android.data.model.BrowseSortOrder
import org.depot.android.data.model.InstallFlowState
import org.depot.android.data.model.InstallResult
import org.depot.android.data.model.InstalledEntry
import org.depot.android.data.model.InstalledFilter
import org.depot.android.data.model.PackageOrigin
import org.depot.android.data.model.PackageSummary
import org.depot.android.data.model.PendingConfirmation
import org.depot.android.data.model.RepoIndexParser
import org.depot.android.data.model.RepoType
import org.depot.android.data.model.RepositorySource
import org.depot.android.data.model.ThemeMode
import org.depot.android.data.model.TransactionRecord
import org.depot.android.data.model.TransactionState
import org.depot.android.data.model.UpdateItem
import org.depot.android.data.store.AppPreferences
import org.depot.android.data.store.DownloadItem
import org.depot.android.data.store.DownloadQueueStore
import org.depot.android.data.store.DownloadState
import org.depot.android.data.store.SettingsStore
import org.depot.android.data.store.SourceStore

data class DepotUiState(
    val installed: List<InstalledEntry> = emptyList(),
    val installedQuery: String = "",
    val installedFilter: InstalledFilter = InstalledFilter.ALL,
    val browseQuery: String = "",
    val selectedCategory: String? = null,
    val selectedTag: String? = null,
    val browseSort: BrowseSortOrder = BrowseSortOrder.NAME,
    val browseInstallFilter: BrowseInstallFilter = BrowseInstallFilter.ALL,
    val browseRepoFilter: String? = null,
    val catalog: List<PackageSummary> = emptyList(),
    val updates: List<UpdateItem> = emptyList(),
    val sources: List<RepositorySource> = emptyList(),
    val heldPackageIds: Set<String> = emptySet(),
    val prefs: AppPreferences = AppPreferences(),
    val cacheSizeBytes: Long = 0L,
    val bridgeStatus: BridgeStatus = DepotBridge.status(),
    val selectedPackage: PackageSummary? = null,
    val pendingConfirmation: PendingConfirmation? = null,
    val transactionState: TransactionState = TransactionState.Idle,
    val transactionHistory: List<TransactionRecord> = emptyList(),
    val downloads: List<DownloadItem> = emptyList(),
    val installFlowState: InstallFlowState = InstallFlowState.Idle,
    val openAddSourceRequested: Boolean = false,
    val statusMessage: String? = null,
) {
    val preserveConfigByDefault: Boolean get() = prefs.preserveConfigByDefault
    val backgroundChecksEnabled: Boolean get() = prefs.backgroundChecksEnabled

    val installedIds: Set<String>
        get() = installed.mapTo(mutableSetOf()) { it.id }

    val filteredInstalled: List<InstalledEntry>
        get() = filterInstalled(installed, installedQuery, installedFilter)

    val filteredCatalog: List<PackageSummary>
        get() = filterAndSortCatalog(
            catalog = catalog,
            query = browseQuery,
            category = selectedCategory,
            tag = selectedTag,
            repoFilter = browseRepoFilter,
            installFilter = browseInstallFilter,
            installedIds = installedIds,
            sortOrder = browseSort,
        )

    val visibleUpdates: List<UpdateItem>
        get() = updates.filterNot { it.id in prefs.ignoredUpdateIds }

    val ignoredUpdatesCount: Int
        get() = updates.count { it.id in prefs.ignoredUpdateIds }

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
        fun filterInstalled(
            installed: List<InstalledEntry>,
            query: String,
            filter: InstalledFilter,
        ): List<InstalledEntry> {
            val q = query.trim().lowercase()
            return installed.filter { entry ->
                val matchesFilter = when (filter) {
                    InstalledFilter.ALL -> true
                    InstalledFilter.USER -> !entry.isSystemApp
                    InstalledFilter.MANAGED -> entry.origin == PackageOrigin.DEPOT_ENGINE
                }
                val matchesQuery = q.isEmpty() ||
                    entry.name.lowercase().contains(q) ||
                    entry.id.lowercase().contains(q)
                matchesFilter && matchesQuery
            }
        }

        fun filterCatalog(
            catalog: List<PackageSummary>,
            query: String,
            category: String?,
            tag: String?,
        ): List<PackageSummary> = filterAndSortCatalog(
            catalog = catalog,
            query = query,
            category = category,
            tag = tag,
            repoFilter = null,
            installFilter = BrowseInstallFilter.ALL,
            installedIds = emptySet(),
            sortOrder = BrowseSortOrder.NAME,
        )

        fun filterAndSortCatalog(
            catalog: List<PackageSummary>,
            query: String,
            category: String?,
            tag: String?,
            repoFilter: String?,
            installFilter: BrowseInstallFilter,
            installedIds: Set<String>,
            sortOrder: BrowseSortOrder,
        ): List<PackageSummary> {
            val q = query.trim().lowercase()
            val filtered = catalog.filter { pkg ->
                val matchesCategory = category == null || pkg.primaryCategory == category
                val matchesTag = tag == null || pkg.tags.any { it.equals(tag, ignoreCase = true) }
                val matchesRepo = repoFilter == null || pkg.repositoryId == repoFilter
                val matchesInstall = when (installFilter) {
                    BrowseInstallFilter.ALL -> true
                    BrowseInstallFilter.INSTALLED -> pkg.id in installedIds
                    BrowseInstallFilter.NOT_INSTALLED -> pkg.id !in installedIds
                }
                val matchesQuery = q.isEmpty() ||
                    pkg.name.lowercase().contains(q) ||
                    pkg.id.lowercase().contains(q) ||
                    pkg.summary.lowercase().contains(q) ||
                    pkg.description.lowercase().contains(q) ||
                    pkg.author.lowercase().contains(q) ||
                    pkg.tags.any { it.lowercase().contains(q) }
                matchesCategory && matchesTag && matchesRepo && matchesInstall && matchesQuery
            }
            return when (sortOrder) {
                BrowseSortOrder.NAME -> filtered.sortedBy { it.name.lowercase() }
                BrowseSortOrder.VERSION -> filtered.sortedWith(
                    compareByDescending<PackageSummary> { it.version }.thenBy { it.name.lowercase() },
                )
                BrowseSortOrder.UPDATED -> filtered.sortedWith(
                    compareByDescending<PackageSummary> { it.updatedAt }.thenBy { it.name.lowercase() },
                )
            }
        }
    }
}

class DepotViewModel(
    private val apkDiscovery: ApkDiscovery? = null,
    private val sourceStore: SourceStore? = null,
    private val settingsStore: SettingsStore? = null,
    private val downloadQueueStore: DownloadQueueStore? = null,
    private val bridgeClient: BridgeClient = DepotBridge,
    private val verifiedApkDir: File? = null,
    private val apkInstallCallback: ((pkg: PackageSummary, localFile: File) -> Int)? = null,
    private val apkUninstallCallback: ((packageId: String) -> Unit)? = null,
    private val availableBytesProvider: ((File) -> Long)? = null,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) : ViewModel() {

    private var activeInstallPackageName: String? = null

    private val _uiState = MutableStateFlow(
        DepotUiState(
            sources = sourceStore?.load() ?: emptyList(),
            prefs = settingsStore?.load() ?: AppPreferences(),
            downloads = downloadQueueStore?.load() ?: emptyList(),
            cacheSizeBytes = computeDirBytes(verifiedApkDir),
            bridgeStatus = bridgeClient.status(),
        ),
    )
    val uiState: StateFlow<DepotUiState> = _uiState.asStateFlow()

    private fun updateDownloads(transform: (List<DownloadItem>) -> List<DownloadItem>) {
        var updated: List<DownloadItem> = emptyList()
        _uiState.update { state ->
            updated = transform(state.downloads)
            state.copy(downloads = updated)
        }
        downloadQueueStore?.save(updated)
    }

    fun enqueueDownload(pkg: PackageSummary): Boolean {
        val item = DownloadItem(
            id = "${pkg.repositoryId}:${pkg.id}:${pkg.version}",
            packageId = pkg.id,
            name = pkg.name,
            version = pkg.version,
            repositoryId = pkg.repositoryId,
            targetPath = pkg.apkTargetPath,
            state = DownloadState.QUEUED,
            totalBytes = pkg.sizeBytes,
            updatedAtMs = clockMs(),
        )
        val before = _uiState.value.downloads.size
        updateDownloads { DownloadQueueStore.enqueueUnique(it, item) }
        return _uiState.value.downloads.size > before
    }

    fun cancelDownload(downloadId: String) {
        updateDownloads { list ->
            list.map {
                if (it.id == downloadId && it.state.isActive) {
                    it.copy(state = DownloadState.CANCELLED, updatedAtMs = clockMs())
                } else {
                    it
                }
            }
        }
    }

    fun retryDownload(downloadId: String) {
        updateDownloads { list ->
            list.map {
                if (it.id == downloadId && (it.state == DownloadState.FAILED || it.state == DownloadState.CANCELLED)) {
                    it.copy(state = DownloadState.QUEUED, error = "", updatedAtMs = clockMs())
                } else {
                    it
                }
            }
        }
    }

    fun clearFinishedDownloads() {
        updateDownloads { list -> list.filter { it.state.isActive } }
    }

    private fun hasEnoughDiskSpace(outDir: File, expectedBytes: Long): Boolean {
        if (expectedBytes <= 0L) return true
        val provider = availableBytesProvider ?: { dir ->
            runCatching { android.os.StatFs(dir.absolutePath).availableBytes }.getOrDefault(Long.MAX_VALUE)
        }
        val required = expectedBytes + 16L * 1024L * 1024L
        return provider(outDir) >= required
    }

    private fun recordHistory(action: String, outcome: String, detail: String) {
        val entry = TransactionRecord(
            timestampMs = clockMs(),
            action = action,
            outcome = outcome,
            detail = detail,
        )
        _uiState.update { state ->
            state.copy(transactionHistory = (listOf(entry) + state.transactionHistory).take(MAX_HISTORY))
        }
    }

    private fun updatePrefs(transform: (AppPreferences) -> AppPreferences) {
        var updated = _uiState.value.prefs
        _uiState.update { state ->
            updated = transform(state.prefs)
            state.copy(prefs = updated)
        }
        settingsStore?.save(updated)
    }

    fun clearTransactionHistory() {
        _uiState.update { it.copy(transactionHistory = emptyList()) }
    }

    fun refreshInstalled() {
        val discovery = apkDiscovery ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val entries = discovery.listLaunchableApps()
            _uiState.update { it.copy(installed = entries) }
        }
    }

    fun updateInstalledQuery(query: String) {
        _uiState.update { it.copy(installedQuery = query) }
    }

    fun selectInstalledFilter(filter: InstalledFilter) {
        _uiState.update { it.copy(installedFilter = filter) }
    }

    fun updateBrowseQuery(query: String) {
        _uiState.update { it.copy(browseQuery = query) }
    }

    fun recordSearchQuery(query: String) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return
        updatePrefs { prefs ->
            val deduped = (listOf(trimmed) + prefs.searchHistory.filterNot {
                it.equals(trimmed, ignoreCase = true)
            }).take(SettingsStore.MAX_SEARCH_HISTORY)
            prefs.copy(searchHistory = deduped)
        }
    }

    fun clearSearchHistory() {
        updatePrefs { it.copy(searchHistory = emptyList()) }
    }

    fun selectCategory(category: String?) {
        _uiState.update { it.copy(selectedCategory = category, selectedTag = null) }
    }

    fun selectTag(tag: String?) {
        _uiState.update { it.copy(selectedTag = tag) }
    }

    fun selectBrowseSort(sortOrder: BrowseSortOrder) {
        _uiState.update { it.copy(browseSort = sortOrder) }
    }

    fun selectBrowseInstallFilter(filter: BrowseInstallFilter) {
        _uiState.update { it.copy(browseInstallFilter = filter) }
    }

    fun selectBrowseRepoFilter(repoId: String?) {
        _uiState.update { it.copy(browseRepoFilter = repoId) }
    }

    fun requestOpenAddSource() {
        _uiState.update { it.copy(openAddSourceRequested = true) }
    }

    fun consumeOpenAddSource() {
        _uiState.update { it.copy(openAddSourceRequested = false) }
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
                        val msg = "Opened Android uninstall confirmation for ${pending.entry.name}"
                        recordHistory("Remove ${pending.entry.name}", "prompted", pending.entry.id)
                        _uiState.update {
                            it.copy(transactionState = TransactionState.Completed(msg))
                        }
                    } catch (t: Throwable) {
                        val msg = t.message ?: "Unable to launch uninstall prompt"
                        recordHistory("Remove ${pending.entry.name}", "error", msg)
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
                val msg = "Removed repository ${pending.source.name}"
                recordHistory("Remove source", "ok", pending.source.name)
                _uiState.update {
                    it.copy(transactionState = TransactionState.Completed(msg))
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
            recordHistory("Update all", "ok", msg)
            _uiState.update {
                it.copy(transactionState = TransactionState.Completed(msg), statusMessage = msg)
            }
        } else {
            val msg = errors.joinToString("; ")
            recordHistory("Update all", "error", msg)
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
                recordHistory(label, "ok", response.raw)
                _uiState.update {
                    it.copy(
                        transactionState = TransactionState.Completed(response.raw),
                        statusMessage = response.raw,
                    )
                }
            } else {
                val message = response.error ?: "Operation failed"
                recordHistory(label, "error", message)
                _uiState.update {
                    it.copy(
                        transactionState = TransactionState.Error(message),
                        statusMessage = message,
                    )
                }
            }
        } catch (t: Throwable) {
            val message = t.message ?: "Operation failed"
            recordHistory(label, "error", message)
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

    fun fetchRepoIndex(
        source: RepositorySource,
        indexTargetPath: String = "index.json",
        fdroidIndexJson: String = "",
    ) {
        if (!RepositorySource.isAllowedUrl(source.url)) {
            val message = "Only https:// or file:// repository URLs are allowed."
            recordHistory("Sync ${source.name}", "error", message)
            _uiState.update {
                it.copy(
                    transactionState = TransactionState.Error(message),
                    statusMessage = message,
                )
            }
            return
        }
        val base = source.url.trimEnd('/')
        _uiState.update { it.copy(transactionState = TransactionState.InProgress("Syncing ${source.name}")) }
        try {
            val rawResponse = if (source.repoType == RepoType.FDROID) {
                bridgeClient.fetchFdroidIndexJson(
                    repoId = source.id,
                    repoUrl = base,
                    indexJson = fdroidIndexJson,
                )
            } else {
                bridgeClient.fetchRepoIndexJson(
                    repoId = source.id,
                    metadataBaseUrl = "$base/metadata",
                    targetsBaseUrl = "$base/targets",
                    trustedRootJson = source.trustedRootPem,
                    indexTargetPath = indexTargetPath,
                )
            }
            val response = BridgeResponse.parse(rawResponse)
            if (!response.ok) {
                val message = response.error ?: "Repository verification failed"
                recordHistory("Sync ${source.name}", "error", message)
                _uiState.update {
                    it.copy(
                        transactionState = TransactionState.Error(message),
                        statusMessage = message,
                    )
                }
                return
            }
            val parsed = RepoIndexParser.parsePackages(response.raw, source.id)
            val refreshedAt = clockMs()
            updateAndPersistSources { sources ->
                sources.map {
                    if (it.id == source.id) {
                        it.copy(lastRefreshedMs = refreshedAt, packageCount = parsed.size)
                    } else {
                        it
                    }
                }
            }
            val msg = "Synced ${parsed.size} package(s) from ${source.name}"
            recordHistory("Sync ${source.name}", "ok", msg)
            _uiState.update { state ->
                val remaining = state.catalog.filterNot { it.repositoryId == source.id }
                state.copy(
                    catalog = remaining + parsed,
                    transactionState = TransactionState.Completed(msg),
                    statusMessage = msg,
                )
            }
        } catch (t: Throwable) {
            val message = t.message ?: "Repository sync failed"
            recordHistory("Sync ${source.name}", "error", message)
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
            recordHistory("Install ${pkg.name}", "error", msg)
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
            recordHistory("Install ${pkg.name}", "error", msg)
            _uiState.update {
                it.copy(
                    installFlowState = InstallFlowState.Failed(pkg.name, msg),
                    transactionState = TransactionState.Error(msg),
                    statusMessage = msg,
                )
            }
            return
        }
        if (!hasEnoughDiskSpace(outDir, pkg.sizeBytes)) {
            val msg = "Not enough free storage to download ${pkg.name}."
            recordHistory("Install ${pkg.name}", "error", msg)
            _uiState.update {
                it.copy(
                    installFlowState = InstallFlowState.Failed(pkg.name, msg),
                    transactionState = TransactionState.Error(msg),
                    statusMessage = msg,
                )
            }
            return
        }

        val dlId = "${pkg.repositoryId}:${pkg.id}:${pkg.version}"
        enqueueDownload(pkg)
        updateDownloads { list ->
            list.map {
                if (it.id == dlId) it.copy(state = DownloadState.DOWNLOADING, updatedAtMs = clockMs()) else it
            }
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
                recordHistory("Install ${pkg.name}", "error", message)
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
            recordHistory("Install ${pkg.name}", "error", message)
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
                recordHistory("Install $name", "ok", msg)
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
                    recordHistory("Install $pkgName", "cancelled", msg)
                    _uiState.update {
                        it.copy(
                            installFlowState = InstallFlowState.Cancelled(pkgName),
                            transactionState = TransactionState.Completed(msg),
                            statusMessage = msg,
                        )
                    }
                } else {
                    val msg = result.message.ifBlank { "Installation failed (status ${result.status})" }
                    recordHistory("Install $pkgName", "error", msg)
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

    fun syncAllEnabledSources() {
        val enabled = _uiState.value.orderedSources
        if (enabled.isEmpty()) return
        for (source in enabled) {
            fetchRepoIndex(source)
        }
        computeUpgrades()
    }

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
            recordHistory("Check updates", "error", msg)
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
        repoType: RepoType = RepoType.DEPOT,
    ): String? {
        val id = name.trim().lowercase().replace(Regex("[^a-z0-9-]+"), "-").trim('-')
        val trimmedUrl = url.trim()
        if (id.isEmpty() || trimmedUrl.isEmpty()) {
            val msg = "Repository name and URL are required."
            _uiState.update { it.copy(transactionState = TransactionState.Error(msg)) }
            return msg
        }
        if (!RepositorySource.isAllowedUrl(trimmedUrl)) {
            val msg = "Only https:// or file:// repository URLs are allowed."
            _uiState.update { it.copy(transactionState = TransactionState.Error(msg)) }
            return msg
        }
        val normalizedUrl = trimmedUrl.trimEnd('/').lowercase()
        val existing = _uiState.value.sources
        if (existing.any { it.id.equals(id, ignoreCase = true) || it.url.trimEnd('/').lowercase() == normalizedUrl }) {
            val msg = "A repository with this name or URL already exists."
            _uiState.update { it.copy(transactionState = TransactionState.Error(msg)) }
            return msg
        }
        val newSource = RepositorySource(
            id = id,
            name = name.trim(),
            url = trimmedUrl,
            priority = priority.coerceAtLeast(1),
            enabled = true,
            trustedRootPem = trustedRootPem.trim(),
            repoType = repoType,
        )
        updateAndPersistSources { sources -> sources + newSource }
        val msg = "Added repository ${newSource.name}"
        recordHistory("Add source", "ok", "${newSource.name} (${repoType.label})")
        _uiState.update {
            it.copy(transactionState = TransactionState.Completed(msg), statusMessage = msg)
        }
        return null
    }

    fun exportSourcesJson(): String =
        SourceStore.exportNonSensitiveJson(_uiState.value.sources)

    fun importSourcesJson(json: String): String {
        return try {
            val added = SourceStore.importNonSensitiveJson(json, _uiState.value.sources)
            if (added.isEmpty()) {
                val msg = "No new valid repositories found to import."
                _uiState.update { it.copy(statusMessage = msg) }
                msg
            } else {
                updateAndPersistSources { it + added }
                val msg = "Imported ${added.size} repository(ies)."
                recordHistory("Import sources", "ok", msg)
                _uiState.update {
                    it.copy(transactionState = TransactionState.Completed(msg), statusMessage = msg)
                }
                msg
            }
        } catch (t: Throwable) {
            val msg = "Invalid repository JSON: ${t.message ?: "parse error"}"
            recordHistory("Import sources", "error", msg)
            _uiState.update { it.copy(transactionState = TransactionState.Error(msg), statusMessage = msg) }
            msg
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

    fun setThemeMode(mode: ThemeMode) {
        updatePrefs { it.copy(themeMode = mode) }
    }

    fun setDynamicColor(enabled: Boolean) {
        updatePrefs { it.copy(dynamicColor = enabled) }
    }

    fun setPreserveConfigByDefault(preserve: Boolean) {
        updatePrefs { it.copy(preserveConfigByDefault = preserve) }
    }

    fun setAllowOptionalDeps(allow: Boolean) {
        updatePrefs { it.copy(allowOptionalDeps = allow) }
    }

    fun setBackgroundChecksEnabled(enabled: Boolean) {
        updatePrefs { it.copy(backgroundChecksEnabled = enabled) }
    }

    fun setCheckIntervalHours(hours: Int) {
        updatePrefs { it.copy(checkIntervalHours = hours.coerceIn(1, 168)) }
    }

    fun setWifiOnlyChecks(wifiOnly: Boolean) {
        updatePrefs { it.copy(wifiOnlyChecks = wifiOnly) }
    }

    fun setNotificationsEnabled(enabled: Boolean) {
        updatePrefs { it.copy(notificationsEnabled = enabled) }
    }

    fun toggleIgnoreUpdate(packageId: String) {
        updatePrefs { prefs ->
            val updated = if (packageId in prefs.ignoredUpdateIds) {
                prefs.ignoredUpdateIds - packageId
            } else {
                prefs.ignoredUpdateIds + packageId
            }
            prefs.copy(ignoredUpdateIds = updated)
        }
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
        recordHistory("Clear cache", "ok", msg)
        _uiState.update {
            it.copy(
                cacheSizeBytes = remaining,
                transactionState = TransactionState.Completed(msg),
                statusMessage = msg,
            )
        }
    }

    fun buildSanitizedDiagnostics(): String {
        val s = _uiState.value
        return buildString {
            appendLine("Depot Diagnostics (sanitized)")
            appendLine("engine_version: ${s.bridgeStatus.engineVersion}")
            appendLine("native_loaded: ${s.bridgeStatus.nativeLoaded}")
            appendLine("distribution: ${s.bridgeStatus.distributionMode}")
            appendLine("supported_abis: ${s.bridgeStatus.supportedAbis.joinToString(",")}")
            appendLine("installed_count: ${s.installed.size}")
            appendLine("catalog_count: ${s.catalog.size}")
            appendLine("updates_visible: ${s.visibleUpdates.size}")
            appendLine("updates_ignored: ${s.ignoredUpdatesCount}")
            appendLine("sources_total: ${s.sources.size}")
            appendLine("sources_enabled: ${s.sources.count { it.enabled }}")
            appendLine("cache_bytes: ${s.cacheSizeBytes}")
            appendLine("theme_mode: ${s.prefs.themeMode.name}")
            appendLine("background_checks: ${s.prefs.backgroundChecksEnabled}")
            appendLine("wifi_only_checks: ${s.prefs.wifiOnlyChecks}")
            appendLine("preserve_config: ${s.prefs.preserveConfigByDefault}")
            appendLine("recent_transactions: ${s.transactionHistory.size}")
        }
    }

    fun clearStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    private companion object {
        const val MAX_HISTORY = 50

        fun computeDirBytes(dir: File?): Long {
            if (dir == null || !dir.exists()) return 0L
            return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        }
    }
}
