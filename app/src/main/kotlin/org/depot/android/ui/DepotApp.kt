// SPDX-License-Identifier: GPL-3.0-or-later

package org.depot.android.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Source
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import java.io.File
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import org.depot.android.R
import org.depot.android.android.apk.ApkDiscovery
import org.depot.android.android.apk.ApkInstaller
import org.depot.android.android.apk.InstallResultReceiver
import org.depot.android.data.model.PackageSummary
import org.depot.android.data.model.PendingConfirmation
import org.depot.android.data.model.TransactionState
import org.depot.android.data.store.SourceStore
import org.depot.android.data.worker.UpdateCheckWorker
import org.depot.android.ui.screens.BrowseScreen
import org.depot.android.ui.screens.InstalledScreen
import org.depot.android.ui.screens.SettingsScreen
import org.depot.android.ui.screens.SourcesScreen
import org.depot.android.ui.screens.UpdatesScreen
import org.depot.android.viewmodel.DepotViewModel

private enum class DepotDestination(
    val route: String,
    val labelRes: Int,
    val icon: ImageVector,
) {
    INSTALLED("installed", R.string.nav_installed, Icons.Outlined.Apps),
    BROWSE("browse", R.string.nav_browse, Icons.Outlined.Explore),
    UPDATES("updates", R.string.nav_updates, Icons.Outlined.SystemUpdate),
    SOURCES("sources", R.string.nav_sources, Icons.Outlined.Source),
    SETTINGS("settings", R.string.nav_settings, Icons.Outlined.Settings),
}

