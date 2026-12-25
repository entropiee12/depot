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
import org.depot.android.data.bridge.DepotBridge
import org.depot.android.data.model.BridgeStatus
import org.depot.android.data.model.InstalledEntry
import org.depot.android.data.model.PackageSummary
import org.depot.android.data.model.PendingConfirmation
import org.depot.android.data.model.RepositorySource
import org.depot.android.data.model.TransactionState
import org.depot.android.data.model.UpdateItem

data class DepotUiState(
    val installed: List<InstalledEntry> = emptyList(),
    val browseQuery: String = "",
    val selectedCategory: String? = null,
    val selectedTag: String? = null,
    val catalog: List<PackageSummary> = emptyList(),
    val updates: List<UpdateItem> = emptyList(),
    val sources: List<RepositorySource> = emptyList(),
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
) : ViewModel() {

    private val _uiState = MutableStateFlow(DepotUiState())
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
                executePlan("Installing ${pending.pkg.name}") {
                    DepotBridge.planInstall(pending.pkg.id, pending.pkg.version)
                }
            }
            is PendingConfirmation.Update -> {
                executePlan("Updating ${pending.item.name}") {
                    DepotBridge.planInstall(pending.item.id, pending.item.availableVersion)
                }
            }
            is PendingConfirmation.UpdateAll -> {
                executePlan("Updating ${pending.items.size} package(s)") {
                    pending.items.joinToString("\n") {
                        DepotBridge.planInstall(it.id, it.availableVersion)
                    }
                }
            }
            is PendingConfirmation.Remove -> {
                executePlan("Removing ${pending.entry.name}") {
                    DepotBridge.planRemove(pending.entry.id)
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

    private fun executePlan(label: String, block: () -> String) {
        _uiState.update { it.copy(transactionState = TransactionState.InProgress(label)) }
        try {
            val result = block()
            _uiState.update {
                it.copy(
                    transactionState = TransactionState.Completed(result),
                    statusMessage = result,
                )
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

    fun dismissTransactionState() {
        _uiState.update { it.copy(transactionState = TransactionState.Idle) }
    }

    fun addSource(name: String, url: String, priority: Int) {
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
        )
        _uiState.update { state ->
            state.copy(
                sources = state.sources.filterNot { it.id == id } + newSource,
                transactionState = TransactionState.Completed("Added repository ${newSource.name}"),
            )
        }
    }

    fun toggleSourceEnabled(sourceId: String) {
        _uiState.update { state ->
            state.copy(
                sources = state.sources.map { source ->
                    if (source.id == sourceId) source.copy(enabled = !source.enabled) else source
                },
            )
        }
    }

    fun adjustSourcePriority(sourceId: String, delta: Int) {
        _uiState.update { state ->
            state.copy(
                sources = state.sources.map { source ->
                    if (source.id == sourceId) {
                        source.copy(priority = (source.priority + delta).coerceAtLeast(1))
                    } else {
                        source
                    }
                },
            )
        }
    }

    fun removeSource(sourceId: String) {
        _uiState.update { state ->
            state.copy(sources = state.sources.filterNot { it.id == sourceId })
        }
    }

    fun setPreserveConfigByDefault(preserve: Boolean) {
        _uiState.update { it.copy(preserveConfigByDefault = preserve) }
    }

    fun clearStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }
}
