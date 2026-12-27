// SPDX-License-Identifier: GPL-3.0-or-later

package org.depot.android

import java.io.File
import org.depot.android.data.store.DownloadItem
import org.depot.android.data.store.DownloadQueueStore
import org.depot.android.data.store.DownloadState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DownloadQueueStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun roundTripsQueueAndDeduplicatesActiveItems() {
        val file = File(tempFolder.root, "depot-downloads.json")
        val store = DownloadQueueStore(file)
        val item = DownloadItem(
            id = "official:org.example.app:1.0.0",
            packageId = "org.example.app",
            name = "Example \"App\"",
            version = "1.0.0",
            repositoryId = "official",
            targetPath = "apks/example-1.0.0.apk",
            state = DownloadState.DOWNLOADING,
            bytesDownloaded = 1024L,
            totalBytes = 4096L,
            updatedAtMs = 1_700_000_000_000L,
        )

        val once = DownloadQueueStore.enqueueUnique(emptyList(), item)
        val twice = DownloadQueueStore.enqueueUnique(once, item.copy(id = "dup-id"))
        assertEquals(1, twice.size)

        store.save(twice)
        assertEquals(twice, store.load())

        val twoActive = once + item.copy(
            id = "second",
            packageId = "org.example.two",
            state = DownloadState.VERIFYING,
        )
        assertFalse(DownloadQueueStore.canStartAnother(twoActive))
        assertTrue(DownloadQueueStore.canStartAnother(once))
    }

    @Test
    fun cleansStaleTmpFilesOnly() {
        val dir = tempFolder.newFolder("verified-apks")
        val tmp1 = File(dir, "a.apk.tmp").apply { writeText("partial") }
        val tmp2 = File(dir, "b.tmp").apply { writeText("partial") }
        val good = File(dir, "ok.apk").apply { writeText("verified") }

        val removed = DownloadQueueStore.cleanupStaleTmpFiles(dir)
        assertEquals(2, removed)
        assertFalse(tmp1.exists())
        assertFalse(tmp2.exists())
        assertTrue(good.exists())
    }
}
