// SPDX-License-Identifier: GPL-3.0-or-later

package org.depot.android.data.store

import java.io.File
import org.depot.android.data.model.ThemeMode

data class AppPreferences(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = true,
    val preserveConfigByDefault: Boolean = true,
    val allowOptionalDeps: Boolean = false,
    val backgroundChecksEnabled: Boolean = false,
    val checkIntervalHours: Int = 12,
    val wifiOnlyChecks: Boolean = true,
    val notificationsEnabled: Boolean = true,
    val searchHistory: List<String> = emptyList(),
    val ignoredUpdateIds: Set<String> = emptySet(),
)

/**
 * Zero-dependency JSON persistence store for user preferences
 * (`filesDir/depot-settings.json`). Testable directly on the JVM.
 */
class SettingsStore(private val file: File) {

    fun load(): AppPreferences {
        if (!file.exists()) return AppPreferences()
        val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return AppPreferences()
        if (text.isBlank()) return AppPreferences()
        return runCatching { decode(text) }.getOrDefault(AppPreferences())
    }

    fun save(prefs: AppPreferences) {
        file.parentFile?.mkdirs()
        val encoded = encode(prefs)
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(encoded, Charsets.UTF_8)
        if (!tmp.renameTo(file)) {
            file.writeText(encoded, Charsets.UTF_8)
            tmp.delete()
        }
    }

    companion object {
        const val MAX_SEARCH_HISTORY = 10

        fun encode(p: AppPreferences): String = buildString {
            append("{\n")
            append("  \"themeMode\": \"").append(p.themeMode.name).append("\",\n")
            append("  \"dynamicColor\": ").append(p.dynamicColor).append(",\n")
            append("  \"preserveConfigByDefault\": ").append(p.preserveConfigByDefault).append(",\n")
            append("  \"allowOptionalDeps\": ").append(p.allowOptionalDeps).append(",\n")
            append("  \"backgroundChecksEnabled\": ").append(p.backgroundChecksEnabled).append(",\n")
            append("  \"checkIntervalHours\": ").append(p.checkIntervalHours).append(",\n")
            append("  \"wifiOnlyChecks\": ").append(p.wifiOnlyChecks).append(",\n")
            append("  \"notificationsEnabled\": ").append(p.notificationsEnabled).append(",\n")
            append("  \"searchHistory\": ").append(encodeStringArray(p.searchHistory.take(MAX_SEARCH_HISTORY))).append(",\n")
            append("  \"ignoredUpdateIds\": ").append(encodeStringArray(p.ignoredUpdateIds.sorted())).append('\n')
            append('}')
        }

        fun decode(json: String): AppPreferences {
            val trimmed = json.trim()
            if (!trimmed.startsWith('{') || !trimmed.endsWith('}')) {
                throw IllegalArgumentException("Expected JSON object")
            }
            val themeName = extractString(trimmed, "themeMode") ?: ThemeMode.SYSTEM.name
            val themeMode = ThemeMode.entries.firstOrNull { it.name == themeName } ?: ThemeMode.SYSTEM
            return AppPreferences(
                themeMode = themeMode,
                dynamicColor = extractBoolean(trimmed, "dynamicColor") ?: true,
                preserveConfigByDefault = extractBoolean(trimmed, "preserveConfigByDefault") ?: true,
                allowOptionalDeps = extractBoolean(trimmed, "allowOptionalDeps") ?: false,
                backgroundChecksEnabled = extractBoolean(trimmed, "backgroundChecksEnabled") ?: false,
                checkIntervalHours = (extractInt(trimmed, "checkIntervalHours") ?: 12).coerceIn(1, 168),
                wifiOnlyChecks = extractBoolean(trimmed, "wifiOnlyChecks") ?: true,
                notificationsEnabled = extractBoolean(trimmed, "notificationsEnabled") ?: true,
                searchHistory = extractStringArray(trimmed, "searchHistory").take(MAX_SEARCH_HISTORY),
                ignoredUpdateIds = extractStringArray(trimmed, "ignoredUpdateIds").toSet(),
            )
        }

        private fun encodeStringArray(items: List<String>): String =
            items.joinToString(prefix = "[", postfix = "]") { "\"${escapeJson(it)}\"" }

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

        private fun extractBoolean(body: String, key: String): Boolean? =
            Regex("\"$key\"\\s*:\\s*(true|false)")
                .find(body)?.groupValues?.get(1)?.toBooleanStrictOrNull()

        private fun extractStringArray(body: String, key: String): List<String> {
            val inner = Regex("\"$key\"\\s*:\\s*\\[([^\\]]*)\\]")
                .find(body)?.groupValues?.get(1) ?: return emptyList()
            return Regex("\"((?:\\\\.|[^\"\\\\])*)\"")
                .findAll(inner)
                .map { unescapeJson(it.groupValues[1]) }
                .filter { it.isNotBlank() }
                .toList()
        }
    }
}
