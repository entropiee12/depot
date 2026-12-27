// SPDX-License-Identifier: GPL-3.0-or-later

package org.depot.android.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date
import org.depot.android.data.model.RepoType
import org.depot.android.data.model.RepositorySource

@Composable
fun SourcesScreen(
    sources: List<RepositorySource>,
    openAddDialogRequested: Boolean,
    onAddDialogRequestConsumed: () -> Unit,
    onAddSource: (name: String, url: String, priority: Int, trustedRoot: String, repoType: RepoType) -> String?,
    onRefreshAll: () -> Unit,
    onSyncSource: (RepositorySource) -> Unit,
    onToggleEnabled: (String) -> Unit,
    onMovePriority: (String, Int) -> Unit,
    onRemoveSource: (RepositorySource) -> Unit,
    onExportJson: () -> String,
    onImportJson: (String) -> String,
) {
    val context = LocalContext.current
    var showAddDialog by remember { mutableStateOf(false) }
    var showImportDialog by remember { mutableStateOf(false) }
    var importText by remember { mutableStateOf("") }
    var importFeedback by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(openAddDialogRequested) {
        if (openAddDialogRequested) {
            showAddDialog = true
            onAddDialogRequestConsumed()
        }
    }

    if (showAddDialog) {
        AddRepositoryDialog(
            onDismiss = { showAddDialog = false },
            onConfirm = { name, url, priority, trustedRoot, repoType ->
                val error = onAddSource(name, url, priority, trustedRoot, repoType)
                if (error == null) {
                    showAddDialog = false
                }
                error
            },
        )
    }

    if (showImportDialog) {
        AlertDialog(
            onDismissRequest = { showImportDialog = false },
            title = { Text("Import / Export repositories") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Exports omit private keys and trust roots. Only https:// and file:// URLs are imported.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(
                        onClick = {
                            val json = onExportJson()
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            clipboard?.setPrimaryClip(ClipData.newPlainText("Depot repositories", json))
                            importFeedback = "Exported ${sources.size} repository(ies) to clipboard."
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Copy non-sensitive JSON")
                    }
                    OutlinedTextField(
                        value = importText,
                        onValueChange = { importText = it },
                        label = { Text("Paste repository JSON") },
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    importFeedback?.let {
                        Text(it, style = MaterialTheme.typography.labelSmall)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        importFeedback = onImportJson(importText)
                    },
                ) {
                    Text("Import")
                }
            },
            dismissButton = {
                TextButton(onClick = { showImportDialog = false }) {
                    Text("Close")
                }
            },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Sources",
                style = MaterialTheme.typography.headlineSmall,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onRefreshAll) {
                    Icon(Icons.Outlined.Refresh, contentDescription = "Refresh all sources")
                }
                TextButton(onClick = {
                    importFeedback = null
                    showImportDialog = true
                }) {
                    Text("Import")
                }
                Button(onClick = { showAddDialog = true }) {
                    Icon(Icons.Outlined.Add, contentDescription = null)
                    Text("Add")
                }
            }
        }

        if (sources.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "No repositories added yet.",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = "Add a signed Depot or F-Droid repository over HTTPS.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(onClick = { showAddDialog = true }) {
                        Text("+ Add repository")
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(
                    sources.sortedWith(compareBy<RepositorySource> { it.priority }.thenBy { it.id }),
                    key = { it.id },
                ) { source ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(source.name, style = MaterialTheme.typography.titleMedium)
                                        Surface(
                                            color = MaterialTheme.colorScheme.surfaceVariant,
                                            shape = MaterialTheme.shapes.extraSmall,
                                        ) {
                                            Text(
                                                source.repoType.label,
                                                style = MaterialTheme.typography.labelSmall,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                            )
                                        }
                                    }
                                    Text(
                                        text = source.url,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    val refreshedText = if (source.lastRefreshedMs > 0L) {
                                        DateFormat.getDateTimeInstance(
                                            DateFormat.SHORT,
                                            DateFormat.SHORT,
                                        ).format(Date(source.lastRefreshedMs))
                                    } else {
                                        "Never"
                                    }
                                    Text(
                                        text = "Priority ${source.priority} • ${source.packageCount} pkg • Updated $refreshedText",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Switch(
                                    checked = source.enabled,
                                    onCheckedChange = { onToggleEnabled(source.id) },
                                )
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 4.dp),
                                horizontalArrangement = Arrangement.End,
                            ) {
                                TextButton(onClick = { onSyncSource(source) }) {
                                    Text("Refresh")
                                }
                                TextButton(onClick = { onMovePriority(source.id, -10) }) {
                                    Text("Higher")
                                }
                                TextButton(onClick = { onMovePriority(source.id, 10) }) {
                                    Text("Lower")
                                }
                                TextButton(onClick = { onRemoveSource(source) }) {
                                    Text("Remove")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AddRepositoryDialog(
    onDismiss: () -> Unit,
    onConfirm: (name: String, url: String, priority: Int, trustedRoot: String, repoType: RepoType) -> String?,
) {
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var priority by remember { mutableStateOf("100") }
    var trustedRoot by remember { mutableStateOf("") }
    var repoType by remember { mutableStateOf(RepoType.DEPOT) }
    var errorText by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add repository") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RepoType.entries.forEach { type ->
                        FilterChip(
                            selected = repoType == type,
                            onClick = { repoType = type },
                            label = { Text(type.label) },
                        )
                    }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it
                        errorText = null
                    },
                    label = { Text("Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = {
                        url = it
                        errorText = null
                    },
                    label = { Text("URL (https://...)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = priority,
                    onValueChange = { priority = it.filter(Char::isDigit) },
                    label = { Text("Priority (lower = preferred)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = trustedRoot,
                    onValueChange = { trustedRoot = it },
                    label = { Text("Trusted root / fingerprint (optional)") },
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
                errorText?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val parsedPriority = priority.toIntOrNull() ?: 100
                    errorText = onConfirm(name, url, parsedPriority, trustedRoot, repoType)
                },
            ) {
                Text("Add")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}