@Composable
fun DepotApp(
    apkDiscovery: ApkDiscovery,
    apkInstaller: ApkInstaller,
    sourceStore: SourceStore? = null,
) {
    val context = LocalContext.current
    val verifiedApkDir = remember(context) {
        File(context.cacheDir, "verified-apks").apply { mkdirs() }
    }
    val viewModel = remember(apkDiscovery, sourceStore, apkInstaller, verifiedApkDir) {
        DepotViewModel(
            apkDiscovery = apkDiscovery,
            sourceStore = sourceStore,
            verifiedApkDir = verifiedApkDir,
            apkInstallCallback = { pkg, localFile ->
                val uri = FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    localFile,
                )
                apkInstaller.installFromUri(uri, pkg.name)
            },
            apkUninstallCallback = { packageId ->
                val deleteIntent = Intent(Intent.ACTION_DELETE, Uri.parse("package:$packageId"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(deleteIntent)
            },
        )
    }
    val uiState by viewModel.uiState.collectAsState()
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        viewModel.refreshInstalled()
        viewModel.syncAllEnabledSources()
    }

    LaunchedEffect(viewModel) {
        InstallResultReceiver.results.collect { result ->
            viewModel.onInstallResult(result)
        }
    }

    LaunchedEffect(uiState.statusMessage) {
        val message = uiState.statusMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        viewModel.clearStatusMessage()
    }

    uiState.selectedPackage?.let { pkg ->
        PackageDetailsDialog(
            pkg = pkg,
            onDismiss = { viewModel.showPackageDetails(null) },
            onInstall = {
                viewModel.showPackageDetails(null)
                viewModel.requestConfirmation(PendingConfirmation.Install(pkg))
            },
        )
    }

    uiState.pendingConfirmation?.let { confirmation ->
        ConfirmationDialog(
            confirmation = confirmation,
            onConfirm = { viewModel.confirmPendingAction() },
            onDismiss = { viewModel.requestConfirmation(null) },
        )
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                if (!useRail) {
                    DepotBottomBar(navController)
                }
            },
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                if (useRail) {
                    DepotNavRail(navController)
                }
                Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    TransactionBanner(
                        state = uiState.transactionState,
                        onDismiss = { viewModel.dismissTransactionState() },
                    )
                    NavHost(
                        navController = navController,
                        startDestination = DepotDestination.INSTALLED.route,
                    ) {
                        composable(DepotDestination.INSTALLED.route) {
                            InstalledScreen(
                                entries = uiState.installed,
                                onRefresh = { viewModel.refreshInstalled() },
                                onRemoveClick = {
                                    viewModel.requestConfirmation(PendingConfirmation.Remove(it))
                                },
                            )
                        }
                        composable(DepotDestination.BROWSE.route) {
                            BrowseScreen(
                                query = uiState.browseQuery,
                                selectedCategory = uiState.selectedCategory,
                                selectedTag = uiState.selectedTag,
                                categories = uiState.categories,
                                tags = uiState.availableTags,
                                packages = uiState.filteredCatalog,
                                onQueryChange = { viewModel.updateBrowseQuery(it) },
                                onCategorySelect = { viewModel.selectCategory(it) },
                                onTagSelect = { viewModel.selectTag(it) },
                                onPackageClick = { viewModel.showPackageDetails(it) },
                                onInstallClick = {
                                    viewModel.requestConfirmation(PendingConfirmation.Install(it))
                                },
                            )
                        }
                        composable(DepotDestination.UPDATES.route) {
                            UpdatesScreen(
                                updates = uiState.updates,
                                onUpdateClick = {
                                    viewModel.requestConfirmation(PendingConfirmation.Update(it))
                                },
                                onUpdateAllClick = {
                                    viewModel.requestConfirmation(
                                        PendingConfirmation.UpdateAll(uiState.updates),
                                    )
                                },
                            )
                        }
                        composable(DepotDestination.SOURCES.route) {
                            SourcesScreen(
                                sources = uiState.sources,
                                onAddSource = { name, url, priority ->
                                    viewModel.addSource(name, url, priority)
                                },
                                onSyncSource = { viewModel.syncSource(it) },
                                onToggleEnabled = { viewModel.toggleSourceEnabled(it) },
                                onMovePriority = { id, delta ->
                                    viewModel.adjustSourcePriority(id, delta)
                                },
                                onRemoveSource = {
                                    viewModel.requestConfirmation(
                                        PendingConfirmation.RemoveSource(it),
                                    )
                                },
                            )
                        }
                        composable(DepotDestination.SETTINGS.route) {
                            SettingsScreen(
                                preserveConfigByDefault = uiState.preserveConfigByDefault,
                                backgroundChecksEnabled = uiState.backgroundChecksEnabled,
                                cacheSizeBytes = uiState.cacheSizeBytes,
                                canRequestInstalls = apkInstaller.canRequestInstalls(),
                                bridgeStatus = uiState.bridgeStatus,
                                onPreserveConfigChange = {
                                    viewModel.setPreserveConfigByDefault(it)
                                },
                                onBackgroundChecksChange = { enabled ->
                                    viewModel.setBackgroundChecksEnabled(enabled)
                                    if (enabled) {
                                        UpdateCheckWorker.schedule(context)
                                    } else {
                                        UpdateCheckWorker.cancel(context)
                                    }
                                },
                                onClearCacheClick = {
                                    viewModel.requestConfirmation(PendingConfirmation.ClearCache)
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun NavHostController.navigateTopLevel(route: String) {
    navigate(route) {
        popUpTo(graph.findStartDestination().id) {
            saveState = true
        }
        launchSingleTop = true
        restoreState = true
    }
}

@Composable
private fun DepotBottomBar(navController: NavHostController) {
    NavigationBar {
        val navBackStackEntry by navController.currentBackStackEntryAsState()
        val currentDestination = navBackStackEntry?.destination
        DepotDestination.entries.forEach { destination ->
            val label = stringResource(destination.labelRes)
            val selected = currentDestination?.hierarchy?.any {
                it.route == destination.route
            } == true
            NavigationBarItem(
                icon = { Icon(destination.icon, contentDescription = label) },
                label = { Text(label) },
                selected = selected,
                onClick = { navController.navigateTopLevel(destination.route) },
            )
        }
    }
}

@Composable
private fun DepotNavRail(navController: NavHostController) {
    NavigationRail(modifier = Modifier.fillMaxHeight()) {
        val navBackStackEntry by navController.currentBackStackEntryAsState()
        val currentDestination = navBackStackEntry?.destination
        DepotDestination.entries.forEach { destination ->
            val label = stringResource(destination.labelRes)
            val selected = currentDestination?.hierarchy?.any {
                it.route == destination.route
            } == true
            NavigationRailItem(
                icon = { Icon(destination.icon, contentDescription = label) },
                label = { Text(label) },
                selected = selected,
                onClick = { navController.navigateTopLevel(destination.route) },
            )
        }
    }
}

@Composable
private fun TransactionBanner(
    state: TransactionState,
    onDismiss: () -> Unit,
) {
    when (state) {
        TransactionState.Idle -> Unit
        is TransactionState.InProgress -> {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(state.label, style = MaterialTheme.typography.labelLarge)
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
        is TransactionState.Completed -> {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                ),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        state.message,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onDismiss) {
                        Text("Dismiss")
                    }
                }
            }
        }
        is TransactionState.Error -> {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                ),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        state.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onDismiss) {
                        Text("Dismiss")
                    }
                }
            }
        }
    }
}

