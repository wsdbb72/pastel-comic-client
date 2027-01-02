package com.julao.smanga

import android.Manifest
import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Base64
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.RenderProcessGoneDetail
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import org.json.JSONObject
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.PopupMenu
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.julao.smanga.databinding.ActivityMainBinding
import org.json.JSONArray

/**
 * 宇宙漫画 Android 原生宿主：
 * - Edge-to-Edge 沉浸式 WebView（透明系统栏、根容器底色与前端状态栏样式同步）
 * - 完整 SmangaBridge（window.javaObj）与安全文件选择
 * - 返回键优先交给前端 window.smangaNativeBack()，再回退 WebView 历史，最后双击退出
 * - 优雅的断网/加载失败玻璃卡片重试、下拉刷新、顶部进度与下载进度反馈
 */
class MainActivity : AppCompatActivity(), SmangaBridge.Host {

    companion object {
        const val EXTRA_URL = "url"
        const val EXTRA_SWITCH_SERVER = "switch_server"
        private const val SPLASH_MAX_MS = 2600L
        private const val BACK_JS =
            "(()=>{try{if(typeof window.smangaNativeBackSync==='function'){return Boolean(window.smangaNativeBackSync())}const fn=window.smangaNativeBack||window.onBackPressed||window.onAndroidBackPressed;if(typeof fn==='function'){const r=fn();return r&&typeof r.then==='function'?false:Boolean(r)}return false}catch(e){return false}})()"
    }

