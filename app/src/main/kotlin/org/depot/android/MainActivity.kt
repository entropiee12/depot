// SPDX-License-Identifier: GPL-3.0-or-later

package org.depot.android

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.depot.android.data.model.RepositoryShareRequest
import org.depot.android.data.model.RepositoryShareUri
import org.depot.android.ui.DepotApp

class MainActivity : ComponentActivity() {
    private var pendingDeepLink by mutableStateOf<RepositoryShareRequest?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        pendingDeepLink = extractRepoShare(intent)
        val app = application as DepotApplication
        setContent {
            DepotApp(
                apkDiscovery = app.apkDiscovery,
                apkInstaller = app.apkInstaller,
                sourceStore = app.sourceStore,
                settingsStore = app.settingsStore,
                downloadQueueStore = app.downloadQueueStore,
                pendingRepoShare = pendingDeepLink,
                onRepoShareHandled = { pendingDeepLink = null },
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractRepoShare(intent)?.let { pendingDeepLink = it }
    }

    private fun extractRepoShare(intent: Intent?): RepositoryShareRequest? {
        if (intent?.action != Intent.ACTION_VIEW) return null
        val raw = intent.dataString ?: return null
        return RepositoryShareUri.parse(raw)
    }
}
