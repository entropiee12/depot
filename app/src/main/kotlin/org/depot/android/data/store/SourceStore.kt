// SPDX-License-Identifier: GPL-3.0-or-later

package org.depot.android.data.store

import java.io.File
import org.depot.android.data.model.RepoType
import org.depot.android.data.model.RepositorySource

/**
 * Lightweight, zero-dependency JSON persistence store for configured
 * [RepositorySource] entries (`filesDir/depot-sources.json`).
 *
 * Uses pure Kotlin stdlib so persistence round-trips are testable directly on
 * the JVM without Android stub dependencies.
 */
class SourceStore(private val file: File) {

    fun load(): List<RepositorySource> {
        if (!file.exists()) return emptyList()
        val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return emptyList()
        if (text.isBlank()) return emptyList()
        return runCatching { decodeSources(text) }.getOrDefault(emptyList())
    }

    fun save(sources: List<RepositorySource>) {
        file.parentFile?.mkdirs()
        val encoded = encodeSources(sources)
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(encoded, Charsets.UTF_8)
        if (!tmp.renameTo(file)) {
            file.writeText(encoded, Charsets.UTF_8)
            tmp.delete()
        }
    }

    companion object {
        fun encodeSources(sources: List<RepositorySource>, includeTrustRoot: Boolean = true): String =
            buildString {
                append("[\n")
                sources.forEachIndexed { index, s ->
                    append("  {\n")
                    append("    \"id\": \"").append(escapeJson(s.id)).append("\",\n")
                    append("    \"name\": \"").append(escapeJson(s.name)).append("\",\n")
                    append("    \"url\": \"").append(escapeJson(s.url)).append("\",\n")
                    append("    \"priority\": ").append(s.priority).append(",\n")
                    append("    \"enabled\": ").append(s.enabled).append(",\n")
                    append("    \"repoType\": \"").append(s.repoType.wireName).append("\",\n")
                    append("    \"lastRefreshedMs\": ").append(s.lastRefreshedMs).append(",\n")
                    append("    \"packageCount\": ").append(s.packageCount)
                    if (includeTrustRoot) {
                        append(",\n    \"trustedRootPem\": \"").append(escapeJson(s.trustedRootPem)).append("\"\n")
                    } else {
                        append('\n')
                    }
                    append("  }")
                    if (index + 1 < sources.size) append(',')
                    append('\n')
                }
                append(']')
            }

        /** Exports non-sensitive repository definitions (omits trust keys/roots). */
        fun exportNonSensitiveJson(sources: List<RepositorySource>): String =
            encodeSources(sources, includeTrustRoot = false)

        /**
         * Imports non-sensitive repository entries. Rejects insecure URLs
         * (only `https://` and `file://` allowed) and skips duplicates by ID/URL.
         */
        fun importNonSensitiveJson(
            json: String,
            existing: List<RepositorySource>,
        ): List<RepositorySource> {
            val parsed = decodeSources(json)
            val existingIds = existing.map { it.id.lowercase() }.toMutableSet()
            val existingUrls = existing.map { it.url.trimEnd('/').lowercase() }.toMutableSet()
            val added = mutableListOf<RepositorySource>()
            for (src in parsed) {
                if (!RepositorySource.isAllowedUrl(src.url)) continue
                val normId = src.id.lowercase()
                val normUrl = src.url.trimEnd('/').lowercase()
                if (normId in existingIds || normUrl in existingUrls) continue
                existingIds += normId
                existingUrls += normUrl
                added += src.copy(trustedRootPem = "", lastRefreshedMs = 0L, packageCount = 0)
            }
            return added
        }

        fun decodeSources(json: String): List<RepositorySource> {
            val trimmed = json.trim()
            if (!trimmed.startsWith('[') || !trimmed.endsWith(']')) {
                throw IllegalArgumentException("Expected JSON array")
            }
            val result = mutableListOf<RepositorySource>()
            val objectRegex = Regex("\\{(.*?)\\}", setOf(RegexOption.DOT_MATCHES_ALL))
            for (match in objectRegex.findAll(trimmed)) {
                val body = match.groupValues[1]
                val id = extractString(body, "id") ?: continue
                val name = extractString(body, "name") ?: id
                val url = extractString(body, "url") ?: continue
                val priority = extractInt(body, "priority") ?: 100
                val enabled = extractBoolean(body, "enabled") ?: true
                val trustedRootPem = extractString(body, "trustedRootPem") ?: ""
                val repoType = RepoType.fromWire(extractString(body, "repoType") ?: "depot")
                val lastRefreshedMs = extractLong(body, "lastRefreshedMs") ?: 0L
                val packageCount = extractInt(body, "packageCount") ?: 0
                result += RepositorySource(
                    id = id,
                    name = name,
                    url = url,
                    priority = priority,
                    enabled = enabled,
                    trustedRootPem = trustedRootPem,
                    repoType = repoType,
                    lastRefreshedMs = lastRefreshedMs,
                    packageCount = packageCount,
                )
            }
            return result
        }

        private fun escapeJson(value: String): String = buildString(value.length) {
            for (c in value) {
                when (c) {
                    '"' -> append("\\\"")
                    '\\' -> append("\\\\")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> append(c)
                }
            }
        }

        private fun unescapeJson(value: String): String = buildString(value.length) {
            var i = 0
            while (i < value.length) {
                val c = value[i]
                if (c == '\\' && i + 1 < value.length) {
                    when (val next = value[i + 1]) {
                        '"' -> append('"')
                        '\\' -> append('\\')
                        'n' -> append('\n')
                        'r' -> append('\r')
                        't' -> append('\t')
                        else -> append(next)
                    }
                    i += 2
                } else {
                    append(c)
                    i++
                }
            }
        }

        private fun extractString(body: String, key: String): String? =
            Regex("\"$key\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
                .find(body)?.groupValues?.get(1)?.let(::unescapeJson)

        private fun extractInt(body: String, key: String): Int? =
            Regex("\"$key\"\\s*:\\s*(-?\\d+)")
                .find(body)?.groupValues?.get(1)?.toIntOrNull()

        private fun extractLong(body: String, key: String): Long? =
            Regex("\"$key\"\\s*:\\s*(-?\\d+)")
                .find(body)?.groupValues?.get(1)?.toLongOrNull()

        private fun extractBoolean(body: String, key: String): Boolean? =
            Regex("\"$key\"\\s*:\\s*(true|false)")
                .find(body)?.groupValues?.get(1)?.toBooleanStrictOrNull()
    }
}
