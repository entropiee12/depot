// SPDX-License-Identifier: GPL-3.0-or-later

package org.depot.android

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
        val shotDir = File("/data/local/tmp/depot-screenshots").apply { mkdirs() }

        composeRule.waitForIdle()
        device.takeScreenshot(File(shotDir, "01-installed.png"))

        composeRule.onNodeWithText("Browse").performClick()
        composeRule.onNodeWithText("Search packages or tags").assertIsDisplayed()
        device.takeScreenshot(File(shotDir, "02-browse.png"))

        composeRule.onNodeWithText("Updates").performClick()
        composeRule.waitForIdle()
        device.takeScreenshot(File(shotDir, "03-updates.png"))

        composeRule.onNodeWithText("Sources").performClick()
        composeRule.waitForIdle()
        device.takeScreenshot(File(shotDir, "04-sources.png"))

        composeRule.onNodeWithText("Settings").performClick()
        composeRule.onNodeWithText("Standard unrooted mode").assertIsDisplayed()
        device.takeScreenshot(File(shotDir, "05-settings.png"))
    }
}
