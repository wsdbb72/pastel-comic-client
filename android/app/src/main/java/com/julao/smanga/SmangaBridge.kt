package com.julao.smanga

import android.net.Uri
import android.webkit.JavascriptInterface
import org.json.JSONObject

/**
 * 注入为 window.javaObj 的 Android Native Bridge。
 * 方法与新版前端 src/utils/native-bridge.ts 对齐：
 * edgeToEdge / hasCredentials / setStatusBarStyle / setSystemBarStyle / setImmersive / setFullscreen /
 * openExternal / openUrl / download / share / selectFile / postMessage。
 *
 * 注意：所有 @JavascriptInterface 方法都在 WebView 的 JavaBridge 后台线程被调用，
 * 涉及 UI 与权限的操作由 Host 实现切回主线程执行。
 */
class SmangaBridge(private val host: Host) {

    interface Host {
        fun setSystemBarStyle(style: String, color: String)
        fun setImmersive(enabled: Boolean)
        fun setEdgeToEdge(enabled: Boolean)
        fun openExternal(url: String)
        fun download(url: String, filename: String)
        fun startBlobDownload(token: String, filename: String, mimeType: String)
        fun appendBlobChunk(token: String, base64Chunk: String)
        fun finishBlobDownload(token: String)
        fun cancelBlobDownload(token: String, reason: String)
        fun share(title: String, text: String, url: String)
        fun hasCredentials(): Boolean
        fun selectFile()
    }

    /** 当前容器始终采用 Edge-to-Edge 沉浸布局（该值也用于前端属性探测）。 */
    @JavascriptInterface
    fun edgeToEdge(): Boolean = true

    /** 允许前端按需关闭/恢复延伸布局。 */
    @JavascriptInterface
    fun setEdgeToEdge(enabled: Boolean) {
        try {
            host.setEdgeToEdge(enabled)
        } catch (_: Throwable) {
            /* ignore */
        }
    }

    /** 是否已有当前服务器的 Cookie 凭据（用于前端判断自动登录/会话恢复）。 */
    @JavascriptInterface
    fun hasCredentials(): Boolean {
        return try {
            host.hasCredentials()
        } catch (_: Throwable) {
            false
        }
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
        val raw = url?.trim().orEmpty()
        if (raw.isEmpty() || raw.length > 65536) return
        val safe = if (raw.startsWith("blob:") || raw.startsWith("data:")) raw else httpUrl(raw) ?: return
        host.download(safe, filename.orEmpty().trim().take(120))
    }

    @JavascriptInterface
    fun startBlobDownload(token: String?, filename: String?, mimeType: String?) {
        val t = token?.trim().orEmpty()
        if (t.isEmpty() || t.length > 64) return
        host.startBlobDownload(t, filename.orEmpty().trim().take(120), mimeType.orEmpty().trim().take(120))
    }

    @JavascriptInterface
    fun appendBlobChunk(token: String?, base64Chunk: String?) {
        val t = token?.trim().orEmpty()
        if (t.isEmpty() || t.length > 64 || base64Chunk.isNullOrEmpty()) return
        host.appendBlobChunk(t, base64Chunk)
    }

    @JavascriptInterface
    fun finishBlobDownload(token: String?) {
        val t = token?.trim().orEmpty()
        if (t.isEmpty() || t.length > 64) return
        host.finishBlobDownload(t)
    }

    @JavascriptInterface
    fun cancelBlobDownload(token: String?, reason: String?) {
        val t = token?.trim().orEmpty()
        if (t.isEmpty() || t.length > 64) return
        host.cancelBlobDownload(t, reason.orEmpty().take(120))
    }

    @JavascriptInterface
    fun share(title: String?, text: String?, url: String?) {
        host.share(title.orEmpty().take(200), text.orEmpty().take(4000), httpUrl(url).orEmpty())
    }

    /**
     * 触发系统文件选择器（主流程仍为 WebChromeClient.onShowFileChooser 的标准 <input type=file>）。
     * 选择结果通过 window 事件 `smanga:native-files` 与 `window.smangaNativeFileSelected(json)` 回传。
     */
    @JavascriptInterface
    fun selectFile() {
        try {
            host.selectFile()
        } catch (_: Throwable) {
            /* ignore */
        }
    }

    /** 兜底通道：兼容 postMessage('action', jsonString) 形式的旧调用 */
    @JavascriptInterface
    fun postMessage(action: String?, payload: String?) {
        val json = try {
            if (payload.isNullOrBlank()) JSONObject() else JSONObject(payload)
        } catch (_: Exception) {
            JSONObject()
        }
        when (action) {
            "setStatusBarStyle", "setSystemBarStyle" ->
                setStatusBarStyle(json.optString("style", "light"), json.optString("color", ""))
            "setImmersive" -> setImmersive(json.optBoolean("enabled", false))
            "setFullscreen" -> setFullscreen(json.optBoolean("enabled", false))
            "edgeToEdge" -> setEdgeToEdge(json.optBoolean("enabled", true))
            "openExternal", "openUrl" -> openExternal(json.optString("url", ""))
            "download" -> download(json.optString("url", ""), json.optString("filename", ""))
            "share" -> share(json.optString("title", ""), json.optString("text", ""), json.optString("url", ""))
            "selectFile" -> selectFile()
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
