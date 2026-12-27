// SPDX-License-Identifier: GPL-3.0-or-later

package org.depot.android

import android.app.Application
import java.io.File
import org.depot.android.android.apk.ApkDiscovery
import org.depot.android.android.apk.ApkInstaller
import org.depot.android.data.bridge.DepotBridge
import org.depot.android.data.store.DownloadQueueStore
import org.depot.android.data.store.SettingsStore
import org.depot.android.data.store.SourceStore

class DepotApplication : Application() {
    lateinit var apkDiscovery: ApkDiscovery
        private set
    lateinit var apkInstaller: ApkInstaller
        private set
    lateinit var depotRootDir: File
        private set
    lateinit var sourceStore: SourceStore
        private set
    lateinit var settingsStore: SettingsStore
        private set
    lateinit var downloadQueueStore: DownloadQueueStore
        private set

    override fun onCreate() {
        super.onCreate()
        apkDiscovery = ApkDiscovery(packageManager)
        apkInstaller = ApkInstaller(this)
        depotRootDir = File(filesDir, "depot-root").apply { mkdirs() }
        sourceStore = SourceStore(File(filesDir, "depot-sources.json"))
        settingsStore = SettingsStore(File(filesDir, "depot-settings.json"))
        downloadQueueStore = DownloadQueueStore(File(filesDir, "depot-downloads.json"))
        DownloadQueueStore.cleanupStaleTmpFiles(File(cacheDir, "verified-apks"))
        if (DepotBridge.isNativeLoaded) {
            DepotBridge.initEngine(depotRootDir.absolutePath)
        }
    }
}
