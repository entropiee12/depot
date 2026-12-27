// SPDX-License-Identifier: GPL-3.0-or-later

package org.depot.android.android.apk

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Build
import org.depot.android.data.model.InstalledEntry
import org.depot.android.data.model.PackageOrigin

/**
 * Discovers installed Android applications using only the supported
 * [PackageManager] API, respecting Android package visibility rules and
 * user/device policies.
 */
class ApkDiscovery(private val packageManager: PackageManager) {

    fun listLaunchableApps(): List<InstalledEntry> {
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.queryIntentActivities(
                launcherIntent,
                PackageManager.ResolveInfoFlags.of(0L),
            )
        } else {
            @Suppress("DEPRECATION")
            packageManager.queryIntentActivities(launcherIntent, 0)
        }

        val seen = linkedMapOf<String, InstalledEntry>()
        for (resolveInfo in resolved) {
            val pkgName = resolveInfo.activityInfo?.packageName ?: continue
            if (seen.containsKey(pkgName)) continue

            val pkgInfo = try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    packageManager.getPackageInfo(
                        pkgName,
                        PackageManager.PackageInfoFlags.of(0L),
                    )
                } else {
                    @Suppress("DEPRECATION")
                    packageManager.getPackageInfo(pkgName, 0)
                }
            } catch (_: PackageManager.NameNotFoundException) {
                continue
            }

            val label = resolveInfo.loadLabel(packageManager)?.toString()?.ifBlank { pkgName }
                ?: pkgName
            val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pkgInfo.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                pkgInfo.versionCode.toLong()
            }
            val isSystem = ((pkgInfo.applicationInfo?.flags ?: 0) and ApplicationInfo.FLAG_SYSTEM) != 0

            seen[pkgName] = InstalledEntry(
                id = pkgName,
                name = label,
                versionName = pkgInfo.versionName ?: "unknown",
                versionCode = versionCode,
                origin = PackageOrigin.ANDROID_PACKAGE_MANAGER,
                category = "apps",
                isSystemApp = isSystem,
            )
        }

        return seen.values.sortedBy { it.name.lowercase() }
    }

    fun loadAppIcon(packageName: String): Drawable? =
        try {
            packageManager.getApplicationIcon(packageName)
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
}
