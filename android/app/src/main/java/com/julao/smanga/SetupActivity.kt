package com.julao.smanga

import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.julao.smanga.databinding.ActivitySetupBinding
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.util.concurrent.Executors
import javax.net.ssl.SSLException

/**
 * 首次服务器配置 / 切换服务器页：
 * Pastel 极光背景 + 圆角玻璃卡片 + 一键异步探测 /api/deploy/status（http 失败自动尝试 https）。
 */
class SetupActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySetupBinding
    private val mainHandler = Handler(Looper.getMainLooper())
    private val probeExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "smanga-server-probe").apply { isDaemon = true }
    }
    private var isProbing = false
    private var forceMode = false
    private var hasExistingServer = false
    private var updatingInput = false

    private data class ProbeResult(
        val ok: Boolean,
        val url: String = "",
        val status: Int = 0,
        val upgraded: Boolean = false,
        val error: String = ""
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
        binding = ActivitySetupBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applySystemBars()
        applyInsets()
        setupUi()
        setupBack()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!::binding.isInitialized) return
        applySystemBars()
        binding.auroraBg.updateNightMode(isNightMode())
        ViewCompat.requestApplyInsets(binding.setupRoot)
    }

    private fun isNightMode(): Boolean {
        return (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
    }

    private fun applySystemBars() {
        val dark = isNightMode()
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.isAppearanceLightStatusBars = !dark
        controller.isAppearanceLightNavigationBars = !dark
    }

    private fun applyInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.setupRoot) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            binding.setupScroll.setPadding(
                bars.left,
                bars.top,
                bars.right,
                maxOf(bars.bottom, ime.bottom)
            )
            insets
        }
        ViewCompat.requestApplyInsets(binding.setupRoot)
    }

    private fun setupUi() {
        val existing = ServerConfig.get(this)
        hasExistingServer = !existing.isNullOrBlank()
        binding.backButton.visibility = if (hasExistingServer) View.VISIBLE else View.GONE
        if (!existing.isNullOrBlank()) {
            updatingInput = true
            binding.serverInput.setText(existing)
            binding.serverInput.setSelection(existing.length)
            updatingInput = false
        }
        setStatus(getString(R.string.setup_idle_status), R.color.text_muted)

        binding.serverInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (updatingInput) return
                binding.serverInputLayout.error = null
                if (forceMode) resetForceMode()
                if (!isProbing) {
                    setStatus(getString(R.string.setup_idle_status), R.color.text_muted)
                }
            }
        })

        binding.serverInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                binding.connectButton.performClick()
                true
            } else {
                false
            }
        }

        binding.connectButton.setOnClickListener { onConnectClicked() }
        binding.probeButton.setOnClickListener { onProbeOnlyClicked() }
        binding.backButton.setOnClickListener { finish() }
    }

    private fun resetForceMode() {
        forceMode = false
        binding.connectButton.text = getString(R.string.setup_connect)
    }

    private fun setStatus(text: String, colorRes: Int) {
        binding.statusText.text = text
        binding.statusText.setTextColor(ContextCompat.getColor(this, colorRes))
    }

    private fun setBusy(busy: Boolean, status: String? = null) {
        isProbing = busy
        binding.connectButton.isEnabled = !busy
        binding.probeButton.isEnabled = !busy
        binding.probeProgress.visibility = if (busy) View.VISIBLE else View.GONE
        if (status != null) {
            setStatus(status, if (busy) R.color.warn else R.color.text_muted)
        }
    }

    private fun currentNormalizedInput(): String? {
        val raw = binding.serverInput.text?.toString().orEmpty().trim()
        if (raw.isBlank()) {
            binding.serverInputLayout.error = "请输入服务器地址"
            setStatus("请输入服务器地址", R.color.err)
            binding.serverInput.requestFocus()
            return null
        }
        val normalized = ServerConfig.normalizeUrl(raw)
        if (normalized == null) {
            binding.serverInputLayout.error = getString(R.string.setup_invalid_url)
            setStatus(getString(R.string.setup_invalid_url), R.color.err)
            return null
        }
        binding.serverInputLayout.error = null
        return normalized
    }

    private fun onConnectClicked() {
        if (isProbing) return
        val normalized = currentNormalizedInput() ?: return
        if (forceMode) {
            saveAndEnter(normalized)
            return
        }
        startProbe(normalized, enterOnSuccess = true, updateInputOnSuccess = true)
    }

    private fun onProbeOnlyClicked() {
        if (isProbing) return
        val normalized = currentNormalizedInput() ?: return
        startProbe(normalized, enterOnSuccess = false, updateInputOnSuccess = true)
    }

    private fun startProbe(url: String, enterOnSuccess: Boolean, updateInputOnSuccess: Boolean) {
        if (isProbing) return
        resetForceMode()
        setBusy(true, "正在检测 $url …")
        probeExecutor.execute {
            val result = probeServer(url)
            mainHandler.post {
                if (isFinishing || isDestroyed) return@post
                setBusy(false)
                handleProbeResult(result, enterOnSuccess, updateInputOnSuccess)
            }
        }
    }

    private fun handleProbeResult(result: ProbeResult, enterOnSuccess: Boolean, updateInputOnSuccess: Boolean) {
        if (result.ok) {
            val suffix = if (result.upgraded) "http 不通，已自动切换为 https" else getString(R.string.setup_probe_ok, result.status)
            if (enterOnSuccess) {
                setStatus("$suffix，正在进入…", R.color.ok)
                saveAndEnter(result.url)
            } else {
                if (updateInputOnSuccess && result.upgraded) {
                    updatingInput = true
                    binding.serverInput.setText(result.url)
                    binding.serverInput.setSelection(result.url.length)
                    updatingInput = false
                }
                setStatus("$suffix · 点击「进入宇宙漫画」即可开始阅读", R.color.ok)
            }
        } else {
            val message = "检测失败：${result.error}"
            if (enterOnSuccess) {
                forceMode = true
                binding.connectButton.text = getString(R.string.setup_force_connect)
                setStatus("$message（可点击「仍然保存并进入」强制保存）", R.color.err)
            } else {
                setStatus(message, R.color.err)
            }
        }
    }

    private fun saveAndEnter(url: String) {
        val saved = ServerConfig.save(this, url)
        if (saved == null) {
            binding.serverInputLayout.error = getString(R.string.setup_invalid_url)
            setStatus(getString(R.string.setup_invalid_url), R.color.err)
            return
        }
        if (hasExistingServer) {
            // 由 MainActivity 启动：返回后 onResume 检测到地址变化并自动重新加载
            setResult(RESULT_OK, Intent().putExtra(MainActivity.EXTRA_URL, saved))
            finish()
        } else {
            startActivity(
                Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_URL, saved)
            )
            finish()
        }
    }

    private fun setupBack() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                finish()
            }
        })
    }

    private fun probeServer(url: String): ProbeResult {
        val direct = probeOnce(url)
        if (direct.first != null) {
            return ProbeResult(ok = true, url = url, status = direct.first!!)
        }
        if (url.startsWith("http://", ignoreCase = true)) {
            val httpsUrl = "https://" + url.substring("http://".length)
            val retry = probeOnce(httpsUrl)
            if (retry.first != null) {
                return ProbeResult(ok = true, url = httpsUrl, status = retry.first!!, upgraded = true)
            }
        }
        return ProbeResult(ok = false, url = url, error = direct.second ?: "未知错误")
    }

    private fun probeOnce(baseUrl: String): Pair<Int?, String?> {
        var lastErr: String? = null
        for (path in listOf("/api/deploy/status", "/api/media")) {
            var connection: HttpURLConnection? = null
            try {
                val endpoint = URL(baseUrl.trimEnd('/') + path)
                connection = (endpoint.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 5000
                    readTimeout = 5000
                    instanceFollowRedirects = true
                    useCaches = false
                    setRequestProperty("Accept", "application/json, text/plain, */*")
                    setRequestProperty("User-Agent", "SmangaAPK/1.0 (Android)")
                }
                return connection.responseCode to null
            } catch (_: SocketTimeoutException) {
                lastErr = "连接超时（5 秒）"
            } catch (_: UnknownHostException) {
                lastErr = "无法解析服务器地址"
            } catch (_: SSLException) {
                lastErr = "HTTPS 证书校验失败"
            } catch (e: Exception) {
                lastErr = e.message?.take(80) ?: "网络不可达"
            } finally {
                try {
                    connection?.disconnect()
                } catch (_: Exception) {
                    /* ignore */
                }
            }
        }
        return null to (lastErr ?: "网络不可达")
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        probeExecutor.shutdownNow()
        super.onDestroy()
    }
}
