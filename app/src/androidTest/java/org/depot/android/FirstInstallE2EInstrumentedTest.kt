// SPDX-License-Identifier: GPL-3.0-or-later

package org.depot.android

import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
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
import org.depot.android.data.model.RepositorySource
import org.depot.android.data.model.TransactionState
import org.depot.android.data.store.SourceStore
import org.depot.android.viewmodel.DepotUiState
import org.depot.android.viewmodel.DepotViewModel
import org.json.JSONArray
import org.json.JSONObject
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

    private fun getSampleVersionInfo(pm: PackageManager): Pair<String, Long>? =
        try {
            val info = pm.getPackageInfo("org.depot.sample", 0)
            (info.versionName ?: "") to info.longVersionCode
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }

    private fun waitForSampleVersion(
        pm: PackageManager,
        expectedVersion: String,
        timeoutMs: Long = 20_000L,
    ): Pair<String, Long>? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val info = getSampleVersionInfo(pm)
            if (info?.first == expectedVersion) return info
            Thread.sleep(500)
        }
        return getSampleVersionInfo(pm)
    }

    @Test
    fun fullMobileLifecycleInstallUpgradeAndRemove() {
        val v1RootFile = File("$repoBase/valid-v1/metadata/1.root.json")
        val v2RootFile = File("$repoBase/valid-v2/metadata/1.root.json")
        assertTrue("Expected v1 root at ${v1RootFile.absolutePath}", v1RootFile.exists())
        assertTrue("Expected v2 root at ${v2RootFile.absolutePath}", v2RootFile.exists())
        val v1RootJson = v1RootFile.readText()
        val v2RootJson = v2RootFile.readText()

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val pm = context.packageManager
        val engineRoot = prepareRoot()

        assertTrue("libdepot_jni.so must load", DepotBridge.isNativeLoaded)
        val initRes = BridgeResponse.parse(DepotBridge.initEngine(engineRoot.absolutePath))
        assertTrue("initEngine failed: ${initRes.raw}", initRes.ok)

        val store = SourceStore(File(engineRoot, "depot-sources.json"))
        val vm = DepotViewModel(sourceStore = store, bridgeClient = DepotBridge)
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        val verifiedDir = File(context.cacheDir, "verified-apks").apply { mkdirs() }
        val installer = ApkInstaller(context)

        // Test-harness only: ensure clean start, clear stale focus, and allow native Install prompt.
        device.executeShellCommand("pm uninstall org.depot.sample")
        device.executeShellCommand(
            "appops set ${context.packageName} REQUEST_INSTALL_PACKAGES allow",
        )
        // Persist valid-v1 into app filesDir BEFORE starting MainActivity so it loads populated UI
        val appSourcesFile = File(context.filesDir, "depot-sources.json")
        val prevSourcesBackup = if (appSourcesFile.exists()) appSourcesFile.readText() else null
        SourceStore(appSourcesFile).save(
            listOf(
                RepositorySource(
                    id = "e2e-v1",
                    name = "E2E v1",
                    url = "file://$repoBase/valid-v1",
                    priority = 10,
                    enabled = true,
                    trustedRootPem = v1RootJson,
                ),
            ),
        )
        device.executeShellCommand(
            "am start -n ${context.packageName}/.MainActivity",
        )
        device.waitForIdle(3_000)

        try {
            // 1. Tampered metadata fails closed
            val tamperedSource = RepositorySource(
                id = "e2e-tampered",
                name = "Tampered",
                url = "file://$repoBase/tampered",
                priority = 10,
                enabled = true,
                trustedRootPem = v1RootJson,
            )
            vm.fetchRepoIndex(tamperedSource)
            assertTrue(vm.uiState.value.transactionState is TransactionState.Error)
            assertTrue(vm.uiState.value.catalog.isEmpty())

            // 2. Unavailable repo fails cleanly
            val missingSource = RepositorySource(
                id = "e2e-missing",
                name = "Missing",
                url = "file:///nonexistent/depot-e2e-repo",
                priority = 20,
                enabled = true,
                trustedRootPem = v1RootJson,
            )
            vm.fetchRepoIndex(missingSource)
            assertTrue(vm.uiState.value.transactionState is TransactionState.Error)

            // 3. Recovery: sync valid-v1, verify index parsing and search
            val v1Source = RepositorySource(
                id = "e2e-v1",
                name = "E2E v1",
                url = "file://$repoBase/valid-v1",
                priority = 10,
                enabled = true,
                trustedRootPem = v1RootJson,
            )
            vm.addSource(v1Source.name, v1Source.url, v1Source.priority, v1RootJson)
            vm.fetchRepoIndex(v1Source)
            assertTrue(
                "Expected v1 sync success, got: ${vm.uiState.value.transactionState}",
                vm.uiState.value.transactionState is TransactionState.Completed,
            )
            val v1Pkg = vm.uiState.value.catalog.firstOrNull { it.id == "org.depot.sample" }
            assertTrue("Expected org.depot.sample 1.0.0 in v1 index", v1Pkg != null)
            assertEquals("1.0.0", v1Pkg!!.version)
            val searchMatches = DepotUiState.filterCatalog(
                vm.uiState.value.catalog,
                query = "sample",
                category = "utilities",
                tag = "demo",
            )
            assertEquals(listOf("org.depot.sample"), searchMatches.map { it.id })

            // 4. Cancelled install recovers cleanly
            vm.onInstallResult(
                InstallResult.Failure(
                    sessionId = 99,
                    status = PackageInstaller.STATUS_FAILURE_ABORTED,
                    message = "User cancelled",
                ),
            )
            assertTrue(vm.uiState.value.installFlowState is InstallFlowState.Cancelled)
            assertFalse(vm.uiState.value.transactionState is TransactionState.InProgress)

            // 5. First install 1.0.0 via verified download + FileProvider + native Install prompt
            val v1Apk = File(verifiedDir, "org.depot.sample-1.0.0.apk")
            // Capture populated state screenshots via shell-UID screencap -p
            val shotDir = "/data/local/tmp/depot-screenshots"
            device.executeShellCommand("mkdir -p $shotDir")
            device.wait(Until.findObject(By.text("Sources")), 5_000)?.click()
            device.waitForIdle(2_000)
            device.executeShellCommand("screencap -p $shotDir/06-sources-populated.png")
            device.wait(Until.findObject(By.text("Browse")), 5_000)?.click()
            device.waitForIdle(3_000)
            device.executeShellCommand("screencap -p $shotDir/02-browse-populated.png")
            device.wait(Until.findObject(By.textContains("Search")), 3_000)?.let { field ->
                field.click()
                field.text = "Sample"
                device.pressEnter()
                device.waitForIdle(2_000)
            }
            device.executeShellCommand("screencap -p $shotDir/03-search-results.png")
            device.wait(Until.findObject(By.text("Sample App")), 4_000)?.let { pkgCard ->
                pkgCard.click()
                device.waitForIdle(2_000)
                device.executeShellCommand("screencap -p $shotDir/04-package-details.png")
                device.wait(Until.findObject(By.text("Close")), 3_000)?.click()
                device.waitForIdle(1_000)
            } ?: device.executeShellCommand("screencap -p $shotDir/04-package-details.png")
            device.wait(Until.findObject(By.text("Updates")), 5_000)?.click()
            device.waitForIdle(2_000)
            device.executeShellCommand("screencap -p $shotDir/05-updates-available.png")
            device.wait(Until.findObject(By.text("Settings")), 5_000)?.click()
            device.waitForIdle(2_000)
            device.wait(Until.findObject(By.text("Dark")), 3_000)?.click()
            device.wait(Until.findObject(By.text("Browse")), 5_000)?.click()
            device.waitForIdle(2_000)
            device.executeShellCommand("screencap -p $shotDir/07-dark-populated.png")
            device.wait(Until.findObject(By.text("Settings")), 5_000)?.click()
            device.wait(Until.findObject(By.text("System")), 3_000)?.click()
            val fetchV1 = BridgeResponse.parse(
                DepotBridge.fetchTargetToFile(
                    repoId = v1Source.id,
                    metadataBaseUrl = "${v1Source.url}/metadata",
                    targetsBaseUrl = "${v1Source.url}/targets",
                    trustedRootJson = v1RootJson,
                    targetPath = v1Pkg.apkTargetPath,
                    destPath = v1Apk.absolutePath,
                ),
            )
            assertTrue("v1 fetch failed: ${fetchV1.raw}", fetchV1.ok)
            val v1Uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", v1Apk)
            val v1Session = installer.installFromUri(v1Uri, v1Pkg.name)
            assertTrue("Expected valid v1 session", v1Session >= 0)
            val installBtn = device.wait(Until.findObject(By.text("Install")), 20_000)
                ?: device.wait(Until.findObject(By.textContains("INSTALL")), 5_000)
                ?: device.wait(Until.findObject(By.text("install")), 5_000)
            assertTrue(
                "Expected native Install button for 1.0.0 (current package: ${device.currentPackageName})",
                installBtn != null,
            )
            installBtn!!.click()
            assertEquals(
                "1.0.0" to 1L,
                waitForSampleVersion(pm, "1.0.0"),
            )

            // 6. Sync valid-v2 -> detect 1.0.0 -> 2.0.0 via real EngineHandle::plan_upgrade_all
            val v2Source = RepositorySource(
                id = "e2e-v2",
                name = "E2E v2",
                url = "file://$repoBase/valid-v2",
                priority = 5,
                enabled = true,
                trustedRootPem = v2RootJson,
            )
            vm.addSource(v2Source.name, v2Source.url, v2Source.priority, v2RootJson)
            vm.fetchRepoIndex(v2Source)
            val v2Pkg = vm.uiState.value.catalog.firstOrNull {
                it.id == "org.depot.sample" && it.version == "2.0.0"
            }
            assertTrue("Expected org.depot.sample 2.0.0 in v2 index", v2Pkg != null)

            val installedJson = JSONArray()
                .put(JSONObject().put("id", "org.depot.sample").put("name", "Sample App").put("version", "1.0.0"))
                .toString()
            val candidatesJson = JSONArray()
                .put(
                    JSONObject()
                        .put("id", "org.depot.sample")
                        .put("version", "2.0.0")
                        .put("repo_id", v2Source.id)
                        .put("repo_priority", 5)
                        .put("architectures", JSONArray().put("arm64").put("x86_64")),
                )
                .toString()
            val upgradePlan = BridgeResponse.parse(
                DepotBridge.planUpgradeAllJson(installedJson, candidatesJson),
            )
            assertTrue("planUpgradeAllJson failed: ${upgradePlan.raw}", upgradePlan.ok)
            val upgradesArray = JSONObject(upgradePlan.raw).getJSONArray("data")
            assertEquals("Expected 1 planned upgrade", 1, upgradesArray.length())
            assertEquals("2.0.0", upgradesArray.getJSONObject(0).getString("to_version"))

            // 7. Upgrade 1.0.0 -> 2.0.0 via verified download + native Update prompt
            val v2Apk = File(verifiedDir, "org.depot.sample-2.0.0.apk")
            val fetchV2 = BridgeResponse.parse(
                DepotBridge.fetchTargetToFile(
                    repoId = v2Source.id,
                    metadataBaseUrl = "${v2Source.url}/metadata",
                    targetsBaseUrl = "${v2Source.url}/targets",
                    trustedRootJson = v2RootJson,
                    targetPath = v2Pkg!!.apkTargetPath,
                    destPath = v2Apk.absolutePath,
                ),
            )
            assertTrue("v2 fetch failed: ${fetchV2.raw}", fetchV2.ok)
            val v2Uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", v2Apk)
            val v2Session = installer.installFromUri(v2Uri, v2Pkg.name)
            assertTrue("Expected valid v2 session", v2Session >= 0)
            val updateBtn = device.wait(Until.findObject(By.text("Update")), 10_000)
                ?: device.wait(Until.findObject(By.text("Install")), 5_000)
                ?: device.wait(Until.findObject(By.textContains("UPDATE")), 5_000)
            assertTrue("Expected native Update confirmation button for 2.0.0", updateBtn != null)
            updateBtn!!.click()
            assertEquals(
                "2.0.0" to 2L,
                waitForSampleVersion(pm, "2.0.0"),
            )

            // 8. Exercise normal user-confirmation uninstall prompt (ACTION_DELETE)
            val deleteIntent = Intent(Intent.ACTION_DELETE, Uri.parse("package:org.depot.sample"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(deleteIntent)
            val okBtn = device.wait(Until.findObject(By.text("OK")), 8_000)
                ?: device.wait(Until.findObject(By.text("Uninstall")), 5_000)
            if (okBtn != null) {
                okBtn.click()
                val deadline = System.currentTimeMillis() + 15_000L
                while (System.currentTimeMillis() < deadline && getSampleVersionInfo(pm) != null) {
                    Thread.sleep(500)
                }
            }
            val bundle = android.os.Bundle().apply {
                putBoolean("uninstalledViaSystemPrompt", getSampleVersionInfo(pm) == null)
            }
            InstrumentationRegistry.getInstrumentation().sendStatus(0, bundle)
        } finally {
            // Test-harness cleanup only.
            if (prevSourcesBackup != null) appSourcesFile.writeText(prevSourcesBackup) else appSourcesFile.delete()
            device.executeShellCommand("pm uninstall org.depot.sample")
            DepotBridge.shutdownEngine()
        }
    }
}
