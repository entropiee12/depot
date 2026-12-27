// SPDX-License-Identifier: GPL-3.0-or-later

package org.depot.android.data.worker

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.io.File
import java.util.concurrent.TimeUnit
import org.depot.android.data.bridge.DepotBridge
import org.depot.android.data.model.BridgeResponse
import org.depot.android.data.model.RepoIndexParser
import org.depot.android.data.model.RepositorySource
import org.depot.android.data.store.SettingsStore
import org.depot.android.data.store.SourceStore

/**
 * Periodic, user-toggleable background repository check using WorkManager.
 * Respects network constraints and skips notifications cleanly if
 * `POST_NOTIFICATIONS` is denied on API 33+.
 */
class UpdateCheckWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        if (!DepotBridge.isNativeLoaded) return Result.success()

        val rootDir = File(applicationContext.filesDir, "depot-root").apply { mkdirs() }
        val initRes = BridgeResponse.parse(DepotBridge.initEngine(rootDir.absolutePath))
        if (!initRes.ok) return Result.retry()

        val store = SourceStore(File(applicationContext.filesDir, "depot-sources.json"))
        val sources = RepositorySource.orderedEnabled(store.load())
        if (sources.isEmpty()) return Result.success()

        var discoveredCount = 0
        for (source in sources) {
            val base = source.url.trimEnd('/')
            val response = BridgeResponse.parse(
                DepotBridge.fetchRepoIndexJson(
                    repoId = source.id,
                    metadataBaseUrl = "$base/metadata",
                    targetsBaseUrl = "$base/targets",
                    trustedRootJson = source.trustedRootPem,
                ),
            )
            if (response.ok) {
                discoveredCount += RepoIndexParser.parsePackages(response.raw, source.id).size
            }
        }

        val prefs = SettingsStore(File(applicationContext.filesDir, "depot-settings.json")).load()
        if (discoveredCount > 0 && prefs.notificationsEnabled) {
            maybeNotify(discoveredCount)
        }
        return Result.success()
    }

    private fun maybeNotify(packageCount: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                applicationContext,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        ensureChannel(applicationContext)
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("Depot repositories refreshed")
            .setContentText("Indexed $packageCount package(s) from configured sources.")
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(applicationContext).notify(NOTIFICATION_ID, notification)
    }

    companion object {
        const val WORK_NAME = "depot_periodic_update_check"
        const val CHANNEL_ID = "depot_updates"
        const val CHANNEL_DOWNLOADS = "depot_downloads"
        private const val NOTIFICATION_ID = 1001

        fun ensureChannel(context: Context) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return
            val updatesChannel = NotificationChannel(
                CHANNEL_ID,
                "Depot update checks",
                NotificationManager.IMPORTANCE_LOW,
            )
            val downloadsChannel = NotificationChannel(
                CHANNEL_DOWNLOADS,
                "Depot downloads",
                NotificationManager.IMPORTANCE_LOW,
            )
            manager.createNotificationChannel(updatesChannel)
            manager.createNotificationChannel(downloadsChannel)
        }

        fun schedule(
            context: Context,
            intervalHours: Int = 12,
            wifiOnly: Boolean = true,
        ) {
            val networkType = if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(networkType)
                .setRequiresBatteryNotLow(true)
                .build()
            val clampedHours = intervalHours.coerceIn(1, 168).toLong()
            val request = PeriodicWorkRequestBuilder<UpdateCheckWorker>(clampedHours, TimeUnit.HOURS)
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request,
            )
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
        }
    }
}
