// SPDX-License-Identifier: GPL-3.0-or-later

package org.depot.android

import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.io.File
import org.depot.android.android.apk.ApkInstaller
import org.depot.android.data.bridge.DepotBridge
import org.depot.android.data.model.BridgeResponse
import org.depot.android.data.model.InstallFlowState
import org.depot.android.data.model.InstallResult
import org.depot.android.data.model.RepoIndexParser
import org.depot.android.data.model.RepositorySource
import org.depot.android.data.model.TransactionState
import org.depot.android.data.store.SourceStore
import org.depot.android.viewmodel.DepotUiState
import org.depot.android.viewmodel.DepotViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FirstInstallE2EInstrumentedTest {

    private val repoBase = "/data/local/tmp/depot-e2e"

    private fun prepareRoot(): File {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        return File(context.cacheDir, "depot-e2e-root").apply {
            deleteRecursively()
            mkdirs()
        }
    }

    @Test
    fun syncVerifySearchTamperedUnavailableAndCancelRecovery() {
        val validRootFile = File("$repoBase/valid/metadata/1.root.json")
        assertTrue(
            "Expected E2E repo root at ${validRootFile.absolutePath}",
            validRootFile.exists(),
        )
        val trustedRootJson = validRootFile.readText()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val engineRoot = prepareRoot()

        assertTrue("libdepot_jni.so must load", DepotBridge.isNativeLoaded)
        val initRes = BridgeResponse.parse(DepotBridge.initEngine(engineRoot.absolutePath))
        assertTrue("initEngine failed: ${initRes.raw}", initRes.ok)

        val store = SourceStore(File(engineRoot, "depot-sources.json"))
        val vm = DepotViewModel(sourceStore = store, bridgeClient = DepotBridge)

        // 1. Tampered TUF metadata MUST fail closed
        val tamperedSource = RepositorySource(
            id = "e2e-tampered",
            name = "Tampered",
            url = "file://$repoBase/tampered",
            priority = 10,
            enabled = true,
            trustedRootPem = trustedRootJson,
        )
        vm.fetchRepoIndex(tamperedSource)
        assertTrue(
            "Expected tampered metadata to fail closed, got: ${vm.uiState.value.transactionState}",
            vm.uiState.value.transactionState is TransactionState.Error,
        )
        assertTrue(vm.uiState.value.catalog.isEmpty())

        // 2. Unavailable repo MUST fail cleanly
        val unavailableSource = RepositorySource(
            id = "e2e-missing",
            name = "Missing",
            url = "file:///nonexistent/depot-e2e-repo",
            priority = 20,
            enabled = true,
            trustedRootPem = trustedRootJson,
        )
        vm.fetchRepoIndex(unavailableSource)
        assertTrue(vm.uiState.value.transactionState is TransactionState.Error)

        // 3. Recovery: valid repo syncs, parses index.json, and searches cleanly
        val validSource = RepositorySource(
            id = "e2e-valid",
            name = "E2E Valid",
            url = "file://$repoBase/valid",
            priority = 10,
            enabled = true,
            trustedRootPem = trustedRootJson,
        )
        vm.addSource(validSource.name, validSource.url, validSource.priority, trustedRootJson)
        vm.fetchRepoIndex(validSource)
        assertTrue(
            "Expected valid repo sync to succeed, got: ${vm.uiState.value.transactionState}",
            vm.uiState.value.transactionState is TransactionState.Completed,
        )
        val pkg = vm.uiState.value.catalog.firstOrNull { it.id == "org.depot.sample" }
        assertTrue("Expected org.depot.sample in verified index", pkg != null)
        assertEquals("Sample App", pkg!!.name)
        assertEquals("1.0.0", pkg.version)
        assertEquals("utilities", pkg.primaryCategory)
        assertEquals(listOf("demo", "sample"), pkg.tags)

        val searchMatches = DepotUiState.filterCatalog(
            vm.uiState.value.catalog,
            query = "sample",
            category = "utilities",
            tag = "demo",
        )
        assertEquals(listOf("org.depot.sample"), searchMatches.map { it.id })

        // 4. Cancelled install recovers cleanly to retryable state
        vm.onInstallResult(
            InstallResult.Failure(
                sessionId = 99,
                status = PackageInstaller.STATUS_FAILURE_ABORTED,
                message = "User cancelled",
            ),
        )
        assertTrue(vm.uiState.value.installFlowState is InstallFlowState.Cancelled)
        assertFalse(vm.uiState.value.transactionState is TransactionState.InProgress)

        // 5. Verified download + FileProvider + PackageInstaller session handoff
        val verifiedDir = File(context.cacheDir, "verified-apks").apply { mkdirs() }
        val apkDest = File(verifiedDir, "org.depot.sample-1.0.0.apk")
        val fetchRes = BridgeResponse.parse(
            DepotBridge.fetchTargetToFile(
                repoId = validSource.id,
                metadataBaseUrl = "${validSource.url}/metadata",
                targetsBaseUrl = "${validSource.url}/targets",
                trustedRootJson = trustedRootJson,
                targetPath = pkg.apkTargetPath,
                destPath = apkDest.absolutePath,
            ),
        )
        assertTrue("Verified APK fetch failed: ${fetchRes.raw}", fetchRes.ok)
        assertTrue("Downloaded APK must exist and be non-empty", apkDest.exists() && apkDest.length() > 0L)

        // Confirm FileProvider URI resolves cleanly
        val apkUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkDest,
        )
        assertTrue("content:// URI expected", apkUri.scheme == "content")

        // Launch ordinary PackageInstaller session and complete system confirmation via UIAutomator.
        // Test-harness only: allow REQUEST_INSTALL_PACKAGES via appops so API 34 shows the native
        // Install confirmation dialog instead of redirecting to Settings.
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        device.executeShellCommand("pm uninstall org.depot.sample")
        device.executeShellCommand(
            "appops set ${context.packageName} REQUEST_INSTALL_PACKAGES allow",
        )

        val installer = ApkInstaller(context)
        try {
            val sessionId = installer.installFromUri(apkUri, pkg.name)
            assertTrue("Expected non-negative PackageInstaller session ID", sessionId >= 0)

            val installBtn = device.wait(Until.findObject(By.text("Install")), 10_000)
                ?: device.wait(Until.findObject(By.textContains("INSTALL")), 5_000)
            assertTrue(
                "Expected Android PackageInstaller confirmation button ('Install') to appear for session $sessionId",
                installBtn != null,
            )
            installBtn!!.click()

            var installedVersion: String? = null
            val deadline = System.currentTimeMillis() + 20_000L
            while (System.currentTimeMillis() < deadline) {
                installedVersion = try {
                    context.packageManager.getPackageInfo("org.depot.sample", 0).versionName
                } catch (_: PackageManager.NameNotFoundException) {
                    null
                }
                if (installedVersion != null) break
                Thread.sleep(500)
            }
            assertEquals(
                "Expected org.depot.sample v1.0.0 to be installed via PackageInstaller",
                "1.0.0",
                installedVersion,
            )
        } finally {
            // Test-harness cleanup only.
            device.executeShellCommand("pm uninstall org.depot.sample")
            DepotBridge.shutdownEngine()
        }

        val parsedCheck = RepoIndexParser.parsePackages(fetchRes.raw, "x")
        assertTrue(parsedCheck.isEmpty()) // fetchRes is file summary, not index
    }
}
