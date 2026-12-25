// SPDX-License-Identifier: GPL-3.0-or-later

package org.depot.android.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.depot.android.data.model.PackageSummary

@Composable
fun BrowseScreen(
    query: String,
    selectedCategory: String?,
    selectedTag: String?,
    categories: List<String>,
    tags: List<String>,
    packages: List<PackageSummary>,
    onQueryChange: (String) -> Unit,
    onCategorySelect: (String?) -> Unit,
    onTagSelect: (String?) -> Unit,
    onPackageClick: (PackageSummary) -> Unit,
    onInstallClick: (PackageSummary) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Browse", style = MaterialTheme.typography.headlineSmall)

        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            label = { Text("Search packages or tags") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        if (categories.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    FilterChip(
                        selected = selectedCategory == null,
                        onClick = { onCategorySelect(null) },
                        label = { Text("All") },
                    )
                }
                items(categories) { category ->
                    FilterChip(
                        selected = selectedCategory == category,
                        onClick = {
                            onCategorySelect(if (selectedCategory == category) null else category)
                        },
                        label = { Text(category) },
                    )
                }
            }
        }

        if (tags.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(tags) { tag ->
                    FilterChip(
                        selected = selectedTag == tag,
                        onClick = {
                            onTagSelect(if (selectedTag == tag) null else tag)
                        },
                        label = { Text("#$tag") },
                    )
                }
            }
        }

        if (packages.isEmpty()) {
            Text(
                "Add a repository in Sources and refresh metadata to browse packages.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(packages, key = { "${it.repositoryId}:${it.id}" }) { pkg ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onPackageClick(pkg) },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(pkg.name, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "${pkg.id} • ${pkg.version} • ${pkg.primaryCategory}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(pkg.summary, style = MaterialTheme.typography.bodyMedium)
                            }
                            Button(onClick = { onInstallClick(pkg) }) {
                                Text("Install")
                            }
                        }
                    }
                }
            }
        }
    }
}
