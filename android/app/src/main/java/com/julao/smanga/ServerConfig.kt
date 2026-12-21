package com.julao.smanga

import android.content.Context
import java.net.URI

/**
 * 服务器地址持久化（SharedPreferences）。
 * 与桌面端 main.js 的 normalizeUrl 语义保持一致：缺省补 http://，仅允许 http/https，去掉末尾斜杠并保留子路径。
 */
object ServerConfig {
    private const val PREFS_NAME = "smanga_prefs"
    private const val KEY_SERVER_URL = "server_url"
    const val DEFAULT_EXAMPLE = "http://192.168.1.10:9797"

    fun get(context: Context): String? {
        val raw = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_SERVER_URL, null)
        val normalized = normalizeUrl(raw)
        return normalized
    }

    fun save(context: Context, raw: String?): String? {
        val normalized = normalizeUrl(raw) ?: return null
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SERVER_URL, normalized)
            .apply()
        return normalized
    }

    fun normalizeUrl(raw: String?): String? {
        if (raw == null) return null
        var url = raw.trim()
        if (url.isEmpty() || url.length > 2048) return null
        if (url.any { it.isWhitespace() }) return null
        if (!Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(url)) {
            url = "http://$url"
        }
        return try {
            val uri = URI(url)
            val scheme = uri.scheme?.lowercase()
            if (scheme != "http" && scheme != "https") return null
            val host = uri.host
            if (host.isNullOrBlank()) return null
            val portPart = if (uri.port > 0) ":${uri.port}" else ""
            val path = (uri.rawPath ?: "").trimEnd('/')
            val query = if (!uri.rawQuery.isNullOrBlank()) "?${uri.rawQuery}" else ""
            "$scheme://$host$portPart$path$query"
        } catch (_: Exception) {
            null
        }
    }
}
