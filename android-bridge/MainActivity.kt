package com.smanga.client

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Message
import android.view.View
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.smanga.client.bridge.SmangaBridge

/**
 * 宇宙漫画 Android WebView 宿主参考实现（Edge-to-Edge + Liquid Glass）。
 * 仅作对接代码片段，本仓库不包含 Android 构建工程与 APK。
 */
class MainActivity : AppCompatActivity(), SmangaBridge.Host {

    companion object {
        private const val DEFAULT_SERVER_URL = "http://192.168.1.10:9797"
    }

    private lateinit var root: FrameLayout
    private lateinit var webView: WebView
    private var pendingFileCallback: ValueCallback<Array<Uri>>? = null

    private val fileChooserLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val callback = pendingFileCallback ?: return@registerForActivityResult
        pendingFileCallback = null
        val data = result.data
        val uris: Array<Uri>? = when {
            result.resultCode != RESULT_OK || data == null -> null
            data.clipData != null -> {
                val clip = data.clipData!!
                Array(clip.itemCount) { clip.getItemAt(it).uri }
            }
            data.data != null -> arrayOf(data.data!!)
            else -> null
        }
        callback.onReceiveValue(uris)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }

        root = FrameLayout(this).apply { setBackgroundColor(Color.parseColor("#F6F5FC")) }
        webView = WebView(this)
        root.addView(webView, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        setContentView(root)

        applyWindowInsets()
        setupWebView()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                dispatchBackToFrontend()
            }
        })

        if (savedInstanceState == null) {
            webView.loadUrl(intent.getStringExtra("url") ?: DEFAULT_SERVER_URL)
        }
    }

    private fun applyWindowInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        // 保持 GPU 硬件合成，确保 Liquid Glass 的 backdrop-filter 生效
        webView.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        webView.setBackgroundColor(Color.TRANSPARENT)
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                safeBrowsingEnabled = true
            }
            // 环境标识：detectNativeEnv 依赖 SmangaAPK 与 javaObj
            userAgentString = "$userAgentString SmangaAPK/1.0"
        }
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(webView, true)
        }

        // 必须在 loadUrl 之前注入 window.javaObj
        webView.addJavascriptInterface(SmangaBridge(this), "javaObj")

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val scheme = request.url.scheme
                return scheme != "http" && scheme != "https"
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
                // target=_blank：用临时 WebView 捕获 URL，交系统浏览器打开
                val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
                val temp = WebView(this@MainActivity)
                temp.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean {
                        openExternal(request.url.toString())
                        return true
                    }
                }
                transport.webView = temp
                resultMsg.sendToTarget()
                return true
            }

            override fun onShowFileChooser(
                webView: WebView,
                filePathCallback: ValueCallback<Array<Uri>>,
                fileChooserParams: FileChooserParams
            ): Boolean {
                pendingFileCallback?.onReceiveValue(null)
                pendingFileCallback = filePathCallback
                val intent = fileChooserParams.createIntent().apply {
                    if (fileChooserParams.mode == FileChooserParams.MODE_OPEN_MULTIPLE) {
                        putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                    }
                }
                return try {
                    fileChooserLauncher.launch(Intent.createChooser(intent, "选择文件"))
                    true
                } catch (_: Exception) {
                    pendingFileCallback = null
                    false
                }
            }
        }

        webView.setDownloadListener(DownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            val guessed = URLUtil.guessFileName(url, contentDisposition, mimeType)
            enqueueDownload(url, guessed, userAgent, mimeType)
        })
    }

    /** 返回键先交前端优先级栈（1→6）；未消费再回退 WebView 历史/退出 */
    private fun dispatchBackToFrontend() {
        webView.evaluateJavascript(
            "(async()=>{try{const fn=window.smangaNativeBack||window.onBackPressed||window.onAndroidBackPressed;" +
                "if(typeof fn==='function'){return Boolean(await fn())}return false}catch(e){return false}})()"
        ) { raw ->
            if (raw == "true") return@evaluateJavascript
            if (webView.canGoBack()) webView.goBack() else finish()
        }
    }

    // ---------- SmangaBridge.Host ----------

    override fun setSystemBarStyle(style: String, color: String) {
        runOnUiThread {
            val darkBackground = style == "dark"
            val bg = try {
                Color.parseColor(color)
            } catch (_: Exception) {
                Color.parseColor(if (darkBackground) "#171827" else "#F6F5FC")
            }
            root.setBackgroundColor(bg)
            window.statusBarColor = Color.TRANSPARENT
            window.navigationBarColor = Color.TRANSPARENT
            val controller = WindowInsetsControllerCompat(window, window.decorView)
            controller.isAppearanceLightStatusBars = !darkBackground
            controller.isAppearanceLightNavigationBars = !darkBackground
            ViewCompat.requestApplyInsets(root)
        }
    }

    override fun setImmersive(enabled: Boolean) {
        runOnUiThread {
            val controller = WindowInsetsControllerCompat(window, window.decorView)
            if (enabled) {
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
            ViewCompat.requestApplyInsets(root)
        }
    }

    override fun openExternal(url: String) {
        val uri = Uri.parse(url)
        if (uri.scheme != "http" && uri.scheme != "https") return
        runOnUiThread {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Exception) {
                /* 无浏览器可用时忽略 */
            }
        }
    }

    override fun download(url: String, filename: String) {
        enqueueDownload(url, filename, webView.settings.userAgentString, null)
    }

    private fun enqueueDownload(url: String, filename: String, userAgent: String?, mimeType: String?) {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return
        val manager = getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager ?: return
        val safeName = filename.ifBlank { Uri.parse(url).lastPathSegment ?: "download" }
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .take(120)
        val request = DownloadManager.Request(Uri.parse(url)).apply {
            setTitle(safeName)
            setDescription("宇宙漫画 正在下载")
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, safeName)
            if (!mimeType.isNullOrBlank()) setMimeType(mimeType)
            CookieManager.getInstance().getCookie(url)?.let { addRequestHeader("Cookie", it) }
            if (!userAgent.isNullOrBlank()) addRequestHeader("User-Agent", userAgent)
            addRequestHeader("Referer", url)
        }
        try {
            manager.enqueue(request)
        } catch (_: Exception) {
            /* 存储/权限异常时静默降级 */
        }
    }

    override fun share(title: String, text: String, url: String) {
        val body = listOf(title, text, url).filter { it.isNotBlank() }.joinToString("\n")
        runOnUiThread {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, title)
                putExtra(Intent.EXTRA_TEXT, body)
            }
            try {
                startActivity(Intent.createChooser(send, title.ifBlank { "分享" }))
            } catch (_: Exception) {
                /* ignore */
            }
        }
    }
}
