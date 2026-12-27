// SPDX-License-Identifier: GPL-3.0-or-later

package org.depot.android

import org.depot.android.data.model.BrowseInstallFilter
import org.depot.android.data.model.BrowseSortOrder
import org.depot.android.data.model.RepoIndexParser
import org.depot.android.viewmodel.DepotUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DepotPerfTest {

    private fun buildIndexJson(count: Int): String = buildString(count * 240) {
        append("{\"packages\":[")
        for (i in 0 until count) {
            if (i > 0) append(',')
            append("{\"id\":\"org.bench.app")
            append(i)
            append("\",\"name\":\"Bench App ")
            append(i)
            append("\",\"version\":\"")
            append((i % 5) + 1)
            append('.')
            append(i % 10)
            append(".0\",\"summary\":\"Benchmark package ")
            append(i)
            append("\",\"primaryCategory\":\"")
            append(if (i % 2 == 0) "utilities" else "productivity")
            append("\",\"tags\":[\"bench\",\"t")
            append(i % 8)
            append("\"],\"author\":\"Author ")
            append(i % 20)
            append("\",\"updatedAt\":")
            append(1_700_000_000L + i)
            append('}')
        }
        append("]}")
    }

    @Test
    fun benchmarkParseFilterAndSortFor100_1k_10k() {
        for (count in listOf(100, 1_000, 10_000)) {
            val json = buildIndexJson(count)

            val parseStart = System.nanoTime()
            val packages = RepoIndexParser.parsePackages(json, "bench")
            val parseMs = (System.nanoTime() - parseStart) / 1_000_000.0
            assertEquals(count, packages.size)

            val filterStart = System.nanoTime()
            val filtered = DepotUiState.filterAndSortCatalog(
                catalog = packages,
                query = "app4",
                category = "utilities",
                tag = null,
                repoFilter = "bench",
                installFilter = BrowseInstallFilter.ALL,
                installedIds = emptySet(),
                sortOrder = BrowseSortOrder.UPDATED,
            )
            val filterMs = (System.nanoTime() - filterStart) / 1_000_000.0
            assertTrue(filtered.isNotEmpty())

            println("PERF count=$count parseMs=${"%.2f".format(parseMs)} filterSortMs=${"%.2f".format(filterMs)} matched=${filtered.size}")
        }
    }
}
