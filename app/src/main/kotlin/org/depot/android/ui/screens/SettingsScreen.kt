// SPDX-License-Identifier: GPL-3.0-or-later

package org.depot.android.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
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
import java.text.DateFormat
import java.util.Date
import org.depot.android.data.model.BridgeStatus
import org.depot.android.data.model.ThemeMode
import org.depot.android.data.model.TransactionRecord
import org.depot.android.data.store.AppPreferences

@Composable
fun SettingsScreen(
    prefs: AppPreferences,
    cacheSizeBytes: Long,
    canRequestInstalls: Boolean,
    bridgeStatus: BridgeStatus,
    transactionHistory: List<TransactionRecord>,
    onThemeModeChange: (ThemeMode) -> Unit,
    onDynamicColorChange: (Boolean) -> Unit,
    onPreserveConfigChange: (Boolean) -> Unit,
    onAllowOptionalDepsChange: (Boolean) -> Unit,
    onBackgroundChecksChange: (Boolean) -> Unit,
    onCheckIntervalChange: (Int) -> Unit,
    onWifiOnlyChange: (Boolean) -> Unit,
    onNotificationsChange: (Boolean) -> Unit,
    onClearCacheClick: () -> Unit,
    onBuildDiagnostics: () -> String,
    onClearHistory: () -> Unit,
) {
    val context = LocalContext.current
    var showHistoryDialog by remember { mutableStateOf(false) }
    var showAboutAdvanced by remember { mutableStateOf(false) }
    var copiedMessage by remember { mutableStateOf<String?>(null) }

    if (showHistoryDialog) {
        AlertDialog(
            onDismissRequest = { showHistoryDialog = false },
            title = { Text("Transaction history") },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (transactionHistory.isEmpty()) {
                        Text(
                            "No activity recorded in this session.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        transactionHistory.forEach { rec ->
                            val ts = DateFormat.getTimeInstance(DateFormat.SHORT)
                                .format(Date(rec.timestampMs))
                            Column {
                                Text(
                                    "$ts • ${rec.action} (${rec.outcome})",
                                    style = MaterialTheme.typography.labelMedium,
                                )
                                Text(
                                    rec.detail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showHistoryDialog = false }) {
                    Text("Close")
                }
            },
            dismissButton = {
                if (transactionHistory.isNotEmpty()) {
                    TextButton(onClick = onClearHistory) {
                        Text("Clear")
                    }
                }
            },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = "Settings",
            style = MaterialTheme.typography.headlineSmall,
        )

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Appearance", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemeMode.entries.forEach { mode ->
                        FilterChip(
                            selected = prefs.themeMode == mode,
                            onClick = { onThemeModeChange(mode) },
                            label = { Text(mode.label) },
                        )
                    }
                }
                ToggleRow(
                    title = "Dynamic colors",
                    subtitle = "Match app accents to your wallpaper on Android 12+",
                    checked = prefs.dynamicColor,
                    onCheckedChange = onDynamicColorChange,
                )
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Updates & notifications", style = MaterialTheme.typography.titleMedium)
                ToggleRow(
                    title = "Background update checks",
                    subtitle = "Periodically refresh enabled repositories",
                    checked = prefs.backgroundChecksEnabled,
                    onCheckedChange = onBackgroundChecksChange,
                )
                if (prefs.backgroundChecksEnabled) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(6, 12, 24).forEach { hours ->
                            FilterChip(
                                selected = prefs.checkIntervalHours == hours,
                                onClick = { onCheckIntervalChange(hours) },
                                label = { Text("Every ${hours}h") },
                            )
                        }
                    }
                    ToggleRow(
                        title = "Wi-Fi only",
                        subtitle = "Wait for an unmetered network before checking",
                        checked = prefs.wifiOnlyChecks,
                        onCheckedChange = onWifiOnlyChange,
                    )
                }
                ToggleRow(
                    title = "Notifications",
                    subtitle = "Show a quiet alert when background checks find packages",
                    checked = prefs.notificationsEnabled,
                    onCheckedChange = onNotificationsChange,
                )
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Storage & permissions", style = MaterialTheme.typography.titleMedium)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Verified APK cache", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            formatCacheBytes(cacheSizeBytes),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    OutlinedButton(onClick = onClearCacheClick) {
                        Text("Clear cache")
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Install unknown apps", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            if (canRequestInstalls) {
                                "Allowed for Depot (Android still prompts every install)"
                            } else {
                                "Not yet allowed"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            val intent = Intent(
                                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:${context.packageName}"),
                            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            runCatching { context.startActivity(intent) }
                        },
                    ) {
                        Text("Open setting")
                    }
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Package defaults", style = MaterialTheme.typography.titleMedium)
                ToggleRow(
                    title = "Preserve configuration files",
                    subtitle = "Keep package config data during upgrades and removals",
                    checked = prefs.preserveConfigByDefault,
                    onCheckedChange = onPreserveConfigChange,
                )
                ToggleRow(
                    title = "Include optional dependencies",
                    subtitle = "Suggest optional helper packages when planning installs",
                    checked = prefs.allowOptionalDeps,
                    onCheckedChange = onAllowOptionalDepsChange,
                )
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Troubleshooting", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            val diag = onBuildDiagnostics()
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            clipboard?.setPrimaryClip(ClipData.newPlainText("Depot diagnostics", diag))
                            copiedMessage = "Sanitized diagnostics copied to clipboard."
                        },
                    ) {
                        Text("Export diagnostics")
                    }
                    OutlinedButton(onClick = { showHistoryDialog = true }) {
                        Text("History (${transactionHistory.size})")
                    }
                }
                copiedMessage?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Advanced & about", style = MaterialTheme.typography.titleMedium)
                    IconButton(onClick = { showAboutAdvanced = !showAboutAdvanced }) {
                        Icon(
                            imageVector = if (showAboutAdvanced) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                            contentDescription = "Toggle advanced and about",
                        )
                    }
                }
                if (showAboutAdvanced) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Depot for Android", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Engine: ${bridgeStatus.engineVersion} (${if (bridgeStatus.nativeLoaded) "loaded" else "fallback"})",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            "Distribution: ${bridgeStatus.distributionMode}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            "Supported ABIs: ${bridgeStatus.supportedAbis.joinToString(", ")}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            "License: GPL-3.0-or-later (docs CC BY-SA 4.0)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

private fun formatCacheBytes(bytes: Long): String = when {
    bytes >= 1_048_576L -> "%.1f MB".format(bytes / 1_048_576.0)
    bytes >= 1_024L -> "%.1f KB".format(bytes / 1_024.0)
    else -> "$bytes B"
}
