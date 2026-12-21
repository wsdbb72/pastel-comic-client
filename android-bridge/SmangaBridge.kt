package com.smanga.client.bridge

import android.net.Uri
import android.webkit.JavascriptInterface
import org.json.JSONObject

/**
 * 注入为 window.javaObj 的 Android Native Bridge。
 * 方法与新版前端 src/utils/native-bridge.ts 完全对应；所有 UI 操作由宿主切回主线程执行。
 * 注意：所有 @JavascriptInterface 方法都在 WebView 的 JavaBridge 后台线程被调用。
 */
class SmangaBridge(private val host: Host) {

    interface Host {
        fun setSystemBarStyle(style: String, color: String)
        fun setImmersive(enabled: Boolean)
        fun openExternal(url: String)
        fun download(url: String, filename: String)
        fun share(title: String, text: String, url: String)
    }

    /** style: 'dark' 表示深色背景（深色主题），'light' 表示浅色背景 */
    @JavascriptInterface
    fun setStatusBarStyle(style: String?, color: String?) {
        val s = if (style == "dark") "dark" else "light"
        val fallback = if (s == "dark") "#171827" else "#F6F5FC"
        host.setSystemBarStyle(s, normalizeColor(color, fallback))
    }

    @JavascriptInterface
    fun setSystemBarStyle(style: String?, color: String?) = setStatusBarStyle(style, color)

    @JavascriptInterface
    fun setImmersive(enabled: Boolean) {
        host.setImmersive(enabled)
    }

    @JavascriptInterface
    fun setFullscreen(enabled: Boolean) = setImmersive(enabled)

    @JavascriptInterface
    fun openExternal(url: String?) {
        val safe = httpUrl(url) ?: return
        host.openExternal(safe)
    }

    @JavascriptInterface
    fun openUrl(url: String?) = openExternal(url)

    @JavascriptInterface
    fun download(url: String?, filename: String?) {
        val safe = httpUrl(url) ?: return
        host.download(safe, filename.orEmpty().take(120))
    }

    @JavascriptInterface
    fun share(title: String?, text: String?, url: String?) {
        host.share(title.orEmpty(), text.orEmpty(), url.orEmpty())
    }

    /** 兜底通道：仅当强类型方法被移除时才被前端调用 */
    @JavascriptInterface
    fun postMessage(action: String?, payload: String?) {
        val json = try {
            if (payload.isNullOrBlank()) JSONObject() else JSONObject(payload)
        } catch (_: Exception) {
            JSONObject()
        }
        when (action) {
            "setStatusBarStyle" -> setStatusBarStyle(json.optString("style", "light"), json.optString("color", ""))
            "setImmersive" -> setImmersive(json.optBoolean("enabled", false))
            "openExternal" -> openExternal(json.optString("url", ""))
            "download" -> download(json.optString("url", ""), json.optString("filename", ""))
            "share" -> share(json.optString("title", ""), json.optString("text", ""), json.optString("url", ""))
        }
    }

    private fun httpUrl(raw: String?): String? {
        val url = raw?.trim().orEmpty()
        if (url.isEmpty() || url.length > 4096) return null
        return try {
            val uri = Uri.parse(url)
            if (uri.scheme == "http" || uri.scheme == "https") url else null
        } catch (_: Exception) {
            null
        }
    }

    private fun normalizeColor(raw: String?, fallback: String): String {
        val c = raw?.trim().orEmpty()
        return if (Regex("^#[0-9a-fA-F]{6}$").matches(c)) c else fallback
    }
}