@Composable
private fun PackageDetailsDialog(
    pkg: PackageSummary,
    onDismiss: () -> Unit,
    onInstall: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(pkg.name) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("${pkg.id} • ${pkg.version}", style = MaterialTheme.typography.labelMedium)
                Text(pkg.description, style = MaterialTheme.typography.bodyMedium)
                Text("Category: ${pkg.primaryCategory}", style = MaterialTheme.typography.bodySmall)
                if (pkg.tags.isNotEmpty()) {
                    Text(
                        "Tags: ${pkg.tags.joinToString(", ")}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Text("License: ${pkg.license}", style = MaterialTheme.typography.bodySmall)
                Text(
                    "Architectures: ${pkg.architectures.joinToString(", ")}",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text("Repository: ${pkg.repositoryId}", style = MaterialTheme.typography.bodySmall)
                if (pkg.icon.isNotBlank()) {
                    Text("Icon: ${pkg.icon}", style = MaterialTheme.typography.bodySmall)
                }
                if (pkg.screenshots.isNotEmpty()) {
                    Text(
                        "Screenshots (${pkg.screenshots.size}): ${pkg.screenshots.joinToString(", ")}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (pkg.changelog.isNotBlank()) {
                    Text("Changelog", style = MaterialTheme.typography.labelMedium)
                    Text(pkg.changelog, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onInstall) {
                Text("Install")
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
private fun ConfirmationDialog(
    confirmation: PendingConfirmation,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val (title, body, confirmLabel) = when (confirmation) {
        is PendingConfirmation.Install -> Triple(
            "Install ${confirmation.pkg.name}?",
            "Version ${confirmation.pkg.version} from ${confirmation.pkg.repositoryId}. Android installation always requires system confirmation.",
            "Install",
        )
        is PendingConfirmation.Update -> Triple(
            "Update ${confirmation.item.name}?",
            "Upgrade from ${confirmation.item.currentVersion} to ${confirmation.item.availableVersion}. Package configuration is preserved by default.",
            "Update",
        )
        is PendingConfirmation.UpdateAll -> Triple(
            "Update ${confirmation.items.size} package(s)?",
            "Plan updates for all listed packages while preserving package configuration by default.",
            "Update All",
        )
        is PendingConfirmation.Remove -> Triple(
            "Remove ${confirmation.entry.name}?",
            "Plan removal of ${confirmation.entry.id}. Preserved config files follow your policy setting.",
            "Remove",
        )
        is PendingConfirmation.RemoveSource -> Triple(
            "Remove repository ${confirmation.source.name}?",
            "Depot will stop checking ${confirmation.source.url} for metadata and updates.",
            "Remove",
        )
        PendingConfirmation.ClearCache -> Triple(
            "Clear verified APK cache?",
            "Deletes downloaded verified APKs stored in Depot's app cache directory.",
            "Clear",
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}
