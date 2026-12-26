// SPDX-License-Identifier: GPL-3.0-or-later

package org.depot.android

import java.io.File
import org.depot.android.data.model.RepositorySource
import org.depot.android.data.store.SourceStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SourceStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun roundTripsSourcesWithTrustedRootPemAndEscaping() {
        val file = File(tempFolder.root, "depot-sources.json")
        val store = SourceStore(file)
        val sources = listOf(
            RepositorySource(
                id = "official",
                name = "Official \"Main\" Repo",
                url = "https://repo.example.org/official",
                priority = 10,
                enabled = true,
                trustedRootPem = "line1\nline2\\end",
            ),
            RepositorySource(
                id = "community",
                name = "Community",
                url = "https://repo.example.org/community",
                priority = 200,
                enabled = false,
                trustedRootPem = "",
            ),
        )

        store.save(sources)
        val loaded = store.load()
        assertEquals(sources, loaded)
    }

    @Test
    fun missingOrCorruptFileReturnsEmptyList() {
        val missing = File(tempFolder.root, "does-not-exist.json")
        assertTrue(SourceStore(missing).load().isEmpty())

        val corrupt = File(tempFolder.root, "corrupt.json").apply {
            writeText("{not valid json")
        }
        assertTrue(SourceStore(corrupt).load().isEmpty())
    }
}
