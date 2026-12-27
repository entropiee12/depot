// SPDX-License-Identifier: GPL-3.0-or-later

package org.depot.android

import java.io.File
import org.depot.android.data.model.ThemeMode
import org.depot.android.data.store.AppPreferences
import org.depot.android.data.store.SettingsStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SettingsStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun roundTripsPreferencesAndCapsSearchHistory() {
        val file = File(tempFolder.root, "depot-settings.json")
        val store = SettingsStore(file)
        val history = (1..15).map { "term $it" }
        val prefs = AppPreferences(
            themeMode = ThemeMode.DARK,
            dynamicColor = false,
            preserveConfigByDefault = false,
            allowOptionalDeps = true,
            backgroundChecksEnabled = true,
            checkIntervalHours = 24,
            wifiOnlyChecks = false,
            notificationsEnabled = false,
            searchHistory = history,
            ignoredUpdateIds = setOf("org.example.b", "org.example.a"),
        )

        store.save(prefs)
        val loaded = store.load()
        assertEquals(ThemeMode.DARK, loaded.themeMode)
        assertFalse(loaded.dynamicColor)
        assertFalse(loaded.preserveConfigByDefault)
        assertTrue(loaded.allowOptionalDeps)
        assertTrue(loaded.backgroundChecksEnabled)
        assertEquals(24, loaded.checkIntervalHours)
        assertFalse(loaded.wifiOnlyChecks)
        assertFalse(loaded.notificationsEnabled)
        assertEquals(SettingsStore.MAX_SEARCH_HISTORY, loaded.searchHistory.size)
        assertEquals("term 1", loaded.searchHistory.first())
        assertEquals(setOf("org.example.a", "org.example.b"), loaded.ignoredUpdateIds)
    }

    @Test
    fun missingOrCorruptFileReturnsDefaults() {
        val missing = File(tempFolder.root, "missing.json")
        assertEquals(AppPreferences(), SettingsStore(missing).load())

        val corrupt = File(tempFolder.root, "corrupt.json").apply {
            writeText("not-json")
        }
        assertEquals(AppPreferences(), SettingsStore(corrupt).load())
    }
}
