// SPDX-License-Identifier: GPL-3.0-or-later

package org.depot.android.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.depot.android.data.model.BridgeStatus

@Composable
fun SettingsScreen(
    preserveConfigByDefault: Boolean,
    canRequestInstalls: Boolean,
    bridgeStatus: BridgeStatus,
    onPreserveConfigChange: (Boolean) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Settings", style = MaterialTheme.typography.headlineSmall)

        Card(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "Preserve package configuration",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        "Keep package-defined config files during upgrades and removals.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = preserveConfigByDefault,
                    onCheckedChange = onPreserveConfigChange,
                )
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text("Android installer authorization", style = MaterialTheme.typography.titleMedium)
                Text(
                    if (canRequestInstalls) {
                        "Allowed to request APK installs via PackageInstaller (user confirmation still required)."
                    } else {
                        "Install unknown apps permission is not currently granted in system settings."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text("Native engine bridge", style = MaterialTheme.typography.titleMedium)
                Text("Distribution: ${bridgeStatus.distributionMode}")
                Text("Engine loaded: ${bridgeStatus.nativeLoaded} (${bridgeStatus.engineVersion})")
                Text(
                    "Supported ABIs: ${bridgeStatus.supportedAbis.ifEmpty { listOf("none detected") }.joinToString(", ")}",
                )
                Text(
                    bridgeStatus.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
