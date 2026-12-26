// SPDX-License-Identifier: GPL-3.0-or-later

package org.depot.android.data.model

/**
 * Canonical ABI mapping matching `depot-format` and `rust/depot-jni`.
 */
enum class AbiMapping(
    val dpkArch: String,
    val androidAbi: String,
    val rustAndroidTarget: String,
) {
    ARM64(
        dpkArch = "arm64",
        androidAbi = "arm64-v8a",
        rustAndroidTarget = "aarch64-linux-android",
    ),
    X86_64(
        dpkArch = "x86_64",
        androidAbi = "x86_64",
        rustAndroidTarget = "x86_64-linux-android",
    ),
    ;

    companion object {
        fun fromAny(value: String): AbiMapping? = when (value.trim()) {
            "arm64", "aarch64", "arm64-v8a", "aarch64-linux-android" -> ARM64
            "x86_64", "amd64", "x86_64-linux-android" -> X86_64
            else -> null
        }

        val supportedAndroidAbis: Set<String> = entries.mapTo(linkedSetOf()) { it.androidAbi }
    }
}

enum class DistributionMode(val wireName: String, val bundlesLibdepot: Boolean) {
    APK("depot.apk", true),
    DPK("depot.dpk", false),
}

enum class PackageOrigin(val label: String) {
    ANDROID_PACKAGE_MANAGER("Android"),
    DEPOT_ENGINE("Depot"),
}

data class InstalledEntry(
    val id: String,
    val name: String,
    val versionName: String,
    val versionCode: Long,
    val origin: PackageOrigin,
    val category: String = "apps",
)

data class PackageSummary(
    val id: String,
    val name: String,
    val version: String,
    val summary: String,
    val primaryCategory: String,
    val tags: List<String>,
    val repositoryId: String,
    val architectures: List<String>,
    val license: String = "Unknown",
    val description: String = summary,
    val apkTargetPath: String = "",
    val sha256: String = "",
    val sizeBytes: Long = 0L,
)

data class UpdateItem(
    val id: String,
    val name: String,
    val currentVersion: String,
    val availableVersion: String,
    val repositoryId: String,
)

data class RepositorySource(
    val id: String,
    val name: String,
    val url: String,
    val priority: Int,
    val enabled: Boolean = true,
    val trustedRootPem: String = "",
) {
    companion object {
        /**
         * Returns enabled repositories ordered by ascending priority value
         * (lower number = higher precedence), breaking ties by id.
         */
        fun orderedEnabled(sources: List<RepositorySource>): List<RepositorySource> =
            sources
                .filter { it.enabled }
                .sortedWith(compareBy<RepositorySource> { it.priority }.thenBy { it.id })
    }
}

/**
 * Parsed envelope returned by `rust/depot-jni` (`{"ok":true,"data":...}` or
 * `{"ok":false,"error":"..."}`). Prevents surfacing failures as success.
 */