    private lateinit var binding: ActivityMainBinding
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var splashDone = false
    @Volatile
    private var currentUrl: String? = null
    private var hasError = false
    private var edgeToEdgeEnabled = true
    private var isImmersiveMode = false
    private var isActivityStarted = false
    private var backPending = false
    private var backToken = 0
    private var lastBackAt = 0L
    private var renderGone = false
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var pendingFileCallback: ValueCallback<Array<Uri>>? = null
    private var pendingDownload: PendingDownload? = null
    private val activeDownloads = LinkedHashMap<Long, String>()
    private val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "pastel-android-io").apply { isDaemon = true }
    }
    private val activeBlobDownloads = ConcurrentHashMap<String, BlobDownloadSession>()

    private data class BlobDownloadSession(
        val filename: String,
        val mimeType: String,
        val uri: Uri?,
        val file: File?,
        val stream: OutputStream
    )

    private data class PendingDownload(
        val url: String,
        val filename: String,
        val userAgent: String?,
        val mimeType: String?
    )

    private val fileChooserLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val callback = pendingFileCallback ?: return@registerForActivityResult
            pendingFileCallback = null
            val data = result.data
            val uris: Array<Uri>? = when {
                result.resultCode != RESULT_OK || data == null -> null
                data.clipData != null -> {
                    val clip = data.clipData!!
                    Array(clip.itemCount) { index -> clip.getItemAt(index).uri }
                }
                data.data != null -> arrayOf(data.data!!)
                else -> null
            }
            callback.onReceiveValue(uris)
        }

    private val nativeFilePickerLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode != RESULT_OK) return@registerForActivityResult
            val data = result.data ?: return@registerForActivityResult
            val uris = mutableListOf<Uri>()
            val clip = data.clipData
            if (clip != null) {
                for (i in 0 until clip.itemCount) uris.add(clip.getItemAt(i).uri)
            } else if (data.data != null) {
                uris.add(data.data!!)
            }
            if (uris.isEmpty() || !::binding.isInitialized) return@registerForActivityResult
            val json = JSONArray()
            uris.forEach { json.put(it.toString()) }
            val payload = json.toString()
            val js = "(function(){try{window.dispatchEvent(new CustomEvent('smanga:native-files',{detail:{files:$payload}}));" +
                "if(typeof window.smangaNativeFileSelected==='function'){window.smangaNativeFileSelected($payload)}}catch(e){}})()"
            binding.webView.evaluateJavascript(js, null)
        }

    private val storagePermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val pending = pendingDownload
            pendingDownload = null
            if (pending != null) {
                if (granted) {
                    enqueueDownloadInternal(pending.url, pending.filename, pending.userAgent, pending.mimeType)
                } else {
                    Toast.makeText(this, "未授予存储权限，无法保存下载文件", Toast.LENGTH_SHORT).show()
                }
            }
        }

    private val downloadPoller: Runnable = object : Runnable {
        override fun run() {
            if (!isActivityStarted || isFinishing || isDestroyed) return
            if (activeDownloads.isEmpty()) {
                binding.downloadCard.visibility = View.GONE
                return
            }
            val snapshot = LinkedHashMap(activeDownloads)
            val manager = getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
            if (manager == null) {
                activeDownloads.clear()
                binding.downloadCard.visibility = View.GONE
                return
            }
            ioExecutor.execute {
                var doneBytes = 0L
                var totalBytes = 0L
                val finished = mutableListOf<Pair<Long, Pair<Boolean, String>>>()
                for ((id, name) in snapshot) {
                    var status = DownloadManager.STATUS_RUNNING
                    var bytes = 0L
                    var size = -1L
                    val cursor = try {
                        manager.query(DownloadManager.Query().setFilterById(id))
                    } catch (_: Exception) {
                        null
                    }
                    if (cursor == null) {
                        status = DownloadManager.STATUS_FAILED
                    } else {
                        cursor.use { c ->
                            if (c.moveToFirst()) {
                                val statusIdx = c.getColumnIndex(DownloadManager.COLUMN_STATUS)
                                val bytesIdx = c.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
                                val totalIdx = c.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
                                if (statusIdx >= 0) status = c.getInt(statusIdx)
                                if (bytesIdx >= 0) bytes = c.getLong(bytesIdx)
                                if (totalIdx >= 0) size = c.getLong(totalIdx)
                            } else {
                                status = DownloadManager.STATUS_FAILED
                            }
                        }
                    }
                    when (status) {
                        DownloadManager.STATUS_SUCCESSFUL -> finished.add(id to (true to name))
                        DownloadManager.STATUS_FAILED -> finished.add(id to (false to name))
                        else -> {
                            if (bytes > 0) doneBytes += bytes
                            if (size > 0) totalBytes += size
                        }
                    }
                }
                mainHandler.post {
                    if (isFinishing || isDestroyed || !::binding.isInitialized) return@post
                    for ((id, outcome) in finished) {
                        activeDownloads.remove(id)
                        val (ok, name) = outcome
                        Toast.makeText(
                            this@MainActivity,
                            if (ok) "下载完成：$name" else "下载失败：$name",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    if (activeDownloads.isEmpty()) {
                        binding.downloadCard.visibility = View.GONE
                        return@post
                    }
                    binding.downloadCard.visibility = View.VISIBLE
                    val firstName = activeDownloads.values.first()
                    val extra = if (activeDownloads.size > 1) " 等 ${activeDownloads.size} 个任务" else ""
                    if (totalBytes > 0L) {
                        val percent = ((doneBytes * 100L) / totalBytes).toInt().coerceIn(0, 100)
                        binding.downloadProgress.isIndeterminate = false
                        binding.downloadProgress.progress = percent
                        binding.downloadText.text = "正在下载：$firstName$extra · $percent%"
                    } else {
                        binding.downloadProgress.isIndeterminate = true
                        binding.downloadText.text = "正在下载：$firstName$extra"
                    }
                    if (isActivityStarted) {
                        mainHandler.postDelayed(downloadPoller, 500L)
                    }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()
        super.onCreate(savedInstanceState)
        splashScreen.setKeepOnScreenCondition { !splashDone }

        configureEdgeToEdge()
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applySystemBars(isNightMode(), null)
        applyInsets()
        setupWebView()
        setupUi()
        setupBack()

        val server = intent.getStringExtra(EXTRA_URL)
            ?.let { ServerConfig.normalizeUrl(it) }
            ?: ServerConfig.get(this)
        if (server == null) {
            // 首次启动：直接进入 Liquid Glass 服务器配置页，避免空白 WebView
            splashDone = true
            startActivity(Intent(this, SetupActivity::class.java))
            finish()
            return
        }
        if (intent.getBooleanExtra(EXTRA_SWITCH_SERVER, false)) {
            openSetup()
        }
        loadServer(server)
        mainHandler.postDelayed({ splashDone = true }, SPLASH_MAX_MS)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_SWITCH_SERVER, false)) {
            openSetup()
            return
        }
        val url = intent.getStringExtra(EXTRA_URL)?.let { ServerConfig.normalizeUrl(it) }
        if (url != null) loadServer(url)
    }

    override fun onStart() {
        super.onStart()
        isActivityStarted = true
        if (::binding.isInitialized && activeDownloads.isNotEmpty()) {
            mainHandler.removeCallbacks(downloadPoller)
            mainHandler.post(downloadPoller)
        }
    }

    override fun onStop() {
        isActivityStarted = false
        mainHandler.removeCallbacks(downloadPoller)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        if (!::binding.isInitialized) return
        val saved = ServerConfig.get(this)
        if (saved != null && saved != currentUrl) {
            // 切换服务器地址时清理旧站 Cookie / Storage / Cache，避免残留 pc_reader_sess 串号
            clearSessionDataForServerSwitch()
            loadServer(saved)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!::binding.isInitialized) return
        applySystemBars(isNightMode(), null)
        ViewCompat.requestApplyInsets(binding.root)
    }

    private fun clearSessionDataForServerSwitch() {
        try {
            val cm = CookieManager.getInstance()
            cm.removeAllCookies(null)
            cm.flush()
        } catch (_: Exception) {
            /* ignore */
        }
        try {
            WebStorage.getInstance().deleteAllData()
            binding.webView.clearCache(true)
            binding.webView.clearHistory()
        } catch (_: Exception) {
            /* ignore */
        }
    }

    override fun onPause() {
        super.onPause()
        try {
            CookieManager.getInstance().flush()
        } catch (_: Exception) {
            /* ignore */
        }
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        hideCustomView()
        pendingFileCallback?.onReceiveValue(null)
        pendingFileCallback = null
        for ((token, _) in activeBlobDownloads) {
            cancelBlobDownload(token, "activity_destroyed")
        }
        ioExecutor.shutdownNow()
        try {
            CookieManager.getInstance().flush()
        } catch (_: Exception) {
            /* ignore */
        }
        if (::binding.isInitialized && !renderGone) {
            try {
                binding.webView.stopLoading()
                binding.webView.removeJavascriptInterface("javaObj")
                (binding.webView.parent as? ViewGroup)?.removeView(binding.webView)
                binding.webView.destroy()
            } catch (_: Exception) {
                /* ignore */
            }
        }
        super.onDestroy()
    }

    private fun isNightMode(): Boolean {
        return (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
    }

    private fun configureEdgeToEdge() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    private fun applySystemBars(darkBackground: Boolean, color: String?) {
        val fallback = if (darkBackground) "#171827" else "#F6F5FC"
        val bg = try {
            Color.parseColor(color ?: fallback)
        } catch (_: Exception) {
            Color.parseColor(fallback)
        }
        binding.root.setBackgroundColor(bg)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.isAppearanceLightStatusBars = !darkBackground
        controller.isAppearanceLightNavigationBars = !darkBackground
        ViewCompat.requestApplyInsets(binding.root)
    }

    private fun applyInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            if (isImmersiveMode) {
                // 沉浸式阅读与全屏态铺满刘海/挖孔区域，仅避让软键盘
                view.setPadding(0, 0, 0, ime.bottom)
            } else {
                // 非沉浸态由原生根容器统一消费安全区，返回 CONSUMED 避免与 Web env(safe-area-inset-*) 双重留白
                val bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
                )
                view.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
            }
            WindowInsetsCompat.CONSUMED
        }
        ViewCompat.requestApplyInsets(binding.root)
    }

    private fun isSameOrigin(target: Uri, baseUrl: String?): Boolean {
        if (baseUrl.isNullOrBlank()) return false
        return try {
            val base = Uri.parse(baseUrl)
            val s1 = target.scheme?.lowercase() ?: return false
            val s2 = base.scheme?.lowercase() ?: return false
            val h1 = target.host?.lowercase() ?: return false
            val h2 = base.host?.lowercase() ?: return false
            val p1 = if (target.port != -1) target.port else if (s1 == "https") 443 else 80
            val p2 = if (base.port != -1) base.port else if (s2 == "https") 443 else 80
            s1 == s2 && h1 == h2 && p1 == p2
        } catch (_: Exception) {
            false
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        // 保持 GPU 硬件合成，确保 Liquid Glass 的 backdrop-filter 生效
        binding.webView.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        binding.webView.setBackgroundColor(Color.TRANSPARENT)
        binding.webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            cacheMode = WebSettings.LOAD_DEFAULT
            allowFileAccess = false
            allowContentAccess = true
            allowFileAccessFromFileURLs = false
            allowUniversalAccessFromFileURLs = false
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                safeBrowsingEnabled = true
            }
            // 环境标识：前端 detectNativeEnv 依赖 SmangaAPK 与 window.javaObj
            userAgentString = "${userAgentString} SmangaAPK/1.0"
        }
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(binding.webView, true)
        }

        // 必须在 loadUrl 之前注入 window.javaObj，保证首屏脚本即可检测到桥
        binding.webView.addJavascriptInterface(SmangaBridge(this), "javaObj")

        binding.webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val uri = request?.url ?: return false
                val scheme = uri.scheme?.lowercase()
                if (scheme != "http" && scheme != "https") {
                    // 仅允许 http/https 在容器内导航，其余协议（file/content/intent 等）一律阻止
                    return true
                }
                if (request.isForMainFrame && !isSameOrigin(uri, currentUrl)) {
                    // 跨源外链转交系统浏览器，避免在注入了 window.javaObj 的宿主 WebView 加载第三方网页
                    openExternal(uri.toString())
                    return true
                }
                return false
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                hasError = false
                hideError()
                binding.pageProgress.visibility = View.VISIBLE
                binding.pageProgress.progress = 0
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                binding.swipeRefresh.isRefreshing = false
                if (!hasError) {
                    binding.pageProgress.visibility = View.GONE
                    hideError()
                    mainHandler.postDelayed({ splashDone = true }, 120L)
                }
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                if (request?.isForMainFrame != true) return
                hasError = true
                showError(describeLoadError(error?.errorCode ?: 0, error?.description?.toString()))
                binding.swipeRefresh.isRefreshing = false
                binding.pageProgress.visibility = View.GONE
                splashDone = true
            }

            override fun onReceivedHttpError(
                view: WebView?,
                request: WebResourceRequest?,
                errorResponse: WebResourceResponse?
            ) {
                if (request?.isForMainFrame != true) return
                val code = errorResponse?.statusCode ?: 0
                if (code >= 500) {
                    hasError = true
                    binding.webView.stopLoading()
                    showError("服务器返回错误（HTTP $code），请稍后重试或确认宇宙漫画服务已正常启动。")
                    binding.swipeRefresh.isRefreshing = false
                    binding.pageProgress.visibility = View.GONE
                    splashDone = true
                }
            }

            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                if (view == null) return true
                renderGone = true
                (view.parent as? ViewGroup)?.removeView(view)
                view.destroy()
                recreate()
                return true
            }
        }

        binding.webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (newProgress in 1..99) {
                    binding.pageProgress.visibility = View.VISIBLE
                    binding.pageProgress.progress = newProgress
                } else if (newProgress >= 100) {
                    binding.pageProgress.visibility = View.GONE
                }
            }

            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (view == null) return
                if (customView != null) {
                    callback?.onCustomViewHidden()
                    return
                }
                customView = view
                customViewCallback = callback
                binding.fullscreenContainer.removeAllViews()
                binding.fullscreenContainer.addView(
                    view,
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                )
                binding.fullscreenContainer.visibility = View.VISIBLE
                setImmersive(true)
            }

            override fun onHideCustomView() {
                hideCustomView()
            }

            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?
            ): Boolean {
                // target=_blank：用临时 WebView 捕获 URL，交系统浏览器打开（仅 http/https）
                val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                val temp = WebView(this@MainActivity)
                var destroyed = false
                val destroyTemp = {
                    if (!destroyed) {
                        destroyed = true
                        try {
                            temp.stopLoading()
                            temp.destroy()
                        } catch (_: Exception) {
                            /* ignore */
                        }
                    }
                }
                temp.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(v: WebView?, request: WebResourceRequest?): Boolean {
                        val uri = request?.url ?: return true
                        val scheme = uri.scheme?.lowercase()
                        if (scheme == "http" || scheme == "https") {
                            openExternal(uri.toString())
                        }
                        mainHandler.post(destroyTemp)
                        return true
                    }

                    override fun onPageStarted(v: WebView?, url: String?, favicon: Bitmap?) {
                        val uri = url?.let { Uri.parse(it) }
                        val scheme = uri?.scheme?.lowercase()
                        if (scheme == "http" || scheme == "https") {
                            openExternal(uri.toString())
                        }
                        mainHandler.post(destroyTemp)
                    }
                }
                mainHandler.postDelayed(destroyTemp, 5000L)
                transport.webView = temp
                resultMsg.sendToTarget()
                return true
            }

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                if (filePathCallback == null || fileChooserParams == null) return false
                pendingFileCallback?.onReceiveValue(null)
                pendingFileCallback = filePathCallback
                val intent = try {
                    fileChooserParams.createIntent().apply {
                        if (fileChooserParams.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE) {
                            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                        }
                    }
                } catch (_: Exception) {
                    pendingFileCallback = null
                    return false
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

        binding.webView.setDownloadListener(DownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            if (url.startsWith("http://") || url.startsWith("https://")) {
                val guessed = URLUtil.guessFileName(url, contentDisposition, mimeType)
                enqueueDownload(url, guessed, userAgent, mimeType)
            } else if (url.startsWith("blob:") || url.startsWith("data:")) {
                val guessed = URLUtil.guessFileName(url, contentDisposition, mimeType)
                    .ifBlank { "pastel_comic_download" }
                triggerBlobDownloadFromWeb(url, guessed, mimeType ?: "application/octet-stream")
            }
        })
    }

    private fun setupUi() {
        binding.swipeRefresh.setColorSchemeColors(
            ContextCompat.getColor(this, R.color.accent_purple),
            ContextCompat.getColor(this, R.color.accent_blue),
            ContextCompat.getColor(this, R.color.accent_pink)
        )
        binding.swipeRefresh.setProgressBackgroundColorSchemeColor(
            ContextCompat.getColor(this, R.color.glass_card)
        )
        // SPA 滚动在内部 .sa-main 容器完成，正常浏览时禁用系统下拉刷新以避免阅读器/列表误触发整页重载；仅错误态允许下拉重试
        binding.swipeRefresh.isEnabled = false
        binding.swipeRefresh.setOnChildScrollUpCallback { _, _ -> !hasError || binding.webView.scrollY > 0 }
        binding.swipeRefresh.setOnRefreshListener {
            if (hasError) reloadCurrent() else binding.webView.reload()
        }

        binding.retryButton.setOnClickListener { reloadCurrent() }
        binding.changeServerButton.setOnClickListener { openSetup() }
        binding.menuButton.setOnClickListener { showMenu(binding.menuButton) }
        binding.menuButton.setOnLongClickListener {
            openSetup()
            true
        }
    }

    private fun hideCustomView() {
        val view = customView ?: return
        customView = null
        val cb = customViewCallback
        customViewCallback = null
        if (::binding.isInitialized) {
            binding.fullscreenContainer.removeView(view)
            binding.fullscreenContainer.visibility = View.GONE
        }
        try {
            cb?.onCustomViewHidden()
        } catch (_: Exception) {
            /* ignore */
        }
        setImmersive(false)
    }

    private fun setupBack() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (customView != null) {
                    hideCustomView()
                    return
                }
                if (backPending) return
                if (hasError) {
                    handleNativeBack()
                    return
                }
                backPending = true
                val token = ++backToken
                val timeoutRunnable = Runnable {
                    if (backPending && backToken == token) {
                        backPending = false
                        if (!isFinishing && !isDestroyed) handleNativeBack()
                    }
                }
                mainHandler.postDelayed(timeoutRunnable, 600L)
                binding.webView.evaluateJavascript(BACK_JS) { raw ->
                    mainHandler.removeCallbacks(timeoutRunnable)
                    if (backToken != token) return@evaluateJavascript
                    backPending = false
                    if (isFinishing || isDestroyed) return@evaluateJavascript
                    if (raw != null && raw.trim() == "true") return@evaluateJavascript
                    handleNativeBack()
                }
            }
        })
    }

    /** 前端未消费返回键后：优先 WebView 历史，最后双击退出 */
    private fun handleNativeBack() {
        if (binding.webView.canGoBack()) {
            binding.webView.goBack()
            return
        }
        val now = SystemClock.uptimeMillis()
        if (now - lastBackAt <= 2000L) {
            finish()
        } else {
            lastBackAt = now
            Toast.makeText(this, "再按一次退出宇宙漫画", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_MENU) {
            showMenu(binding.menuButton)
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    private fun loadServer(url: String) {
        currentUrl = url
        hasError = false
        hideError()
        binding.pageProgress.visibility = View.VISIBLE
        binding.pageProgress.progress = 0
        binding.webView.loadUrl(url)
    }

    private fun reloadCurrent() {
        val url = currentUrl ?: ServerConfig.get(this)
        if (url == null) {
            openSetup()
            return
        }
        hasError = false
        hideError()
        binding.swipeRefresh.isRefreshing = false
        binding.pageProgress.visibility = View.VISIBLE
        binding.pageProgress.progress = 0
        binding.webView.loadUrl(url)
    }

    private fun openSetup() {
        startActivity(Intent(this, SetupActivity::class.java))
    }

    private fun showMenu(anchor: View) {
        val popup = PopupMenu(this, anchor)
        popup.menu.add(0, 1, 0, "刷新页面")
        popup.menu.add(0, 2, 1, "切换服务器…")
        popup.menu.add(0, 3, 2, "在浏览器中打开")
        popup.menu.add(0, 4, 3, "退出宇宙漫画")
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> {
                    if (hasError) reloadCurrent() else binding.webView.reload()
                    true
                }
                2 -> {
                    openSetup()
                    true
                }
                3 -> {
                    currentUrl?.let { openExternal(it) }
                    true
                }
                4 -> {
                    finish()
                    true
                }
                else -> false
            }
        }
        popup.show()
    }

    private fun showError(message: String?) {
        binding.swipeRefresh.isEnabled = true
        binding.errorMessage.text = message ?: "请检查网络连接或服务器地址后重试。"
        if (binding.errorContainer.visibility != View.VISIBLE) {
            binding.errorContainer.alpha = 0f
            binding.errorContainer.visibility = View.VISIBLE
            binding.errorContainer.animate().alpha(1f).setDuration(180L).start()
        }
    }

    private fun hideError() {
        binding.swipeRefresh.isEnabled = false
        if (binding.errorContainer.visibility == View.VISIBLE) {
            binding.errorContainer.animate().cancel()
            binding.errorContainer.visibility = View.GONE
        }
    }

    private fun describeLoadError(code: Int, description: String?): String {
        return when (code) {
            WebViewClient.ERROR_HOST_LOOKUP ->
                "无法解析服务器地址，请检查地址是否正确，或切换网络后重试。"
            WebViewClient.ERROR_CONNECT, WebViewClient.ERROR_TIMEOUT ->
                "无法连接到服务器。请确认手机与服务器处于同一网络，且宇宙漫画服务已启动。"
            WebViewClient.ERROR_FAILED_SSL_HANDSHAKE ->
                "HTTPS 安全连接失败，请检查服务器证书或改用 http 地址。"
            WebViewClient.ERROR_PROXY_AUTHENTICATION ->
                "代理认证失败，请检查当前网络的代理设置。"
            WebViewClient.ERROR_AUTHENTICATION ->
                "服务器认证失败，请检查服务端访问配置。"
            WebViewClient.ERROR_REDIRECT_LOOP ->
                "页面重定向次数过多，请检查服务器地址配置。"
            WebViewClient.ERROR_UNSUPPORTED_SCHEME, WebViewClient.ERROR_BAD_URL ->
                "服务器地址格式无效，请修改服务器地址后重试。"
            WebViewClient.ERROR_FILE_NOT_FOUND ->
                "服务器返回 404，目标页面不存在。"
            WebViewClient.ERROR_UNKNOWN ->
                "网络异常，请检查连接后重试。"
            else -> description?.take(120)?.takeIf { it.isNotBlank() } ?: "网络异常，请稍后重试。"
        }
    }

    // ---------- 下载 ----------

    private fun sanitizeFilename(raw: String, fallback: String = "pastel_comic_download"): String {
        var safe = raw
            .replace(Regex("[\\\\/:*?\"<>|\\x00-\\x1f]"), "_")
            .replace(Regex("\\.{2,}"), "_")
            .trim { it <= ' ' || it == '.' }
            .take(120)
        if (safe.isBlank()) return fallback
        if (Regex("^(con|prn|aux|nul|com[1-9]|lpt[1-9])(\\.|$)", RegexOption.IGNORE_CASE).containsMatchIn(safe)) {
            safe = "_$safe"
        }
        return safe
    }

    private fun triggerBlobDownloadFromWeb(url: String, filename: String, mimeType: String) {
        if (!::binding.isInitialized) return
        val token = UUID.randomUUID().toString().replace("-", "").take(24)
        val safeName = sanitizeFilename(filename)
        val safeMime = mimeType.ifBlank { "application/octet-stream" }
        val js = """
            (async () => {
              const token = ${JSONObject.quote(token)};
              const name = ${JSONObject.quote(safeName)};
              const fallbackMime = ${JSONObject.quote(safeMime)};
              try {
                const res = await fetch(${JSONObject.quote(url)});
                const blob = await res.blob();
                const mime = blob.type || fallbackMime;
                window.javaObj.startBlobDownload(token, name, mime);
                const chunkSize = 262144;
                let offset = 0;
                while (offset < blob.size) {
                  const slice = blob.slice(offset, offset + chunkSize);
                  const buf = await slice.arrayBuffer();
                  const bytes = new Uint8Array(buf);
                  let binary = '';
                  const step = 0x8000;
                  for (let i = 0; i < bytes.length; i += step) {
                    binary += String.fromCharCode.apply(null, bytes.subarray(i, i + step));
                  }
                  window.javaObj.appendBlobChunk(token, btoa(binary));
                  offset += chunkSize;
                }
                window.javaObj.finishBlobDownload(token);
              } catch (err) {
                try { window.javaObj.cancelBlobDownload(token, String(err && err.message || err || 'failed')); } catch (_) {}
              }
            })();
        """.trimIndent()
        binding.webView.evaluateJavascript(js, null)
    }

    override fun startBlobDownload(token: String, filename: String, mimeType: String) {
        ioExecutor.execute {
            val safeName = sanitizeFilename(filename)
            val safeMime = mimeType.ifBlank { "application/octet-stream" }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                        put(MediaStore.Downloads.MIME_TYPE, safeMime)
                        put(MediaStore.Downloads.IS_PENDING, 1)
                    }
                    val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                        ?: throw IllegalStateException("无法创建下载文件")
                    val os = contentResolver.openOutputStream(uri)
                        ?: throw IllegalStateException("无法打开输出流")
                    activeBlobDownloads[token] = BlobDownloadSession(safeName, safeMime, uri, null, os)
                } else {
                    val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                    if (!dir.exists()) dir.mkdirs()
                    val file = File(dir, safeName)
                    val os = FileOutputStream(file)
                    activeBlobDownloads[token] = BlobDownloadSession(safeName, safeMime, null, file, os)
                }
                mainHandler.post {
                    if (!isFinishing && !isDestroyed) {
                        Toast.makeText(this, "开始保存：$safeName", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: Exception) {
                mainHandler.post {
                    if (!isFinishing && !isDestroyed) {
                        Toast.makeText(this, "保存失败：${e.message ?: "写入受限"}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    override fun appendBlobChunk(token: String, base64Chunk: String) {
        ioExecutor.execute {
            val session = activeBlobDownloads[token] ?: return@execute
            try {
                val bytes = Base64.decode(base64Chunk, Base64.DEFAULT)
                session.stream.write(bytes)
            } catch (e: Exception) {
                cancelBlobDownload(token, e.message ?: "write_failed")
            }
        }
    }

    override fun finishBlobDownload(token: String) {
        ioExecutor.execute {
            val session = activeBlobDownloads.remove(token) ?: return@execute
            try {
                session.stream.flush()
                session.stream.close()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && session.uri != null) {
                    val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                    contentResolver.update(session.uri, done, null, null)
                }
                mainHandler.post {
                    if (!isFinishing && !isDestroyed) {
                        Toast.makeText(this, "已保存到下载目录：${session.filename}", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: Exception) {
                mainHandler.post {
                    if (!isFinishing && !isDestroyed) {
                        Toast.makeText(this, "保存失败：${e.message ?: "写入异常"}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    override fun cancelBlobDownload(token: String, reason: String) {
        ioExecutor.execute {
            val session = activeBlobDownloads.remove(token) ?: return@execute
            try {
                session.stream.close()
            } catch (_: Exception) {
                /* ignore */
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && session.uri != null) {
                    contentResolver.delete(session.uri, null, null)
                } else {
                    session.file?.delete()
                }
            } catch (_: Exception) {
                /* ignore */
            }
            if (reason != "activity_destroyed") {
                mainHandler.post {
                    if (!isFinishing && !isDestroyed) {
                        Toast.makeText(this, "下载失败：${session.filename}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private fun enqueueDownload(url: String, filename: String, userAgent: String?, mimeType: String?) {
        if (url.startsWith("blob:") || url.startsWith("data:")) {
            triggerBlobDownloadFromWeb(url, filename.ifBlank { "pastel_comic_download" }, mimeType ?: "application/octet-stream")
            return
        }
        if (!url.startsWith("http://") && !url.startsWith("https://")) return
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            pendingDownload = PendingDownload(url, filename, userAgent, mimeType)
            storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            return
        }
        enqueueDownloadInternal(url, filename, userAgent, mimeType)
    }

    private fun enqueueDownloadInternal(
        url: String,
        filename: String,
        userAgent: String?,
        mimeType: String?
    ) {
        val manager = getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
        if (manager == null) {
            Toast.makeText(this, "系统下载服务不可用", Toast.LENGTH_SHORT).show()
            return
        }
        val parsedName = try {
            Uri.parse(url).lastPathSegment.orEmpty()
        } catch (_: Exception) {
            ""
        }
        val baseName = filename.ifBlank { parsedName.ifBlank { "pastel_comic_download" } }
        val safeName = sanitizeFilename(baseName)
        val request = DownloadManager.Request(Uri.parse(url)).apply {
            setTitle(safeName)
            setDescription("宇宙漫画 正在下载")
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, safeName)
            if (!mimeType.isNullOrBlank()) setMimeType(mimeType)
            CookieManager.getInstance().getCookie(url)?.let { addRequestHeader("Cookie", it) }
            if (!userAgent.isNullOrBlank()) addRequestHeader("User-Agent", userAgent)
            addRequestHeader("Referer", currentUrl ?: url)
            setAllowedOverMetered(true)
            setAllowedOverRoaming(false)
        }
        try {
            val id = manager.enqueue(request)
            activeDownloads[id] = safeName
            binding.downloadText.text = "正在下载：$safeName"
            binding.downloadProgress.isIndeterminate = false
            binding.downloadProgress.progress = 0
            binding.downloadCard.visibility = View.VISIBLE
            Toast.makeText(this, "开始下载：$safeName", Toast.LENGTH_SHORT).show()
            mainHandler.removeCallbacks(downloadPoller)
            mainHandler.post(downloadPoller)
        } catch (e: Exception) {
            Toast.makeText(this, "下载失败：${e.message ?: "无法创建下载任务"}", Toast.LENGTH_SHORT).show()
        }
    }

    // ---------- SmangaBridge.Host ----------

    override fun setSystemBarStyle(style: String, color: String) {
        runOnUiThread {
            applySystemBars(style == "dark", color)
        }
    }

    override fun setImmersive(enabled: Boolean) {
        runOnUiThread {
            isImmersiveMode = enabled
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            if (enabled) {
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsetsCompat.Type.systemBars())
                binding.menuButton.visibility = View.GONE
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
                binding.menuButton.visibility = View.VISIBLE
            }
            ViewCompat.requestApplyInsets(binding.root)
        }
    }

    override fun setEdgeToEdge(enabled: Boolean) {
        runOnUiThread {
            edgeToEdgeEnabled = enabled
            if (Build.VERSION.SDK_INT < 35) {
                WindowCompat.setDecorFitsSystemWindows(window, !enabled)
            }
            window.statusBarColor = Color.TRANSPARENT
            window.navigationBarColor = Color.TRANSPARENT
            ViewCompat.requestApplyInsets(binding.root)
        }
    }

    override fun openExternal(url: String) {
        val uri = Uri.parse(url)
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return
        runOnUiThread {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(this, "未找到可用的浏览器", Toast.LENGTH_SHORT).show()
            } catch (_: Exception) {
                /* ignore */
            }
        }
    }

    override fun download(url: String, filename: String) {
        runOnUiThread {
            val ua = if (::binding.isInitialized) binding.webView.settings.userAgentString else null
            enqueueDownload(url, filename, ua, null)
        }
    }

    override fun share(title: String, text: String, url: String) {
        val body = listOf(title, text, url).filter { it.isNotBlank() }.joinToString("\n")
        if (body.isBlank()) return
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

    override fun hasCredentials(): Boolean {
        return try {
            val target = currentUrl ?: ServerConfig.get(this) ?: return false
            val cookies = CookieManager.getInstance().getCookie(target)
            !cookies.isNullOrBlank()
        } catch (_: Exception) {
            false
        }
    }

    override fun selectFile() {
        runOnUiThread {
            try {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                nativeFilePickerLauncher.launch(intent)
            } catch (_: Exception) {
                Toast.makeText(this, "未找到可用的文件选择器", Toast.LENGTH_SHORT).show()
            }
        }
    }
}
