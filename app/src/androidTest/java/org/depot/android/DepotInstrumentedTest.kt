// SPDX-License-Identifier: GPL-3.0-or-later

package org.depot.android

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import java.io.File
import org.depot.android.android.apk.ApkDiscovery
import org.depot.android.data.bridge.DepotBridge
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DepotInstrumentedTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun nativeLibraryLoadsAndEngineRoundTrips() {
        assertTrue("libdepot_jni.so must load inside APK", DepotBridge.isNativeLoaded)

        val status = DepotBridge.status()
        assertTrue("Bridge status must report nativeLoaded=true", status.nativeLoaded)
        assertTrue("Engine ABI version must not be skeleton", status.engineVersion == "0.1.0")

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val rootDir = File(context.cacheDir, "depot-instrumented-test").apply {
            deleteRecursively()
            mkdirs()
        }

        val initJson = DepotBridge.initEngine(rootDir.absolutePath)
        assertTrue("initEngine failed: $initJson", initJson.contains("\"ok\":true"))

        val listJson = DepotBridge.listInstalledJson()
        assertTrue("listInstalledJson failed: $listJson", listJson.contains("\"ok\":true"))

        val integrityJson = DepotBridge.integrityCheck()
        assertTrue("integrityCheck failed: $integrityJson", integrityJson.contains("\"ok\":true"))

        val holdJson = DepotBridge.holdPackage("org.example.instrumented", "test hold")
        assertTrue("holdPackage failed: $holdJson", holdJson.contains("\"ok\":true"))

        val unholdJson = DepotBridge.unholdPackage("org.example.instrumented")
        assertTrue("unholdPackage failed: $unholdJson", unholdJson.contains("\"ok\":true"))

        val shutdownJson = DepotBridge.shutdownEngine()
        assertTrue("shutdownEngine failed: $shutdownJson", shutdownJson.contains("\"ok\":true"))
    }

    @Test
    fun packageManagerDiscoverySucceeds() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val apps = ApkDiscovery(context.packageManager).listLaunchableApps()
        assertTrue("Discovery should succeed without throwing", apps.size >= 0)
    }

    @Test
    fun composeNavigationTabsSwitchCleanlyAndCaptureScreenshots() {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        val shotDir = "/data/local/tmp/depot-screenshots"
        device.executeShellCommand("mkdir -p $shotDir")

        fun capture(name: String) {
            composeRule.waitForIdle()
            device.executeShellCommand("screencap -p $shotDir/$name")
        }

        capture("01-installed.png")

        composeRule.onNodeWithText("Browse").performClick()
        composeRule.onNodeWithText("Search name, ID, author, or tags").assertIsDisplayed()
        capture("02-browse.png")

        composeRule.onNodeWithText("Updates").performClick()
        composeRule.onNodeWithText("Everything is up to date.").assertIsDisplayed()
        capture("03-updates.png")

        composeRule.onNodeWithText("Sources").performClick()
        capture("04-sources.png")

        composeRule.onNodeWithText("Add").performClick()
        composeRule.onNodeWithText("Add repository").assertIsDisplayed()
        capture("06-add-repo-dialog.png")
        composeRule.onNodeWithText("Cancel").performClick()

        composeRule.onNodeWithText("Settings").performClick()
        composeRule.onNodeWithText("Appearance").assertIsDisplayed()
        capture("05-settings.png")

        composeRule.onNodeWithText("Dark").performClick()
        composeRule.onNodeWithText("Installed").performClick()
        capture("07-dark-installed.png")

        // Restore System theme and capture Transaction History dialog
        composeRule.onNodeWithText("Settings").performClick()
        composeRule.onNodeWithText("System").performClick()
        composeRule.onNodeWithText("History (", substring = true)
            .performScrollTo()
            .performClick()
        composeRule.onNodeWithText("Transaction history").assertIsDisplayed()
        capture("10-transaction-history.png")
        composeRule.onNodeWithText("Close").performClick()
    }
}
