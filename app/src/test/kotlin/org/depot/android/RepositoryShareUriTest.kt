// SPDX-License-Identifier: GPL-3.0-or-later

package org.depot.android

import org.depot.android.data.model.RepoType
import org.depot.android.data.model.RepositoryShareUri
import org.depot.android.data.model.RepositorySource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RepositoryShareUriTest {

    @Test
    fun formatAndParseRoundTrip() {
        val source = RepositorySource(
            id = "fdroid-main",
            name = "My F-Droid Repo",
            url = "https://example.org/fdroid/repo",
            priority = 50,
            repoType = RepoType.FDROID,
        )
        val uri = RepositoryShareUri.format(source)
        val parsed = RepositoryShareUri.parse(uri)!!
        assertEquals("My F-Droid Repo", parsed.name)
        assertEquals("https://example.org/fdroid/repo", parsed.url)
        assertEquals(RepoType.FDROID, parsed.repoType)
        assertEquals(50, parsed.priority)
    }

    @Test
    fun rejectsInsecureAndMalformedUris() {
        assertNull(RepositoryShareUri.parse("depot://repo?name=Bad&url=http://example.org/repo"))
        assertNull(RepositoryShareUri.parse("depot://repo?name=MissingUrl"))
        assertNull(RepositoryShareUri.parse("https://example.org/not-a-depot-uri"))
        assertNull(RepositoryShareUri.parse("depot://repo"))
    }
}
