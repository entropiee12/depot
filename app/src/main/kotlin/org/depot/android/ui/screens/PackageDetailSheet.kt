// SPDX-License-Identifier: GPL-3.0-or-later

package org.depot.android.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import org.depot.android.data.model.InstallFlowState
import org.depot.android.data.model.InstalledEntry
import org.depot.android.data.model.PackageSummary

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PackageDetailSheet(
    pkg: PackageSummary,
    installedEntry: InstalledEntry?,
    hasUpdate: Boolean,
    installFlowState: InstallFlowState,
    onDismiss: () -> Unit,
    onInstall: () -> Unit,
    onUpdate: () -> Unit,
    onOpen: () -> Unit,
    onRemove: () -> Unit,
    onCancelInstall: () -> Unit,
) {
    val context = LocalContext.current
    var showAdvanced by remember { mutableStateOf(false) }

    val isThisInstalling = when (installFlowState) {
        is InstallFlowState.Downloading -> installFlowState.packageName == pkg.name
        is InstallFlowState.AwaitingUserConfirmation -> installFlowState.packageName == pkg.name
        else -> false
    }
    val isThisFailed = installFlowState is InstallFlowState.Failed && installFlowState.packageName == pkg.name

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(pkg.name, style = MaterialTheme.typography.titleLarge)
                    if (pkg.author.isNotBlank()) {
                        Text(
                            pkg.author,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                IconButton(
                    onClick = {
                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(
                                Intent.EXTRA_TEXT,
                                "${pkg.name} (${pkg.id}) ${pkg.version}" +
                                    if (pkg.homepage.startsWith("https://")) "\n${pkg.homepage}" else "",
                            )
                        }
                        runCatching {
                            context.startActivity(Intent.createChooser(shareIntent, "Share ${pkg.name}"))
                        }
                    },
                ) {
                    Icon(Icons.Outlined.Share, contentDescription = "Share")
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (pkg.sha256.isNotBlank()) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = MaterialTheme.shapes.small,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Outlined.VerifiedUser,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                            Text(
                                "Verified repository metadata",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        }
                    }
                }

                if (pkg.description.isNotBlank()) {
                    Text(pkg.description, style = MaterialTheme.typography.bodyMedium)
                }

                DetailRow(
                    label = "Version",
                    value = if (installedEntry != null) {
                        "Installed ${installedEntry.versionName} • Available ${pkg.version}"
                    } else {
                        pkg.version
                    },
                )
                if (pkg.sizeBytes > 0L) {
                    DetailRow("Size", formatBytes(pkg.sizeBytes))
                }
                DetailRow("Repository", pkg.repositoryId)
                if (pkg.license.isNotBlank() && pkg.license != "Unknown") {
                    DetailRow("License", pkg.license)
                }
                if (pkg.architectures.isNotEmpty()) {
                    DetailRow("Architectures", pkg.architectures.joinToString(", "))
                }

                val safeHomepage = pkg.homepage.takeIf { it.startsWith("https://") }
                val safeSource = pkg.sourceUrl.takeIf { it.startsWith("https://") }
                if (safeHomepage != null || safeSource != null) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (safeHomepage != null) {
                            AssistChip(
                                onClick = {
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(safeHomepage)))
                                    }
                                },
                                label = { Text("Homepage") },
                            )
                        }
                        if (safeSource != null) {
                            AssistChip(
                                onClick = {
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(safeSource)))
                                    }
                                },
                                label = { Text("Source code") },
                            )
                        }
                    }
                }

                if (pkg.changelog.isNotBlank()) {
                    HorizontalDivider()
                    Text("What's new", style = MaterialTheme.typography.titleSmall)
                    Text(pkg.changelog, style = MaterialTheme.typography.bodySmall)
                }

                if (pkg.screenshots.isNotEmpty()) {
                    HorizontalDivider()
                    Text(
                        "Screenshots (${pkg.screenshots.size})",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        pkg.screenshots.joinToString("\n"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                if (pkg.dependencies.isNotEmpty()) {
                    HorizontalDivider()
                    DetailRow("Dependencies", pkg.dependencies.joinToString(", "))
                }
                if (pkg.conflicts.isNotEmpty()) {
                    DetailRow("Conflicts", pkg.conflicts.joinToString(", "))
                }

                HorizontalDivider()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Advanced metadata", style = MaterialTheme.typography.labelLarge)
                    IconButton(onClick = { showAdvanced = !showAdvanced }) {
                        Icon(
                            imageVector = if (showAdvanced) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                            contentDescription = "Toggle advanced metadata",
                        )
                    }
                }
                if (showAdvanced) {
                    DetailRow("Package ID", pkg.id)
                    DetailRow("Category", pkg.primaryCategory)
                    if (pkg.tags.isNotEmpty()) {
                        DetailRow("Tags", pkg.tags.joinToString(", "))
                    }
                    if (pkg.apkTargetPath.isNotBlank()) {
                        DetailRow("Target path", pkg.apkTargetPath)
                    }
                    if (pkg.sha256.isNotBlank()) {
                        DetailRow("SHA-256", pkg.sha256)
                    }
                }

                if (installedEntry != null && !installedEntry.isSystemApp && installedEntry.id != context.packageName) {
                    OutlinedButton(
                        onClick = onRemove,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Remove")
                    }
                }
            }
        },
        confirmButton = {
            when {
                isThisInstalling -> Button(onClick = onCancelInstall) {
                    Text("Cancel")
                }
                isThisFailed -> Button(onClick = onInstall) {
                    Text("Retry")
                }
                installedEntry != null && hasUpdate -> Button(onClick = onUpdate) {
                    Text("Update")
                }
                installedEntry != null -> Button(onClick = onOpen) {
                    Text("Open")
                }
                else -> Button(onClick = onInstall) {
                    Text("Install")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        },
    )
}

@Composable
private fun DetailRow(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(value, style = MaterialTheme.typography.bodySmall)
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1_048_576L -> "%.1f MB".format(bytes / 1_048_576.0)
    bytes >= 1_024L -> "%.1f KB".format(bytes / 1_024.0)
    else -> "$bytes B"
}
