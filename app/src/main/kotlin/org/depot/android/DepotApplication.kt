// SPDX-License-Identifier: GPL-3.0-or-later

package org.depot.android

import android.app.Application
import org.depot.android.android.apk.ApkDiscovery
import org.depot.android.android.apk.ApkInstaller

class DepotApplication : Application() {
    lateinit var apkDiscovery: ApkDiscovery
        private set
    lateinit var apkInstaller: ApkInstaller
        private set

    override fun onCreate() {
        super.onCreate()
        apkDiscovery = ApkDiscovery(packageManager)
        apkInstaller = ApkInstaller(this)
    }
}
