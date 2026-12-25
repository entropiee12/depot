// SPDX-License-Identifier: GPL-3.0-or-later

package org.depot.android

import org.depot.android.data.model.RepositorySource
import org.junit.Assert.assertEquals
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
}
