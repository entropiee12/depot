// SPDX-License-Identifier: GPL-3.0-or-later

package org.depot.android.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Source
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import org.depot.android.R
import org.depot.android.android.apk.ApkDiscovery
import org.depot.android.android.apk.ApkInstaller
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
) {
    val viewModel = remember(apkDiscovery) { DepotViewModel(apkDiscovery) }
    val uiState by viewModel.uiState.collectAsState()
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        viewModel.refreshInstalled()
    }

    LaunchedEffect(uiState.statusMessage) {
        val message = uiState.statusMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        viewModel.clearStatusMessage()
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            NavigationBar {
                val navBackStackEntry by navController.currentBackStackEntryAsState()
                val currentDestination = navBackStackEntry?.destination
                DepotDestination.entries.forEach { destination ->
                    val selected = currentDestination?.hierarchy?.any {
                        it.route == destination.route
                    } == true
                    NavigationBarItem(
                        icon = { Icon(destination.icon, contentDescription = null) },
                        label = { Text(stringResource(destination.labelRes)) },
                        selected = selected,
                        onClick = {
                            navController.navigate(destination.route) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                    )
                }
            }
        },
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = DepotDestination.INSTALLED.route,
            modifier = Modifier.padding(innerPadding),
        ) {
            composable(DepotDestination.INSTALLED.route) {
                InstalledScreen(
                    entries = uiState.installed,
                    onRefresh = { viewModel.refreshInstalled() },
                    onRemoveClick = { viewModel.requestRemovePlan(it.id) },
                )
            }
            composable(DepotDestination.BROWSE.route) {
                BrowseScreen(
                    query = uiState.browseQuery,
                    selectedCategory = uiState.selectedCategory,
                    categories = uiState.categories,
                    packages = uiState.filteredCatalog,
                    onQueryChange = { viewModel.updateBrowseQuery(it) },
                    onCategorySelect = { viewModel.selectCategory(it) },
                    onInstallClick = { viewModel.requestInstallPlan(it.id, it.version) },
                )
            }
            composable(DepotDestination.UPDATES.route) {
                UpdatesScreen(
                    updates = uiState.updates,
                    onUpdateClick = { viewModel.requestInstallPlan(it.id, it.availableVersion) },
                )
            }
            composable(DepotDestination.SOURCES.route) {
                SourcesScreen(
                    sources = uiState.sources,
                    onAddSource = { name, url, priority ->
                        viewModel.addSource(name, url, priority)
                    },
                    onToggleEnabled = { viewModel.toggleSourceEnabled(it) },
                    onRemoveSource = { viewModel.removeSource(it) },
                )
            }
            composable(DepotDestination.SETTINGS.route) {
                SettingsScreen(
                    preserveConfigByDefault = uiState.preserveConfigByDefault,
                    canRequestInstalls = apkInstaller.canRequestInstalls(),
                    bridgeStatus = uiState.bridgeStatus,
                    onPreserveConfigChange = { viewModel.setPreserveConfigByDefault(it) },
                )
            }
        }
    }
}
