// SPDX-License-Identifier: GPL-3.0-or-later

package org.depot.android.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import org.depot.android.data.model.BrowseInstallFilter
import org.depot.android.data.model.BrowseSortOrder
import org.depot.android.data.model.PackageSummary
import org.depot.android.data.model.RepositorySource

@Composable
fun BrowseScreen(
    query: String,
    searchHistory: List<String>,
    selectedCategory: String?,
    selectedTag: String?,
    selectedSort: BrowseSortOrder,
    selectedInstallFilter: BrowseInstallFilter,
    selectedRepoId: String?,
    categories: List<String>,
    tags: List<String>,
    sources: List<RepositorySource>,
    packages: List<PackageSummary>,
    hasConfiguredSources: Boolean,
    installedIds: Set<String>,
    onQueryChange: (String) -> Unit,
    onSearchSubmit: (String) -> Unit,
    onClearHistory: () -> Unit,
    onCategorySelect: (String?) -> Unit,
    onTagSelect: (String?) -> Unit,
    onSortSelect: (BrowseSortOrder) -> Unit,
    onInstallFilterSelect: (BrowseInstallFilter) -> Unit,
    onRepoSelect: (String?) -> Unit,
    onAddSourceClick: () -> Unit,
    onPackageClick: (PackageSummary) -> Unit,
    onInstallClick: (PackageSummary) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
    ) {
        Text(
            text = "Browse",
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.padding(top = 12.dp, bottom = 8.dp),
        )

        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier.fillMaxWidth(),
            leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { onQueryChange("") }) {
                        Icon(Icons.Outlined.Clear, contentDescription = "Clear search")
                    }
                }
            },
            placeholder = { Text("Search name, ID, author, or tags") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSearchSubmit(query) }),
        )

        if (searchHistory.isNotEmpty() && query.isEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                searchHistory.forEach { term ->
                    AssistChip(
                        onClick = {
                            onQueryChange(term)
                            onSearchSubmit(term)
                        },
                        label = { Text(term) },
                    )
                }
                TextButton(onClick = onClearHistory) {
                    Text("Clear history")
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            BrowseSortOrder.entries.forEach { order ->
                FilterChip(
                    selected = selectedSort == order,
                    onClick = { onSortSelect(order) },
                    label = { Text("Sort: ${order.label}") },
                )
            }
            BrowseInstallFilter.entries.forEach { filter ->
                if (filter != BrowseInstallFilter.ALL) {
                    FilterChip(
                        selected = selectedInstallFilter == filter,
                        onClick = {
                            onInstallFilterSelect(
                                if (selectedInstallFilter == filter) BrowseInstallFilter.ALL else filter,
                            )
                        },
                        label = { Text(filter.label) },
                    )
                }
            }
        }

        if (categories.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = selectedCategory == null,
                    onClick = { onCategorySelect(null) },
                    label = { Text("All") },
                )
                categories.forEach { category ->
                    FilterChip(
                        selected = selectedCategory == category,
                        onClick = { onCategorySelect(category) },
                        label = { Text(category.replaceFirstChar(Char::titlecase)) },
                    )
                }
            }
        }

        if (sources.size > 1) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = selectedRepoId == null,
                    onClick = { onRepoSelect(null) },
                    label = { Text("All repos") },
                )
                sources.forEach { source ->
                    FilterChip(
                        selected = selectedRepoId == source.id,
                        onClick = { onRepoSelect(source.id) },
                        label = { Text(source.name) },
                    )
                }
            }
        }

        if (tags.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(top = 4.dp, bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = selectedTag == null,
                    onClick = { onTagSelect(null) },
                    label = { Text("All tags") },
                )
                tags.forEach { tag ->
                    FilterChip(
                        selected = selectedTag == tag,
                        onClick = { onTagSelect(tag) },
                        label = { Text("#$tag") },
                    )
                }
            }
        }

        if (packages.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = if (!hasConfiguredSources) {
                            "No repositories configured yet.\nAdd a signed repository to browse packages."
                        } else {
                            "No packages match your current filters."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (!hasConfiguredSources) {
                        Button(onClick = onAddSourceClick) {
                            Text("Add source")
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 6.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(packages, key = { "${it.repositoryId}:${it.id}:${it.version}" }) { pkg ->
                    val isInstalled = pkg.id in installedIds
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onPackageClick(pkg) },
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(pkg.name, style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        text = "${pkg.version} • ${pkg.repositoryId}" +
                                            if (pkg.author.isNotBlank()) " • ${pkg.author}" else "",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                TextButton(onClick = { if (isInstalled) onPackageClick(pkg) else onInstallClick(pkg) }) {
                                    Text(if (isInstalled) "Details" else "Install")
                                }
                            }
                            if (pkg.summary.isNotBlank()) {
                                Text(
                                    text = pkg.summary,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(top = 4.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
