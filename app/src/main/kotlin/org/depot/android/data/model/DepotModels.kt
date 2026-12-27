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

enum class ThemeMode(val label: String) {
    SYSTEM("System"),
    LIGHT("Light"),
    DARK("Dark"),
}

enum class BrowseSortOrder(val label: String) {
    NAME("Name"),
    VERSION("Version"),
    UPDATED("Updated"),
}

enum class InstalledFilter(val label: String) {
    ALL("All"),
    USER("User"),
    MANAGED("Managed"),
}

enum class BrowseInstallFilter(val label: String) {
    ALL("All"),
    INSTALLED("Installed"),
    NOT_INSTALLED("Not installed"),
}

enum class RepoType(val wireName: String, val label: String) {
    DEPOT("depot", "Depot"),
    FDROID("fdroid", "F-Droid"),
    ;

    companion object {
        fun fromWire(value: String): RepoType =
            if (value.trim().equals("fdroid", ignoreCase = true)) FDROID else DEPOT
    }
}

data class TransactionRecord(
    val timestampMs: Long,
    val action: String,
    val outcome: String,
    val detail: String,
)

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
    val isSystemApp: Boolean = false,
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
    val changelog: String = "",
    val icon: String = "",
    val screenshots: List<String> = emptyList(),
    val author: String = "",
    val homepage: String = "",
    val sourceUrl: String = "",
    val updatedAt: Long = 0L,
    val dependencies: List<String> = emptyList(),
    val conflicts: List<String> = emptyList(),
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
    val repoType: RepoType = RepoType.DEPOT,
    val lastRefreshedMs: Long = 0L,
    val packageCount: Int = 0,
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

        /** Validates that a repository URL uses `https://` or `file://`. */
        fun isAllowedUrl(url: String): Boolean {
            val trimmed = url.trim().lowercase()
            return trimmed.startsWith("https://") || trimmed.startsWith("file://")
        }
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
    data object ClearCache : PendingConfirmation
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
 * Parser for verified repository `index.json` documents returned by
 * `DepotBridge.fetchRepoIndexJson`. Uses Android's built-in `org.json`
 * (zero extra production APK dependencies; `org.json:json` on JVM unit tests).
 */
object RepoIndexParser {
    fun parsePackages(json: String, repositoryId: String): List<PackageSummary> {
        val root = try {
            org.json.JSONObject(json)
        } catch (_: org.json.JSONException) {
            return emptyList()
        }

        val payload = root.optJSONObject("data") ?: root
        val packagesArray = payload.optJSONArray("packages") ?: return emptyList()

        val results = mutableListOf<PackageSummary>()
        for (i in 0 until packagesArray.length()) {
            val obj = packagesArray.optJSONObject(i) ?: continue
            val id = obj.optString("id").trim()
            val version = obj.optString("version").trim()
            if (id.isEmpty() || version.isEmpty()) continue

            val name = obj.optString("name").ifBlank { id }
            val summary = obj.optString("summary", "")
            val primaryCategory = obj.optString("primaryCategory")
                .ifBlank { obj.optString("category") }
                .ifBlank { "apps" }
            val tags = readStringArray(obj.optJSONArray("tags"))
            val architectures = readStringArray(obj.optJSONArray("architectures"))
                .ifEmpty { listOf("arm64", "x86_64") }
            val license = obj.optString("license").ifBlank { "Unknown" }
            val description = obj.optString("description").ifBlank { summary }
            val apkTargetPath = obj.optString("apkTargetPath", "")
            val sha256 = obj.optString("sha256", "")
            val sizeBytes = obj.optLong("sizeBytes", 0L)
            val changelog = obj.optString("changelog", "")
            val icon = obj.optString("icon", "")
            val screenshots = readStringArray(obj.optJSONArray("screenshots"))
            val author = obj.optString("author", "")
            val homepage = obj.optString("homepage", "")
            val sourceUrl = obj.optString("sourceUrl")
                .ifBlank { obj.optString("sourceCode") }
            val updatedAt = obj.optLong("updatedAt", 0L)
            val dependencies = readStringArray(obj.optJSONArray("dependencies"))
            val conflicts = readStringArray(obj.optJSONArray("conflicts"))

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
                changelog = changelog,
                icon = icon,
                screenshots = screenshots,
                author = author,
                homepage = homepage,
                sourceUrl = sourceUrl,
                updatedAt = updatedAt,
                dependencies = dependencies,
                conflicts = conflicts,
            )
        }
        return results
    }

    private fun readStringArray(array: org.json.JSONArray?): List<String> {
        if (array == null) return emptyList()
        return buildList(array.length()) {
            for (i in 0 until array.length()) {
                val value = array.optString(i)
                if (value.isNotBlank()) add(value)
            }
        }
    }
}
