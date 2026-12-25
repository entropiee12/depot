// SPDX-License-Identifier: GPL-3.0-or-later

package org.depot.android

import org.depot.android.data.model.AbiMapping
import org.depot.android.data.model.PackageSummary
import org.depot.android.data.model.RepositorySource
import org.depot.android.viewmodel.DepotUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DepotModelsTest {

    @Test
    fun orderedEnabledSortsByPriorityAndFiltersDisabled() {
        val sources = listOf(
            RepositorySource(id = "community", name = "Community", url = "https://example.org/c", priority = 200),
            RepositorySource(id = "disabled", name = "Disabled", url = "https://example.org/d", priority = 1, enabled = false),
            RepositorySource(id = "official", name = "Official", url = "https://example.org/o", priority = 100),
            RepositorySource(id = "alpha", name = "Alpha", url = "https://example.org/a", priority = 100),
        )

        val ordered = RepositorySource.orderedEnabled(sources)
        assertEquals(listOf("alpha", "official", "community"), ordered.map { it.id })
    }

    @Test
    fun abiMappingMatchesEcosystemContract() {
        assertEquals(AbiMapping.ARM64, AbiMapping.fromAny("arm64"))
        assertEquals(AbiMapping.ARM64, AbiMapping.fromAny("arm64-v8a"))
        assertEquals(AbiMapping.ARM64, AbiMapping.fromAny("aarch64-linux-android"))
        assertEquals(AbiMapping.X86_64, AbiMapping.fromAny("x86_64-linux-android"))
        assertNull(AbiMapping.fromAny("mips"))
    }

    @Test
    fun filterCatalogMatchesQueryCategoryAndTag() {
        val catalog = listOf(
            PackageSummary(
                id = "org.example.editor",
                name = "Note Editor",
                version = "1.2.0",
                summary = "Plain-text markdown notes",
                primaryCategory = "productivity",
                tags = listOf("markdown", "notes"),
                repositoryId = "official",
                architectures = listOf("arm64", "x86_64"),
            ),
            PackageSummary(
                id = "org.example.term",
                name = "Depot Term",
                version = "0.5.0",
                summary = "Terminal emulator",
                primaryCategory = "system",
                tags = listOf("shell", "cli"),
                repositoryId = "official",
                architectures = listOf("arm64"),
            ),
        )

        assertEquals(
            listOf("org.example.editor"),
            DepotUiState.filterCatalog(catalog, "note", "productivity", "markdown").map { it.id },
        )
        assertEquals(
            listOf("org.example.term"),
            DepotUiState.filterCatalog(catalog, "", null, "cli").map { it.id },
        )
    }
}
