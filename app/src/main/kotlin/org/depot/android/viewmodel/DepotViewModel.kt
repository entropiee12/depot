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
import org.depot.android.data.model.RepositorySource
import org.depot.android.data.model.UpdateItem

data class DepotUiState(
    val installed: List<InstalledEntry> = emptyList(),
    val browseQuery: String = "",
    val selectedCategory: String? = null,
    val catalog: List<PackageSummary> = emptyList(),
    val updates: List<UpdateItem> = emptyList(),
    val sources: List<RepositorySource> = emptyList(),
    val preserveConfigByDefault: Boolean = true,
    val bridgeStatus: BridgeStatus = DepotBridge.status(),
    val statusMessage: String? = null,
) {
    val filteredCatalog: List<PackageSummary>
        get() = catalog.filter { pkg ->
            val matchesCategory = selectedCategory == null || pkg.primaryCategory == selectedCategory
            val q = browseQuery.trim().lowercase()
            val matchesQuery = q.isEmpty() ||
                pkg.name.lowercase().contains(q) ||
                pkg.id.lowercase().contains(q) ||
                pkg.tags.any { it.lowercase().contains(q) }
            matchesCategory && matchesQuery
        }

    val categories: List<String>
        get() = catalog.map { it.primaryCategory }.distinct().sorted()

    val orderedSources: List<RepositorySource>
        get() = RepositorySource.orderedEnabled(sources)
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
        _uiState.update { it.copy(selectedCategory = category) }
    }

    fun addSource(name: String, url: String, priority: Int) {
        val id = name.trim().lowercase().replace(Regex("[^a-z0-9-]+"), "-").trim('-')
        if (id.isEmpty() || url.isBlank()) return
        val newSource = RepositorySource(
            id = id,
            name = name.trim(),
            url = url.trim(),
            priority = priority,
            enabled = true,
        )
        _uiState.update { state ->
            state.copy(sources = state.sources + newSource)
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

    fun removeSource(sourceId: String) {
        _uiState.update { state ->
            state.copy(sources = state.sources.filterNot { it.id == sourceId })
        }
    }

    fun setPreserveConfigByDefault(preserve: Boolean) {
        _uiState.update { it.copy(preserveConfigByDefault = preserve) }
    }

    fun requestInstallPlan(packageId: String, version: String) {
        val result = DepotBridge.planInstall(packageId, version)
        _uiState.update { it.copy(statusMessage = result) }
    }

    fun requestRemovePlan(packageId: String) {
        val result = DepotBridge.planRemove(packageId)
        _uiState.update { it.copy(statusMessage = result) }
    }

    fun clearStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }
}
