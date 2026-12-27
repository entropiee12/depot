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
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import java.io.File
import org.depot.android.R
import org.depot.android.android.apk.ApkDiscovery
import org.depot.android.android.apk.ApkInstaller
import org.depot.android.android.apk.InstallResultReceiver
import org.depot.android.data.model.PendingConfirmation
import org.depot.android.data.model.RepositoryShareRequest
import org.depot.android.data.model.TransactionState
import org.depot.android.data.store.DownloadQueueStore
import org.depot.android.data.store.SettingsStore
import org.depot.android.data.store.SourceStore
import org.depot.android.data.worker.UpdateCheckWorker
import org.depot.android.ui.screens.BrowseScreen
import org.depot.android.ui.screens.InstalledScreen
import org.depot.android.ui.screens.PackageDetailSheet
import org.depot.android.ui.screens.SettingsScreen
import org.depot.android.ui.screens.SourcesScreen
import org.depot.android.ui.screens.UpdatesScreen
import org.depot.android.ui.theme.DepotTheme
import org.depot.android.ui.theme.resolveDarkTheme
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
    settingsStore: SettingsStore? = null,
    downloadQueueStore: DownloadQueueStore? = null,
    pendingRepoShare: RepositoryShareRequest? = null,
    onRepoShareHandled: () -> Unit = {},
) {
    val context = LocalContext.current
    val verifiedApkDir = remember(context) {
        File(context.cacheDir, "verified-apks").apply { mkdirs() }
    }
    val viewModel = remember(apkDiscovery, sourceStore, settingsStore, downloadQueueStore, apkInstaller, verifiedApkDir) {
        DepotViewModel(
            apkDiscovery = apkDiscovery,
            sourceStore = sourceStore,
            settingsStore = settingsStore,
            downloadQueueStore = downloadQueueStore,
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
    val darkTheme = resolveDarkTheme(uiState.prefs.themeMode)

    DepotTheme(darkTheme = darkTheme, dynamicColor = uiState.prefs.dynamicColor) {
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
            val installedEntry = uiState.installed.firstOrNull { it.id == pkg.id }
            val matchingUpdate = uiState.updates.firstOrNull { it.id == pkg.id }
            PackageDetailSheet(
                pkg = pkg,
                installedEntry = installedEntry,
                hasUpdate = matchingUpdate != null,
                installFlowState = uiState.installFlowState,
                onDismiss = { viewModel.showPackageDetails(null) },
                onInstall = {
                    viewModel.showPackageDetails(null)
                    viewModel.requestConfirmation(PendingConfirmation.Install(pkg))
                },
                onUpdate = {
                    viewModel.showPackageDetails(null)
                    matchingUpdate?.let {
                        viewModel.requestConfirmation(PendingConfirmation.Update(it))
                    }
                },
                onOpen = {
                    viewModel.showPackageDetails(null)
                    context.packageManager.getLaunchIntentForPackage(pkg.id)?.let {
                        runCatching { context.startActivity(it) }
                    }
                },
                onRemove = {
                    viewModel.showPackageDetails(null)
                    installedEntry?.let {
                        viewModel.requestConfirmation(PendingConfirmation.Remove(it))
                    }
                },
                onCancelInstall = {
                    viewModel.dismissTransactionState()
                    viewModel.showPackageDetails(null)
                },
            )
        }

        pendingRepoShare?.let { req ->
            AlertDialog(
                onDismissRequest = onRepoShareHandled,
                title = { Text("Add repository from link?") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            "${req.name} (${req.repoType.label})",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(req.url, style = MaterialTheme.typography.bodySmall)
                        if (req.fingerprint.isNotBlank()) {
                            Text(
                                "Fingerprint: ${req.fingerprint}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            "Depot never trusts imported keys or adds repositories without your confirmation.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            viewModel.addSource(
                                name = req.name,
                                url = req.url,
                                priority = req.priority,
                                repoType = req.repoType,
                            )
                            onRepoShareHandled()
                            navController.navigateTopLevel(DepotDestination.SOURCES.route)
                        },
                    ) {
                        Text("Add repository")
                    }
                },
                dismissButton = {
                    TextButton(onClick = onRepoShareHandled) {
                        Text("Cancel")
                    }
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
                        val activeDownloads = uiState.downloads.filter { it.state.isActive }
                        if (activeDownloads.isNotEmpty()) {
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 4.dp),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "${activeDownloads.size} download(s): ${activeDownloads.first().name} (${activeDownloads.first().state.label})",
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(onClick = { viewModel.cancelDownload(activeDownloads.first().id) }) {
                                        Text("Cancel")
                                    }
                                }
                            }
                        }
                        NavHost(
                            navController = navController,
                            startDestination = DepotDestination.INSTALLED.route,
                        ) {
                            composable(DepotDestination.INSTALLED.route) {
                                InstalledScreen(
                                    entries = uiState.filteredInstalled,
                                    query = uiState.installedQuery,
                                    selectedFilter = uiState.installedFilter,
                                    apkDiscovery = apkDiscovery,
                                    onQueryChange = { viewModel.updateInstalledQuery(it) },
                                    onFilterSelect = { viewModel.selectInstalledFilter(it) },
                                    onRefresh = { viewModel.refreshInstalled() },
                                    onRemoveClick = {
                                        viewModel.requestConfirmation(PendingConfirmation.Remove(it))
                                    },
                                )
                            }
                            composable(DepotDestination.BROWSE.route) {
                                BrowseScreen(
                                    query = uiState.browseQuery,
                                    searchHistory = uiState.prefs.searchHistory,
                                    selectedCategory = uiState.selectedCategory,
                                    selectedTag = uiState.selectedTag,
                                    selectedSort = uiState.browseSort,
                                    selectedInstallFilter = uiState.browseInstallFilter,
                                    selectedRepoId = uiState.browseRepoFilter,
                                    categories = uiState.categories,
                                    tags = uiState.availableTags,
                                    sources = uiState.sources,
                                    packages = uiState.filteredCatalog,
                                    hasConfiguredSources = uiState.sources.isNotEmpty(),
                                    installedIds = uiState.installedIds,
                                    onQueryChange = { viewModel.updateBrowseQuery(it) },
                                    onSearchSubmit = { viewModel.recordSearchQuery(it) },
                                    onClearHistory = { viewModel.clearSearchHistory() },
                                    onCategorySelect = { viewModel.selectCategory(it) },
                                    onTagSelect = { viewModel.selectTag(it) },
                                    onSortSelect = { viewModel.selectBrowseSort(it) },
                                    onInstallFilterSelect = { viewModel.selectBrowseInstallFilter(it) },
                                    onRepoSelect = { viewModel.selectBrowseRepoFilter(it) },
                                    onAddSourceClick = {
                                        viewModel.requestOpenAddSource()
                                        navController.navigateTopLevel(DepotDestination.SOURCES.route)
                                    },
                                    onPackageClick = { viewModel.showPackageDetails(it) },
                                    onInstallClick = {
                                        viewModel.requestConfirmation(PendingConfirmation.Install(it))
                                    },
                                )
                            }
                            composable(DepotDestination.UPDATES.route) {
                                UpdatesScreen(
                                    updates = uiState.visibleUpdates,
                                    ignoredCount = uiState.ignoredUpdatesCount,
                                    onCheckUpdates = { viewModel.syncAllEnabledSources() },
                                    onUpdateClick = {
                                        viewModel.requestConfirmation(PendingConfirmation.Update(it))
                                    },
                                    onUpdateAllClick = {
                                        viewModel.requestConfirmation(
                                            PendingConfirmation.UpdateAll(uiState.visibleUpdates),
                                        )
                                    },
                                    onToggleIgnore = { viewModel.toggleIgnoreUpdate(it) },
                                )
                            }
                            composable(DepotDestination.SOURCES.route) {
                                SourcesScreen(
                                    sources = uiState.sources,
                                    openAddDialogRequested = uiState.openAddSourceRequested,
                                    onAddDialogRequestConsumed = { viewModel.consumeOpenAddSource() },
                                    onAddSource = { name, url, priority, trustedRoot, repoType ->
                                        viewModel.addSource(name, url, priority, trustedRoot, repoType)
                                    },
                                    onRefreshAll = { viewModel.syncAllEnabledSources() },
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
                                    onExportJson = { viewModel.exportSourcesJson() },
                                    onImportJson = { viewModel.importSourcesJson(it) },
                                )
                            }
                            composable(DepotDestination.SETTINGS.route) {
                                SettingsScreen(
                                    prefs = uiState.prefs,
                                    cacheSizeBytes = uiState.cacheSizeBytes,
                                    canRequestInstalls = apkInstaller.canRequestInstalls(),
                                    bridgeStatus = uiState.bridgeStatus,
                                    transactionHistory = uiState.transactionHistory,
                                    onThemeModeChange = { viewModel.setThemeMode(it) },
                                    onDynamicColorChange = { viewModel.setDynamicColor(it) },
                                    onPreserveConfigChange = {
                                        viewModel.setPreserveConfigByDefault(it)
                                    },
                                    onAllowOptionalDepsChange = {
                                        viewModel.setAllowOptionalDeps(it)
                                    },
                                    onBackgroundChecksChange = { enabled ->
                                        viewModel.setBackgroundChecksEnabled(enabled)
                                        if (enabled) {
                                            UpdateCheckWorker.schedule(
                                                context,
                                                uiState.prefs.checkIntervalHours,
                                                uiState.prefs.wifiOnlyChecks,
                                            )
                                        } else {
                                            UpdateCheckWorker.cancel(context)
                                        }
                                    },
                                    onCheckIntervalChange = { hours ->
                                        viewModel.setCheckIntervalHours(hours)
                                        if (uiState.prefs.backgroundChecksEnabled) {
                                            UpdateCheckWorker.schedule(
                                                context,
                                                hours,
                                                uiState.prefs.wifiOnlyChecks,
                                            )
                                        }
                                    },
                                    onWifiOnlyChange = { wifiOnly ->
                                        viewModel.setWifiOnlyChecks(wifiOnly)
                                        if (uiState.prefs.backgroundChecksEnabled) {
                                            UpdateCheckWorker.schedule(
                                                context,
                                                uiState.prefs.checkIntervalHours,
                                                wifiOnly,
                                            )
                                        }
                                    },
                                    onNotificationsChange = {
                                        viewModel.setNotificationsEnabled(it)
                                    },
                                    onClearCacheClick = {
                                        viewModel.requestConfirmation(PendingConfirmation.ClearCache)
                                    },
                                    onBuildDiagnostics = { viewModel.buildSanitizedDiagnostics() },
                                    onClearHistory = { viewModel.clearTransactionHistory() },
                                )
                            }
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
            "Open Android's uninstall prompt for ${confirmation.entry.id}.",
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