data class BridgeResponse(
    val ok: Boolean,
    val raw: String,
    val error: String? = null,
) {
    companion object {
        private val okTrueRegex = Regex("\"ok\"\\s*:\\s*true")
        private val okFalseRegex = Regex("\"ok\"\\s*:\\s*false")
        private val errorRegex = Regex("\"error\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")

        fun parse(json: String): BridgeResponse {
            val trimmed = json.trim()
            return when {
                okTrueRegex.containsMatchIn(trimmed) -> BridgeResponse(ok = true, raw = trimmed)
                okFalseRegex.containsMatchIn(trimmed) -> {
                    val match = errorRegex.find(trimmed)
                    val message = match?.groupValues?.get(1)?.let(::unescapeJsonString)
                        ?: trimmed.ifBlank { "Native bridge returned an error." }
                    BridgeResponse(ok = false, raw = trimmed, error = message)
                }
                else -> BridgeResponse(
                    ok = false,
                    raw = trimmed,
                    error = trimmed.ifBlank { "Malformed bridge response." },
                )
            }
        }

        private fun unescapeJsonString(input: String): String =
            buildString(input.length) {
                var i = 0
                while (i < input.length) {
                    val c = input[i]
                    if (c == '\\' && i + 1 < input.length) {
                        when (val next = input[i + 1]) {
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
    }
}

data class BridgeStatus(
    val nativeLoaded: Boolean,
    val engineVersion: String,
    val distributionMode: String,
    val supportedAbis: List<String>,
    val detail: String,
)

sealed interface TransactionState {
    data object Idle : TransactionState
    data class InProgress(val label: String) : TransactionState
    data class Completed(val message: String) : TransactionState
    data class Error(val message: String) : TransactionState
}

sealed interface PendingConfirmation {
    data class Install(val pkg: PackageSummary) : PendingConfirmation
    data class Update(val item: UpdateItem) : PendingConfirmation
    data class UpdateAll(val items: List<UpdateItem>) : PendingConfirmation
    data class Remove(val entry: InstalledEntry) : PendingConfirmation
    data class RemoveSource(val source: RepositorySource) : PendingConfirmation
}

sealed interface InstallResult {
    data class PendingUserAction(val sessionId: Int) : InstallResult
    data class Success(val sessionId: Int, val packageName: String?) : InstallResult
    data class Failure(val sessionId: Int, val status: Int, val message: String) : InstallResult
}

sealed interface InstallFlowState {
    data object Idle : InstallFlowState
    data class Downloading(val packageName: String) : InstallFlowState
    data class AwaitingUserConfirmation(val packageName: String, val sessionId: Int) : InstallFlowState
    data class Installed(val packageName: String) : InstallFlowState
    data class Cancelled(val packageName: String) : InstallFlowState
    data class Failed(val packageName: String, val message: String) : InstallFlowState
}

/**
 * Pure-Kotlin parser for verified repository `index.json` documents returned
 * by `DepotBridge.fetchRepoIndexJson`.
 */
object RepoIndexParser {
    private val objectRegex = Regex("\\{([^{}]*)\\}")

    fun parsePackages(json: String, repositoryId: String): List<PackageSummary> {
        val packagesStart = json.indexOf("\"packages\"")
        val slice = if (packagesStart >= 0) {
            val arrStart = json.indexOf('[', packagesStart)
            val arrEnd = json.lastIndexOf(']')
            if (arrStart >= 0 && arrEnd > arrStart) {
                json.substring(arrStart + 1, arrEnd)
            } else {
                return emptyList()
            }
        } else {
            return emptyList()
        }

        val results = mutableListOf<PackageSummary>()
        for (match in objectRegex.findAll(slice)) {
            val body = match.groupValues[1]
            val id = extractString(body, "id") ?: continue
            val name = extractString(body, "name") ?: id
            val version = extractString(body, "version") ?: continue
            val summary = extractString(body, "summary") ?: ""
            val primaryCategory = extractString(body, "primaryCategory")
                ?: extractString(body, "category")
                ?: "apps"
            val tags = extractStringArray(body, "tags")
            val architectures = extractStringArray(body, "architectures")
                .ifEmpty { listOf("arm64", "x86_64") }
            val license = extractString(body, "license") ?: "Unknown"
            val description = extractString(body, "description") ?: summary
            val apkTargetPath = extractString(body, "apkTargetPath") ?: ""
            val sha256 = extractString(body, "sha256") ?: ""
            val sizeBytes = extractLong(body, "sizeBytes") ?: 0L
            results += PackageSummary(
                id = id,
                name = name,
                version = version,
                summary = summary,
                primaryCategory = primaryCategory,
                tags = tags,
                repositoryId = repositoryId,
                architectures = architectures,
                license = license,
                description = description,
                apkTargetPath = apkTargetPath,
                sha256 = sha256,
                sizeBytes = sizeBytes,
            )
        }
        return results
    }

    private fun extractString(body: String, key: String): String? {
        val regex = Regex("\"$key\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
        return regex.find(body)?.groupValues?.get(1)?.let(::unescape)
    }

    private fun extractLong(body: String, key: String): Long? {
        val regex = Regex("\"$key\"\\s*:\\s*(\\d+)")
        return regex.find(body)?.groupValues?.get(1)?.toLongOrNull()
    }

    private fun extractStringArray(body: String, key: String): List<String> {
        val regex = Regex("\"$key\"\\s*:\\s*\\[([^\\]]*)\\]")
        val inner = regex.find(body)?.groupValues?.get(1) ?: return emptyList()
        return Regex("\"((?:\\\\.|[^\"\\\\])*)\"")
            .findAll(inner)
            .map { unescape(it.groupValues[1]) }
            .toList()
    }

    private fun unescape(input: String): String = buildString(input.length) {
        var i = 0
        while (i < input.length) {
            val c = input[i]
            if (c == '\\' && i + 1 < input.length) {
                when (val next = input[i + 1]) {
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
}
