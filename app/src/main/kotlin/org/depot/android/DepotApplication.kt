// SPDX-License-Identifier: GPL-3.0-or-later

package org.depot.android

import android.app.Application
import java.io.File
import org.depot.android.android.apk.ApkDiscovery
import org.depot.android.android.apk.ApkInstaller
import org.depot.android.data.bridge.DepotBridge

class DepotApplication : Application() {
    lateinit var apkDiscovery: ApkDiscovery
        private set
    lateinit var apkInstaller: ApkInstaller
        private set
    lateinit var depotRootDir: File
        private set

    override fun onCreate() {
        super.onCreate()
        apkDiscovery = ApkDiscovery(packageManager)
        apkInstaller = ApkInstaller(this)
        depotRootDir = File(filesDir, "depot-root").apply { mkdirs() }
        if (DepotBridge.isNativeLoaded) {
            DepotBridge.initEngine(depotRootDir.absolutePath)
        }
    }
}
