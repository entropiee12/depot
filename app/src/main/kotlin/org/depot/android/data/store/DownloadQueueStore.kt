// SPDX-License-Identifier: GPL-3.0-or-later

package org.depot.android.data.store

import java.io.File

enum class DownloadState(val label: String) {
    QUEUED("Queued"),
    DOWNLOADING("Downloading"),
    VERIFYING("Verifying"),
    READY_TO_INSTALL("Ready to install"),
    WAITING_FOR_CONFIRMATION("Waiting for confirmation"),
    INSTALLING("Installing"),
    COMPLETED("Completed"),
    CANCELLED("Cancelled"),
    FAILED("Failed"),
    ;

    val isActive: Boolean
        get() = this in setOf(QUEUED, DOWNLOADING, VERIFYING, READY_TO_INSTALL, WAITING_FOR_CONFIRMATION, INSTALLING)
}

data class DownloadItem(
    val id: String,
    val packageId: String,
    val name: String,
    val version: String,
    val repositoryId: String,
    val targetPath: String,
    val state: DownloadState = DownloadState.QUEUED,
    val bytesDownloaded: Long = 0L,
    val totalBytes: Long = 0L,
    val error: String = "",
    val updatedAtMs: Long = 0L,
)

/**
 * Zero-dependency persistent download queue store (`filesDir/depot-downloads.json`).
 * Survives restart/process death, prevents duplicate active entries, and cleans
 * stale `.tmp` files from verified APK cache directories.
 */
class DownloadQueueStore(private val file: File) {

    fun load(): List<DownloadItem> {
        if (!file.exists()) return emptyList()
        val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return emptyList()
        if (text.isBlank()) return emptyList()
        return runCatching { decode(text) }.getOrDefault(emptyList())
    }

    fun save(items: List<DownloadItem>) {
        file.parentFile?.mkdirs()
        val encoded = encode(items)
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(encoded, Charsets.UTF_8)
        if (!tmp.renameTo(file)) {
            file.writeText(encoded, Charsets.UTF_8)
            tmp.delete()
        }
    }

    companion object {
        const val MAX_CONCURRENT_DOWNLOADS = 2

        /** Removes orphaned `.tmp` partial downloads left behind after process death. */
        fun cleanupStaleTmpFiles(dir: File?): Int {
            if (dir == null || !dir.exists()) return 0
            var removed = 0
            dir.listFiles()?.forEach { child ->
                if (child.isFile && child.name.endsWith(".tmp") && child.delete()) {
                    removed++
                }
            }
            return removed
        }

        /** Adds [item] unless an active entry for the same `packageId` + `version` exists. */
        fun enqueueUnique(
            queue: List<DownloadItem>,
            item: DownloadItem,
        ): List<DownloadItem> {
            val dup = queue.any {
                it.packageId == item.packageId &&
                    it.version == item.version &&
                    it.state.isActive
            }
            return if (dup) queue else queue + item
        }

        /** Returns true when another download slot is available under [MAX_CONCURRENT_DOWNLOADS]. */
        fun canStartAnother(queue: List<DownloadItem>): Boolean =
            queue.count { it.state == DownloadState.DOWNLOADING || it.state == DownloadState.VERIFYING } < MAX_CONCURRENT_DOWNLOADS

        fun encode(items: List<DownloadItem>): String = buildString {
            append("[\n")
            items.forEachIndexed { idx, item ->
                append("  {\n")
                append("    \"id\": \"").append(esc(item.id)).append("\",\n")
                append("    \"packageId\": \"").append(esc(item.packageId)).append("\",\n")
                append("    \"name\": \"").append(esc(item.name)).append("\",\n")
                append("    \"version\": \"").append(esc(item.version)).append("\",\n")
                append("    \"repositoryId\": \"").append(esc(item.repositoryId)).append("\",\n")
                append("    \"targetPath\": \"").append(esc(item.targetPath)).append("\",\n")
                append("    \"state\": \"").append(item.state.name).append("\",\n")
                append("    \"bytesDownloaded\": ").append(item.bytesDownloaded).append(",\n")
                append("    \"totalBytes\": ").append(item.totalBytes).append(",\n")
                append("    \"error\": \"").append(esc(item.error)).append("\",\n")
                append("    \"updatedAtMs\": ").append(item.updatedAtMs).append('\n')
                append("  }")
                if (idx + 1 < items.size) append(',')
                append('\n')
            }
            append(']')
        }

        fun decode(json: String): List<DownloadItem> {
            val trimmed = json.trim()
            if (!trimmed.startsWith('[') || !trimmed.endsWith(']')) {
                throw IllegalArgumentException("Expected JSON array")
            }
            val result = mutableListOf<DownloadItem>()
            val objRegex = Regex("\\{(.*?)\\}", setOf(RegexOption.DOT_MATCHES_ALL))
            for (match in objRegex.findAll(trimmed)) {
                val body = match.groupValues[1]
                val id = str(body, "id") ?: continue
                val packageId = str(body, "packageId") ?: continue
                val name = str(body, "name") ?: packageId
                val version = str(body, "version") ?: ""
                val repositoryId = str(body, "repositoryId") ?: ""
                val targetPath = str(body, "targetPath") ?: ""
                val stateName = str(body, "state") ?: DownloadState.QUEUED.name
                val state = DownloadState.entries.firstOrNull { it.name == stateName }
                    ?: DownloadState.FAILED
                result += DownloadItem(
                    id = id,
                    packageId = packageId,
                    name = name,
                    version = version,
                    repositoryId = repositoryId,
                    targetPath = targetPath,
                    state = state,
                    bytesDownloaded = lng(body, "bytesDownloaded") ?: 0L,
                    totalBytes = lng(body, "totalBytes") ?: 0L,
                    error = str(body, "error") ?: "",
                    updatedAtMs = lng(body, "updatedAtMs") ?: 0L,
                )
            }
            return result
        }

        private fun esc(s: String): String = buildString(s.length) {
            for (c in s) {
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

        private fun unesc(s: String): String = buildString(s.length) {
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (c == '\\' && i + 1 < s.length) {
                    when (val n = s[i + 1]) {
                        '"' -> append('"')
                        '\\' -> append('\\')
                        'n' -> append('\n')
                        'r' -> append('\r')
                        't' -> append('\t')
                        else -> append(n)
                    }
                    i += 2
                } else {
                    append(c)
                    i++
                }
            }
        }

        private fun str(body: String, key: String): String? =
            Regex("\"$key\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
                .find(body)?.groupValues?.get(1)?.let(::unesc)

        private fun lng(body: String, key: String): Long? =
            Regex("\"$key\"\\s*:\\s*(-?\\d+)")
                .find(body)?.groupValues?.get(1)?.toLongOrNull()
    }
}
