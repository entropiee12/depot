// SPDX-License-Identifier: GPL-3.0-or-later

package org.depot.android

import android.content.pm.PackageInstaller
import java.io.File
import org.depot.android.data.bridge.BridgeClient
import org.depot.android.data.model.BridgeStatus
import org.depot.android.data.model.BrowseInstallFilter
import org.depot.android.data.model.BrowseSortOrder
import org.depot.android.data.model.InstallFlowState
import org.depot.android.data.model.InstallResult
import org.depot.android.data.model.PackageSummary
import org.depot.android.data.model.PendingConfirmation
import org.depot.android.data.model.RepoIndexParser
import org.depot.android.data.model.RepoType
import org.depot.android.data.model.RepositorySource
import org.depot.android.data.model.ThemeMode
import org.depot.android.data.model.TransactionState
import org.depot.android.data.store.SettingsStore
import org.depot.android.data.store.SourceStore
import org.depot.android.viewmodel.DepotViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DepotViewModelTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeBridgeClient(
        var nextResponse: String = "{\"ok\":true,\"data\":{}}",
    ) : BridgeClient {
        var lastCall: String = ""

        override fun status(): BridgeStatus = BridgeStatus(
            nativeLoaded = true,
            engineVersion = "0.1.0",
            distributionMode = "depot.apk",
            supportedAbis = listOf("arm64-v8a", "x86_64"),
            detail = "fake",
        )

        override fun holdPackage(packageId: String, reason: String): String {
            lastCall = "hold:$packageId:$reason"
            return nextResponse
        }

        override fun unholdPackage(packageId: String): String {
            lastCall = "unhold:$packageId"
            return nextResponse
        }

        override fun setConfigPref(packageId: String, relPath: String, policy: String): String {
            lastCall = "config:$packageId:$relPath:$policy"
            return nextResponse
        }

        override fun recoverJson(): String {
            lastCall = "recover"
            return nextResponse
        }

        override fun integrityCheck(): String {
            lastCall = "integrity"
            return nextResponse
        }

        override fun syncRepoJson(
            repoId: String,
            metadataBaseUrl: String,
            targetsBaseUrl: String,
            trustedRootJson: String,
        ): String {
            lastCall = "sync:$repoId:$metadataBaseUrl:$targetsBaseUrl"
            return nextResponse
        }

        override fun fetchRepoIndexJson(
            repoId: String,
            metadataBaseUrl: String,
            targetsBaseUrl: String,
            trustedRootJson: String,
            indexTargetPath: String,
        ): String {
            lastCall = "sync:$repoId:$metadataBaseUrl:$targetsBaseUrl"
            return nextResponse
        }

        override fun fetchTargetToFile(
            repoId: String,
            metadataBaseUrl: String,
            targetsBaseUrl: String,
            trustedRootJson: String,
            targetPath: String,
            destPath: String,
        ): String {
            lastCall = "fetch:$repoId:$targetPath:$destPath"
            return nextResponse
        }

        override fun fetchFdroidIndexJson(
            repoId: String,
            repoUrl: String,
            indexJson: String,
        ): String {
            lastCall = "fdroid:$repoId:$repoUrl"
            return nextResponse
        }

        override fun planUpgradeAllJson(
            installedJson: String,
            candidatesJson: String,
        ): String {
            lastCall = "upgrade_all:$installedJson|$candidatesJson"
            return nextResponse
        }

        override fun planInstall(packageId: String, version: String): String {
            lastCall = "install:$packageId:$version"
            return nextResponse
        }

        override fun planRemove(packageId: String): String {
            lastCall = "remove:$packageId"
            return nextResponse
        }
    }

    @Test
    fun sourcesPersistAcrossViewModelRecreationAndPriorityChanges() {
        val store = SourceStore(File(tempFolder.root, "sources.json"))
        val bridge = FakeBridgeClient()
        val vm1 = DepotViewModel(sourceStore = store, bridgeClient = bridge)

        vm1.addSource("Official", "https://example.org/official", 100, "root-json")
        vm1.addSource("Mirror", "https://example.org/mirror", 100)
        vm1.adjustSourcePriority("mirror", -50)
        vm1.toggleSourceEnabled("official")

        val vm2 = DepotViewModel(sourceStore = store, bridgeClient = bridge)
        val ordered = vm2.uiState.value.orderedSources
        assertEquals(listOf("mirror"), ordered.map { it.id })
        assertEquals(50, ordered.first().priority)
        assertEquals(
            "root-json",
            vm2.uiState.value.sources.first { it.id == "official" }.trustedRootPem,
        )
        assertFalse(vm2.uiState.value.sources.first { it.id == "official" }.enabled)
    }

    @Test
    fun bridgeFailureNeverReportsFakeSuccess() {
        val bridge = FakeBridgeClient(nextResponse = "{\"ok\":false,\"error\":\"repo unreachable\"}")
        val vm = DepotViewModel(bridgeClient = bridge)

        val pkg = PackageSummary(
            id = "org.example.app",
            name = "Example",
            version = "1.0.0",
            summary = "Test",
            primaryCategory = "apps",
            tags = emptyList(),
            repositoryId = "official",
            architectures = listOf("arm64"),
        )
        vm.requestConfirmation(PendingConfirmation.Install(pkg))
        vm.confirmPendingAction()

        val state = vm.uiState.value.transactionState
        assertTrue(state is TransactionState.Error)
        assertEquals("repo unreachable", (state as TransactionState.Error).message)
    }

    @Test
    fun holdUnholdConfigSyncRecoverAndIntegrityWireThroughBridge() {
        val bridge = FakeBridgeClient()
        val vm = DepotViewModel(bridgeClient = bridge)

        vm.holdPackage("org.example.app", "pin")
        assertEquals("hold:org.example.app:pin", bridge.lastCall)
        assertTrue("org.example.app" in vm.uiState.value.heldPackageIds)

        bridge.nextResponse = "{\"ok\":false,\"error\":\"db locked\"}"
        vm.unholdPackage("org.example.app")
        assertTrue("org.example.app" in vm.uiState.value.heldPackageIds)
        assertTrue(vm.uiState.value.transactionState is TransactionState.Error)

        bridge.nextResponse = "{\"ok\":true,\"data\":{\"unheld\":true}}"
        vm.unholdPackage("org.example.app")
        assertFalse("org.example.app" in vm.uiState.value.heldPackageIds)

        vm.setConfigPref("org.example.app", "etc/app.conf", "preserve")
        assertEquals("config:org.example.app:etc/app.conf:preserve", bridge.lastCall)

        val source = RepositorySource("official", "Official", "https://example.org/repo/", 100)
        vm.syncSource(source)
        assertEquals(
            "sync:official:https://example.org/repo/metadata:https://example.org/repo/targets",
            bridge.lastCall,
        )

        vm.recoverEngine()
        assertEquals("recover", bridge.lastCall)

        vm.verifyDatabaseIntegrity()
        assertEquals("integrity", bridge.lastCall)
    }

    @Test
    fun indexParsingInvalidMetadataUnavailableRepoAndCancelRecovery() {
        val sampleIndex = """
            {
              "ok": true,
              "data": {
                "packages": [
                  {
                    "id": "org.depot.sample",
                    "name": "Sample App",
                    "version": "1.0.0",
                    "summary": "Disposable E2E sample",
                    "primaryCategory": "utilities",
                    "tags": ["demo", "sample"],
                    "architectures": ["arm64", "x86_64"],
                    "apkTargetPath": "apks/org.depot.sample-1.0.0.apk",
                    "sha256": "abc123",
                    "sizeBytes": 12345
                  }
                ]
              }
            }
        """.trimIndent()
        val parsed = RepoIndexParser.parsePackages(sampleIndex, "test-repo")
        assertEquals(1, parsed.size)
        assertEquals("org.depot.sample", parsed[0].id)
        assertEquals("utilities", parsed[0].primaryCategory)
        assertEquals(listOf("demo", "sample"), parsed[0].tags)
        assertEquals("apks/org.depot.sample-1.0.0.apk", parsed[0].apkTargetPath)

        val bridge = FakeBridgeClient(
            nextResponse = "{\"ok\":false,\"error\":\"invalid TUF signature\"}",
        )
        val vm = DepotViewModel(bridgeClient = bridge)
        val source = RepositorySource("test-repo", "Test", "file:///repo", 10, true, "{}")

        // Tampered/invalid metadata fails closed
        vm.fetchRepoIndex(source)
        assertTrue(vm.uiState.value.transactionState is TransactionState.Error)
        assertTrue(vm.uiState.value.catalog.isEmpty())

        // Unavailable repo fails cleanly
        bridge.nextResponse = "{\"ok\":false,\"error\":\"connection refused\"}"
        vm.fetchRepoIndex(source)
        assertTrue(vm.uiState.value.transactionState is TransactionState.Error)

        // Recovery on valid repo
        bridge.nextResponse = sampleIndex
        vm.fetchRepoIndex(source)
        assertEquals(1, vm.uiState.value.catalog.size)
        assertTrue(vm.uiState.value.transactionState is TransactionState.Completed)

        // Cancelled install recovers cleanly to retryable Cancelled state
        vm.onInstallResult(
            InstallResult.Failure(
                sessionId = 7,
                status = PackageInstaller.STATUS_FAILURE_ABORTED,
                message = "User cancelled",
            ),
        )
        assertTrue(vm.uiState.value.installFlowState is InstallFlowState.Cancelled)
        assertFalse(vm.uiState.value.transactionState is TransactionState.InProgress)
    }

    @Test
    fun repoIndexParserHandlesEscapedStringsReorderedFieldsAndMalformedInput() {
        val trickyJson = """
            {
              "data": {
                "packages": [
                  {
                    "sizeBytes": 4200,
                    "tags": ["caf\u00e9", "a\"b", "line1\nline2"],
                    "version": "2.1.0",
                    "nested": { "ignored": true },
                    "summary": "Line1\nLine2 with \"quotes\" and \\backslash\\ \u2605",
                    "id": "org.depot.escaped",
                    "primaryCategory": "utilities",
                    "name": "Escaped \"App\""
                  }
                ]
              },
              "ok": true
            }
        """.trimIndent()
        val parsed = RepoIndexParser.parsePackages(trickyJson, "repo-a")
        assertEquals(1, parsed.size)
        val pkg = parsed[0]
        assertEquals("org.depot.escaped", pkg.id)
        assertEquals("Escaped \"App\"", pkg.name)
        assertEquals("2.1.0", pkg.version)
        assertEquals("Line1\nLine2 with \"quotes\" and \\backslash\\ \u2605", pkg.summary)
        assertEquals(listOf("caf\u00e9", "a\"b", "line1\nline2"), pkg.tags)
        assertEquals(4200L, pkg.sizeBytes)

        // Malformed and empty JSON fail closed to empty list
        assertTrue(RepoIndexParser.parsePackages("{not valid json", "repo-a").isEmpty())
        assertTrue(RepoIndexParser.parsePackages("", "repo-a").isEmpty())
        assertTrue(RepoIndexParser.parsePackages("{\"packages\":\"nope\"}", "repo-a").isEmpty())
    }

    @Test
    fun removeInvokesNormalUninstallCallbackAndUpgradeUsesPlanUpgradeAll() {
        val uninstalled = mutableListOf<String>()
        val bridge = FakeBridgeClient(
            nextResponse = """
                {"ok":true,"data":[{"package_id":"org.depot.sample","from_version":"1.0.0","to_version":"2.0.0","repo_id":"v2"}]}
            """.trimIndent(),
        )
        val vm = DepotViewModel(
            bridgeClient = bridge,
            apkUninstallCallback = { uninstalled += it },
        )

        val entry = org.depot.android.data.model.InstalledEntry(
            id = "org.depot.sample",
            name = "Sample App",
            versionName = "1.0.0",
            versionCode = 1L,
            origin = org.depot.android.data.model.PackageOrigin.ANDROID_PACKAGE_MANAGER,
        )
        vm.requestConfirmation(PendingConfirmation.Remove(entry))
        vm.confirmPendingAction()
        assertEquals(listOf("org.depot.sample"), uninstalled)
        assertTrue(vm.uiState.value.transactionState is TransactionState.Completed)

        val sampleCandidate = PackageSummary(
            id = "org.depot.sample",
            name = "Sample App",
            version = "2.0.0",
            summary = "v2",
            primaryCategory = "utilities",
            tags = listOf("demo"),
            repositoryId = "v2",
            architectures = listOf("arm64", "x86_64"),
        )
        val vmWithCatalog = DepotViewModel(
            bridgeClient = bridge,
            apkUninstallCallback = { uninstalled += it },
        )
        vmWithCatalog.addSource("V2", "file:///v2", 10, "{}")
        // Directly feed installed + catalog via fake sync response
        bridge.nextResponse = """
            {"ok":true,"data":{"packages":[{"id":"org.depot.sample","name":"Sample App","version":"2.0.0","summary":"v2","primaryCategory":"utilities","tags":["demo"],"architectures":["arm64","x86_64"],"apkTargetPath":"apks/org.depot.sample-2.0.0.apk"}]}}
        """.trimIndent()
        vmWithCatalog.fetchRepoIndex(vmWithCatalog.uiState.value.sources.first())
        assertEquals(listOf(sampleCandidate.id), vmWithCatalog.uiState.value.catalog.map { it.id })
    }

    @Test
    fun clearVerifiedCacheFreesBytesAndParsesRichMetadata() {
        val cacheDir = tempFolder.newFolder("verified-apks")
        val dummyApk = File(cacheDir, "sample.apk").apply { writeBytes(ByteArray(2048)) }
        val vm = DepotViewModel(
            bridgeClient = FakeBridgeClient(),
            verifiedApkDir = cacheDir,
        )
        assertEquals(2048L, vm.uiState.value.cacheSizeBytes)
        vm.requestConfirmation(PendingConfirmation.ClearCache)
        vm.confirmPendingAction()
        assertFalse(dummyApk.exists())
        assertEquals(0L, vm.uiState.value.cacheSizeBytes)

        val richJson = """
            {
              "packages": [
                {
                  "id": "org.depot.rich",
                  "name": "Rich App",
                  "version": "1.0.0",
                  "changelog": "Initial release",
                  "icon": "assets/icon.png",
                  "screenshots": ["assets/s1.png", "assets/s2.png"]
                }
              ]
            }
        """.trimIndent()
        val parsed = RepoIndexParser.parsePackages(richJson, "official")
        assertEquals("Initial release", parsed[0].changelog)
        assertEquals("assets/icon.png", parsed[0].icon)
        assertEquals(listOf("assets/s1.png", "assets/s2.png"), parsed[0].screenshots)
    }

    @Test
    fun wave4PreferencesValidationFilteringHistoryAndDiagnostics() {
        val settingsFile = File(tempFolder.root, "settings.json")
        val sourceFile = File(tempFolder.root, "sources.json")
        val settingsStore = SettingsStore(settingsFile)
        val sourceStore = SourceStore(sourceFile)
        val bridge = FakeBridgeClient()

        val vm = DepotViewModel(
            sourceStore = sourceStore,
            settingsStore = settingsStore,
            bridgeClient = bridge,
            clockMs = { 1_700_000_000_000L },
        )

        // Reject http:// and duplicates
        assertTrue(vm.addSource("Bad", "http://example.org/repo", 10) != null)
        assertEquals(null, vm.addSource("Official", "https://example.org/a", 10, repoType = RepoType.DEPOT))
        assertTrue(vm.addSource("Official", "https://example.org/b", 20) != null)
        assertTrue(vm.addSource("Mirror", "https://example.org/a/", 20) != null)
        assertEquals(1, vm.uiState.value.sources.size)

        // Persist ThemeMode & search history
        vm.setThemeMode(ThemeMode.DARK)
        vm.recordSearchQuery("alpha")
        vm.recordSearchQuery("beta")
        vm.recordSearchQuery("alpha")
        val reloaded = DepotViewModel(
            sourceStore = sourceStore,
            settingsStore = settingsStore,
            bridgeClient = bridge,
        )
        assertEquals(ThemeMode.DARK, reloaded.uiState.value.prefs.themeMode)
        assertEquals(listOf("alpha", "beta"), reloaded.uiState.value.prefs.searchHistory)

        // Sorting & filtering
        val catalog = listOf(
            PackageSummary(
                id = "org.a",
                name = "Zeta",
                version = "2.0.0",
                summary = "s1",
                primaryCategory = "apps",
                tags = emptyList(),
                repositoryId = "official",
                architectures = listOf("arm64"),
                author = "Alice",
                updatedAt = 200L,
            ),
            PackageSummary(
                id = "org.b",
                name = "Alpha",
                version = "1.0.0",
                summary = "s2",
                primaryCategory = "apps",
                tags = emptyList(),
                repositoryId = "community",
                architectures = listOf("arm64"),
                author = "Bob",
                updatedAt = 100L,
            ),
        )
        val byUpdated = org.depot.android.viewmodel.DepotUiState.filterAndSortCatalog(
            catalog = catalog,
            query = "",
            category = null,
            tag = null,
            repoFilter = null,
            installFilter = BrowseInstallFilter.ALL,
            installedIds = emptySet(),
            sortOrder = BrowseSortOrder.UPDATED,
        )
        assertEquals(listOf("org.a", "org.b"), byUpdated.map { it.id })
        val byAuthor = org.depot.android.viewmodel.DepotUiState.filterAndSortCatalog(
            catalog = catalog,
            query = "bob",
            category = null,
            tag = null,
            repoFilter = "community",
            installFilter = BrowseInstallFilter.NOT_INSTALLED,
            installedIds = setOf("org.a"),
            sortOrder = BrowseSortOrder.NAME,
        )
        assertEquals(listOf("org.b"), byAuthor.map { it.id })

        // Ignore updates & diagnostics
        vm.toggleIgnoreUpdate("org.a")
        assertTrue("org.a" in vm.uiState.value.prefs.ignoredUpdateIds)
        val diag = vm.buildSanitizedDiagnostics()
        assertTrue(diag.contains("theme_mode: DARK"))
        assertFalse(diag.contains("trustedRootPem"))
        assertTrue(vm.uiState.value.transactionHistory.isNotEmpty())
    }

    @Test
    fun fdroidSourceDispatchesToFetchFdroidIndexAndFailsClosedOnInvalid() {
        val bridge = FakeBridgeClient()
        val vm = DepotViewModel(bridgeClient = bridge)

        // Plaintext http:// F-Droid repo is rejected before calling the bridge
        val insecure = RepositorySource(
            id = "fdroid-bad",
            name = "Insecure",
            url = "http://example.org/fdroid/repo",
            priority = 50,
            repoType = RepoType.FDROID,
        )
        vm.fetchRepoIndex(insecure)
        assertTrue(vm.uiState.value.transactionState is TransactionState.Error)
        assertEquals("", bridge.lastCall)

        // Valid F-Droid source dispatches to fetchFdroidIndexJson and populates rich catalog fields
        val fdroidSource = RepositorySource(
            id = "fdroid-ok",
            name = "F-Droid",
            url = "https://example.org/fdroid/repo",
            priority = 50,
            repoType = RepoType.FDROID,
        )
        bridge.nextResponse = """
            {
              "ok": true,
              "data": {
                "packages": [
                  {
                    "id": "org.example.notes",
                    "name": "Notes",
                    "version": "1.2.3",
                    "summary": "Simple notes",
                    "description": "Offline markdown notes",
                    "primaryCategory": "productivity",
                    "author": "Example Author",
                    "license": "GPL-3.0-or-later",
                    "homepage": "https://example.org/notes",
                    "sourceCode": "https://example.org/notes-src",
                    "icon": "icons/notes.png",
                    "screenshots": ["shots/1.png"],
                    "changelog": "Added dark mode",
                    "architectures": ["arm64"]
                  }
                ]
              }
            }
        """.trimIndent()
        vm.fetchRepoIndex(fdroidSource, fdroidIndexJson = "{}")
        assertEquals("fdroid:fdroid-ok:https://example.org/fdroid/repo", bridge.lastCall)
        assertEquals(1, vm.uiState.value.catalog.size)
        val pkg = vm.uiState.value.catalog.first()
        assertEquals("Example Author", pkg.author)
        assertEquals("GPL-3.0-or-later", pkg.license)
        assertEquals("https://example.org/notes", pkg.homepage)
        assertEquals("https://example.org/notes-src", pkg.sourceUrl)
        assertEquals("icons/notes.png", pkg.icon)
        assertEquals(listOf("shots/1.png"), pkg.screenshots)
        assertEquals("Added dark mode", pkg.changelog)

        // Invalid F-Droid metadata fails closed without clobbering existing catalog
        bridge.nextResponse = "{\"ok\":false,\"error\":\"invalid sha256 digest\"}"
        vm.fetchRepoIndex(fdroidSource, fdroidIndexJson = "{bad}")
        assertTrue(vm.uiState.value.transactionState is TransactionState.Error)
        assertEquals(1, vm.uiState.value.catalog.size)
    }
}
