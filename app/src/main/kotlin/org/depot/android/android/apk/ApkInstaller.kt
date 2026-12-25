// SPDX-License-Identifier: GPL-3.0-or-later

package org.depot.android.android.apk

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import java.io.IOException

/**
 * Ordinary Android APK installation using the supported [PackageInstaller]
 * session API.
 *
 * Requires `REQUEST_INSTALL_PACKAGES` and always defers to the system
 * installer confirmation UI (`STATUS_PENDING_USER_ACTION`). Does not attempt
 * silent installation, privilege acquisition, or bypassing administrator
 * policies.
 */
class ApkInstaller(private val context: Context) {

    private val packageInstaller: PackageInstaller
        get() = context.packageManager.packageInstaller

    /**
     * Checks whether the system currently allows Depot to request package
     * installs. On API 26+, returns [android.content.pm.PackageManager.canRequestPackageInstalls].
     */
    fun canRequestInstalls(): Boolean =
        context.packageManager.canRequestPackageInstalls()

    /**
     * Opens an install session for [apkUri] and commits it with status
     * callbacks routed to [InstallResultReceiver].
     */
    @Throws(IOException::class, SecurityException::class)
    fun installFromUri(apkUri: Uri, sessionLabel: String): Int {
        val params = PackageInstaller.SessionParams(
            PackageInstaller.SessionParams.MODE_FULL_INSTALL,
        ).apply {
            setAppLabel(sessionLabel)
        }

        val sessionId = packageInstaller.createSession(params)
        var session: PackageInstaller.Session? = null
        try {
            session = packageInstaller.openSession(sessionId)
            val input = context.contentResolver.openInputStream(apkUri)
                ?: throw IOException("Unable to open APK stream for $apkUri")

            input.use { stream ->
                session.openWrite("base.apk", 0, -1).use { out ->
                    stream.copyTo(out)
                    session.fsync(out)
                }
            }

            val callbackIntent = Intent(context, InstallResultReceiver::class.java).apply {
                action = InstallResultReceiver.ACTION_INSTALL_RESULT
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    PendingIntent.FLAG_MUTABLE
                } else {
                    0
                }
            val pendingIntent = PendingIntent.getBroadcast(
                context,
                sessionId,
                callbackIntent,
                flags,
            )
            session.commit(pendingIntent.intentSender)
            return sessionId
        } catch (t: Throwable) {
            session?.abandon()
            throw t
        }
    }
}
