package com.winlator.cmod.steam

import android.content.Context
import android.util.Log
import com.winlator.cmod.container.Shortcut
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

object SteamInputOptions {
    private const val TAG = "SteamInputOptions"
    private const val SETTING = "UseSteamControllerConfig"
    private fun prefs(context: Context) = context.getSharedPreferences("steam-settings", 0)

    fun enabled(context: Context, appId: Int): Boolean =
        prefs(context).getBoolean("steam-input-$appId", false)

    fun setEnabled(context: Context, appId: Int, enabled: Boolean) {
        require(appId > 0) { "Invalid Steam app ID" }
        prefs(context).edit().putBoolean("steam-input-$appId", enabled).apply()
    }

    fun apply(context: Context, shortcut: Shortcut, appId: Int) {
        val steamId = SteamCredentials.load(context)?.optLong("id") ?: return
        val accountId = steamId and 0xffffffffL
        val localConfig = File(
            shortcut.container.rootDir,
            ".wine/drive_c/Program Files (x86)/Steam/userdata/$accountId/config/localconfig.vdf"
        )
        try {
            val oldText = if (localConfig.isFile) localConfig.readText() else ""
            val enabled = enabled(context, appId)
            if (!enabled && !localConfig.isFile) return
            val updated = if (enabled) withAppSetting(oldText, appId, SETTING, "2")
                else withoutAppSetting(oldText, appId, SETTING)
            if (updated == oldText) return
            val parent = checkNotNull(localConfig.parentFile)
            check(parent.mkdirs() || parent.isDirectory) { "Could not create Steam configuration folder" }
            val staged = File(parent, "${localConfig.name}.staged")
            staged.writeText(updated)
            if (localConfig.isFile && localConfig.readText() != oldText) {
                staged.delete()
                error("Steam configuration changed while applying the setting")
            }
            Files.move(staged.toPath(), localConfig.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (error: Exception) {
            Log.w(TAG, "Could not apply Steam Input for app $appId", error)
        }
    }

    internal fun withoutAppSetting(text: String, appId: Int, key: String): String {
        val app = sectionBounds(text, listOf("UserLocalConfigStore", "apps", Integer.toUnsignedString(appId)))
            ?: return text
        val entry = scalarEntryBounds(text, app.first, app.second, key) ?: return text
        val lineStart = text.lastIndexOf('\n', entry.first - 1) + 1
        val lineEnd = text.indexOf('\n', entry.second).let { if (it < 0) text.length else it }
        val onlyEntryOnLine = text.substring(lineStart, entry.first).all(Char::isWhitespace) &&
            text.substring(entry.second, lineEnd).all(Char::isWhitespace)
        return if (onlyEntryOnLine) {
            text.removeRange(lineStart, if (lineEnd < text.length) lineEnd + 1 else lineEnd)
        } else {
            text.removeRange(entry.first, entry.second)
        }
    }

    internal fun withAppSetting(text: String, appId: Int, key: String, value: String): String {
        var updated = text
        if (updated.isBlank()) {
            updated = "\"UserLocalConfigStore\"\n{\n}\n"
        }
        check(sectionBounds(updated, listOf("UserLocalConfigStore")) != null) {
            "Steam local configuration has no UserLocalConfigStore section"
        }
        val path = listOf("apps", Integer.toUnsignedString(appId))
        for (depth in path.indices) {
            val parentPath = listOf("UserLocalConfigStore") + path.take(depth)
            val childPath = parentPath + path[depth]
            val parent = sectionBounds(updated, parentPath)
                ?: error("Steam local configuration is missing its parent section")
            if (sectionBounds(updated, childPath) == null) {
                val indent = "\t".repeat(depth + 1)
                updated = updated.substring(0, parent.second) +
                    "\n$indent\"${escape(path[depth])}\"\n$indent{\n$indent}\n" +
                    updated.substring(parent.second)
            }
        }

        val app = sectionBounds(updated, listOf("UserLocalConfigStore") + path)
            ?: error("Could not create Steam app settings")
        val scalar = scalarValueBounds(updated, app.first, app.second, key)
        val escapedValue = "\"${escape(value)}\""
        return if (scalar != null) {
            updated.replaceRange(scalar.first, scalar.second, escapedValue)
        } else {
            val lineStart = updated.lastIndexOf('\n', app.second - 1).let { if (it < 0) app.second else it + 1 }
            val indent = updated.substring(lineStart, app.second) + "\t"
            updated.substring(0, app.second) + "\n$indent\"${escape(key)}\"\t\t$escapedValue\n" +
                updated.substring(app.second)
        }
    }

    private fun sectionBounds(text: String, path: List<String>): Pair<Int, Int>? {
        var from = 0
        var limit = text.length
        var bounds: Pair<Int, Int>? = null
        for (name in path) {
            val found = findChildSection(text, from, limit, name) ?: return null
            bounds = found
            from = found.first
            limit = found.second
        }
        return bounds
    }

    private fun findChildSection(text: String, from: Int, limit: Int, name: String): Pair<Int, Int>? {
        var cursor = from
        while (cursor < limit) {
            val key = readQuoted(text, cursor, limit)
            if (key == null) { cursor++; continue }
            cursor = skipWhitespace(text, key.second, limit)
            if (cursor >= limit) break
            if (text[cursor] == '{') {
                val close = matchingBrace(text, cursor, limit) ?: return null
                if (key.first.equals(name, true)) return cursor to close
                cursor = close + 1
            } else {
                val value = readQuoted(text, cursor, limit)
                if (value == null) { cursor++; continue }
                cursor = value.second
            }
        }
        return null
    }

    private fun scalarValueBounds(text: String, open: Int, close: Int, name: String): Pair<Int, Int>? {
        var cursor = open + 1
        while (cursor < close) {
            val key = readQuoted(text, cursor, close)
            if (key == null) { cursor++; continue }
            cursor = skipWhitespace(text, key.second, close)
            if (cursor >= close) break
            if (text[cursor] == '{') {
                cursor = (matchingBrace(text, cursor, close) ?: return null) + 1
            } else {
                val value = readQuoted(text, cursor, close)
                if (value == null) { cursor++; continue }
                if (key.first.equals(name, true)) return cursor to value.second
                cursor = value.second
            }
        }
        return null
    }

    private fun scalarEntryBounds(text: String, open: Int, close: Int, name: String): Pair<Int, Int>? {
        var cursor = open + 1
        while (cursor < close) {
            val entryStart = skipWhitespace(text, cursor, close)
            val key = readQuoted(text, entryStart, close)
            if (key == null) { cursor++; continue }
            cursor = skipWhitespace(text, key.second, close)
            if (cursor >= close) break
            if (text[cursor] == '{') {
                cursor = (matchingBrace(text, cursor, close) ?: return null) + 1
            } else {
                val value = readQuoted(text, cursor, close)
                if (value == null) { cursor++; continue }
                if (key.first.equals(name, true)) return entryStart to value.second
                cursor = value.second
            }
        }
        return null
    }

    private fun readQuoted(text: String, start: Int, limit: Int): Pair<String, Int>? {
        val open = skipWhitespace(text, start, limit)
        if (open >= limit || text[open] != '"') return null
        val value = StringBuilder()
        var cursor = open + 1
        while (cursor < limit) {
            when (val char = text[cursor++]) {
                '\\' -> if (cursor < limit) value.append(text[cursor++]) else return null
                '"' -> return value.toString() to cursor
                else -> value.append(char)
            }
        }
        return null
    }

    private fun skipWhitespace(text: String, start: Int, limit: Int): Int {
        var cursor = start
        while (cursor < limit && text[cursor].isWhitespace()) cursor++
        return cursor
    }

    private fun matchingBrace(text: String, open: Int, limit: Int): Int? {
        var depth = 0
        var quoted = false
        var escaped = false
        for (cursor in open until limit) {
            val char = text[cursor]
            if (quoted) {
                if (escaped) escaped = false
                else if (char == '\\') escaped = true
                else if (char == '"') quoted = false
            } else when (char) {
                '"' -> quoted = true
                '{' -> depth++
                '}' -> if (--depth == 0) return cursor
            }
        }
        return null
    }

    private fun escape(value: String) = value.replace("\\", "\\\\").replace("\"", "\\\"")
}
