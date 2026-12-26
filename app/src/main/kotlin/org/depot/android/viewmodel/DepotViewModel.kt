// SPDX-License-Identifier: GPL-3.0-or-later

package org.depot.android.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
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
import org.depot.android.data.model.InstalledEntry
import org.depot.android.data.model.PackageSummary
import org.depot.android.data.model.PendingConfirmation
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
    val bridgeStatus: BridgeStatus = DepotBridge.status(),
    val selectedPackage: PackageSummary? = null,
    val pendingConfirmation: PendingConfirmation? = null,
    val transactionState: TransactionState = TransactionState.Idle,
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
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        DepotUiState(
            sources = sourceStore?.load() ?: emptyList(),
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
                executeBridgeAction("Installing ${pending.pkg.name}") {
                    bridgeClient.planInstall(pending.pkg.id, pending.pkg.version)
                }
            }
            is PendingConfirmation.Update -> {
                executeBridgeAction("Updating ${pending.item.name}") {
                    bridgeClient.planInstall(pending.item.id, pending.item.availableVersion)
                }
            }
            is PendingConfirmation.UpdateAll -> {
                executeBatchInstall(pending.items)
            }
            is PendingConfirmation.Remove -> {
                executeBridgeAction("Removing ${pending.entry.name}") {
                    bridgeClient.planRemove(pending.entry.id)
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

    fun syncSource(source: RepositorySource) {
        val base = source.url.trimEnd('/')
        executeBridgeAction("Syncing ${source.name}") {
            bridgeClient.syncRepoJson(
                repoId = source.id,
                metadataBaseUrl = "$base/metadata",
                targetsBaseUrl = "$base/targets",
                trustedRootJson = source.trustedRootPem,
            )
        }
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

    fun clearStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }
}
