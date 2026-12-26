// SPDX-License-Identifier: GPL-3.0-or-later

package org.depot.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import org.depot.android.ui.DepotApp
import org.depot.android.ui.theme.DepotTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as DepotApplication
        setContent {
            DepotTheme {
                DepotApp(
                    apkDiscovery = app.apkDiscovery,
                    apkInstaller = app.apkInstaller,
                    sourceStore = app.sourceStore,
                )
            }
        }
    }
}
