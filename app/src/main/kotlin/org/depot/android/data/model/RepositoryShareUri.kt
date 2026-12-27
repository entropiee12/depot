// SPDX-License-Identifier: GPL-3.0-or-later

package org.depot.android.data.model

import java.net.URLDecoder
import java.net.URLEncoder

/**
 * QR-ready deep-link parser and formatter for `depot://repo?...` URIs.
 * Enforces `https://` or `file://` repository URLs and rejects malformed URIs.
 * Never auto-trusts or auto-adds repositories without explicit user confirmation.
 */
data class RepositoryShareRequest(
    val name: String,
    val url: String,
    val repoType: RepoType = RepoType.DEPOT,
    val priority: Int = 100,
    val fingerprint: String = "",
)

object RepositoryShareUri {
    const val SCHEME = "depot"
    const val HOST = "repo"

    fun format(source: RepositorySource): String {
        val params = linkedMapOf(
            "name" to source.name,
            "url" to source.url,
            "type" to source.repoType.wireName,
            "priority" to source.priority.toString(),
        )
        val query = params.entries.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
        }
        return "$SCHEME://$HOST?$query"
    }

    fun parse(rawUri: String): RepositoryShareRequest? {
        val trimmed = rawUri.trim()
        val prefix = "$SCHEME://$HOST?"
        if (!trimmed.startsWith(prefix, ignoreCase = true)) return null
        val queryPart = trimmed.substring(prefix.length).substringBefore('#')
        if (queryPart.isBlank()) return null

        val params = mutableMapOf<String, String>()
        for (pair in queryPart.split('&')) {
            val eq = pair.indexOf('=')
            if (eq <= 0) continue
            val key = runCatching { URLDecoder.decode(pair.substring(0, eq), "UTF-8") }.getOrNull() ?: continue
            val value = runCatching { URLDecoder.decode(pair.substring(eq + 1), "UTF-8") }.getOrNull() ?: continue
            params[key.lowercase()] = value.trim()
        }

        val url = params["url"]?.takeIf { it.isNotBlank() } ?: return null
        if (!RepositorySource.isAllowedUrl(url)) return null

        val name = params["name"]?.takeIf { it.isNotBlank() }
            ?: url.removePrefix("https://").removePrefix("file://").substringBefore('/').ifBlank { "Repository" }
        val repoType = RepoType.fromWire(params["type"] ?: "depot")
        val priority = params["priority"]?.toIntOrNull()?.coerceIn(1, 10_000) ?: 100
        val fp = params["fp"] ?: params["fingerprint"] ?: ""

        return RepositoryShareRequest(
            name = name,
            url = url,
            repoType = repoType,
            priority = priority,
            fingerprint = fp,
        )
    }
}
