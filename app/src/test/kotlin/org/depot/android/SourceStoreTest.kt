// SPDX-License-Identifier: GPL-3.0-or-later

package org.depot.android

import java.io.File
import org.depot.android.data.model.RepoType
import org.depot.android.data.model.RepositorySource
import org.depot.android.data.store.SourceStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
                repoType = RepoType.DEPOT,
                lastRefreshedMs = 1_700_000_000_000L,
                packageCount = 42,
            ),
            RepositorySource(
                id = "fdroid",
                name = "F-Droid",
                url = "https://f-droid.org/repo",
                priority = 200,
                enabled = false,
                trustedRootPem = "",
                repoType = RepoType.FDROID,
                lastRefreshedMs = 0L,
                packageCount = 0,
            ),
        )

        store.save(sources)
        val loaded = store.load()
        assertEquals(sources, loaded)
    }

    @Test
    fun exportOmitsTrustRootsAndImportRejectsInsecureAndDuplicates() {
        val existing = listOf(
            RepositorySource(
                id = "official",
                name = "Official",
                url = "https://repo.example.org/official",
                priority = 10,
                enabled = true,
                trustedRootPem = "SECRET-ROOT-JSON",
                repoType = RepoType.DEPOT,
            ),
        )
        val exported = SourceStore.exportNonSensitiveJson(existing)
        assertFalse(exported.contains("trustedRootPem"))
        assertFalse(exported.contains("SECRET-ROOT-JSON"))

        val candidateJson = """
            [
              {"id":"official","name":"Official Dup","url":"https://other.example.org","priority":10,"enabled":true,"repoType":"depot"},
              {"id":"url-dup","name":"URL Dup","url":"https://repo.example.org/official/","priority":20,"enabled":true,"repoType":"depot"},
              {"id":"insecure","name":"HTTP Repo","url":"http://insecure.example.org/repo","priority":30,"enabled":true,"repoType":"fdroid"},
              {"id":"valid-fdroid","name":"Valid F-Droid","url":"https://f-droid.org/repo","priority":50,"enabled":true,"repoType":"fdroid"}
            ]
        """.trimIndent()
        val imported = SourceStore.importNonSensitiveJson(candidateJson, existing)
        assertEquals(1, imported.size)
        assertEquals("valid-fdroid", imported[0].id)
        assertEquals(RepoType.FDROID, imported[0].repoType)
        assertEquals("", imported[0].trustedRootPem)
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
