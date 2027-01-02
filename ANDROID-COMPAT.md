# Android 原生客户端与前端兼容说明（Liquid Glass）

> 本仓库现已包含完整的 Android 原生 Gradle 工程 [`android/`](android/)（Kotlin + Gradle KTS + AndroidX + Material 3，包名 `com.julao.smanga`，应用名「宇宙漫画」，minSdk 24 / targetSdk 35 / compileSdk 35）。`android-bridge/` 保留为早期宿主参考片段与契约说明，实际构建以 `android/` 为准。GitHub Actions `.github/workflows/build-clients.yml` 会在 CI 中校验并产出 APK；本机未安装 Android SDK 时无法伪造本地编译产物。

## 1. 与 `src/utils/native-bridge.ts` 的严格契约

环境检测（`detectNativeEnv`）：

- 注入名必须是 `window.javaObj`（前端优先级：`javaObj` → `SmangaAndroid` → `AndroidBridge`）。
- UA 追加 `SmangaAPK/1.0`，满足 `isAndroidUA && (bridge || /SmangaAPK/)` ⇒ `environment: 'android-webview'`、`platform: 'android'`、`isWebView: true`、`hasAndroidBridge: true`。
- 必须在 `webView.loadUrl()` **之前** `addJavascriptInterface`，保证首屏脚本即可检测到桥。
- 前端 `App.vue` 读取 `javaObj?.edgeToEdge !== false`：桥实现为 `@JavascriptInterface fun edgeToEdge(): Boolean = true`，函数对象不等于 `false`，因此默认开启 Android 顶部安全区占位（`config.androidTopSeat = true`）。

宿主方法映射（`android/app/src/main/java/com/julao/smanga/SmangaBridge.kt` 全部为 `@JavascriptInterface`，UI 操作切主线程）：

| 前端调用（native-bridge.ts） | Android 实现 | 语义 |
| --- | --- | --- |
| `edgeToEdge()` / `setEdgeToEdge(enabled)` | `edgeToEdge` / `setEdgeToEdge` | 返回 `true` 表示当前为延伸布局；`setEdgeToEdge(false)` 关闭延伸并回退为系统栏内缩。 |
| `hasCredentials()` | `hasCredentials` | 检查当前服务器在 `CookieManager` 中是否有持久化 Cookie，返回 Boolean。 |
| `setStatusBarStyle(style, color)` | `setStatusBarStyle` / 别名 `setSystemBarStyle` | `style==='dark'` 表示深色背景（`#171827`）→ 状态栏/导航栏图标用浅色；`'light'` 表示浅色背景（`#F6F5FC`）→ 图标用深色。系统栏透明、根容器底色跟随 `color`。 |
| `setImmersive(enabled)` | `setImmersive` / 别名 `setFullscreen` | `WindowInsetsControllerCompat` 隐藏/恢复 `systemBars()`，`BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE`。 |
| `openExternal(url)` / `openUrl` | `openExternal` / 别名 `openUrl` | 仅允许 `http/https`，用 `Intent.ACTION_VIEW` 交系统浏览器；`target=_blank` 由 `WebChromeClient.onCreateWindow` 转交外链。 |
| `download(url, filename)` | `download(url, filename)` + `WebView.setDownloadListener` | `http/https` 走 `DownloadManager` 带 Cookie/UA/Referer 入队保存；`blob:`/`data:` 通过分块 Base64 原生写入系统 `Downloads`（API 29+ 走 `MediaStore.Downloads`），支持章节 CBZ/PDF 与原图下载。 |
| `share(title, text, url)` | `share` | `ACTION_SEND` 系统分享面板。 |
| 文件选择 | `SmangaBridge.selectFile` + `WebChromeClient.onShowFileChooser` | 页面 `<input type=file>` 走标准 `onShowFileChooser`（支持多选）；桥方法 `selectFile()` 可主动拉起 `ACTION_OPEN_DOCUMENT` 并通过 `window` 事件 `smanga:native-files` / `window.smangaNativeFileSelected(json)` 回传 URI。不要暴露同步 `pickFile`/`requestFilePicker`，否则前端会立即得到空数组。 |
| `postMessage(action, payload)` 兜底 | `postMessage(action, payload)` | 兼容 `setStatusBarStyle` / `setImmersive` / `setFullscreen` / `edgeToEdge` / `openExternal` / `download` / `share` / `selectFile`；前端对对象入参会走强类型方法，避免 JS 对象转 String 丢失字段。 |
| 返回键 | `MainActivity` 的 `OnBackPressedCallback` | 优先退出 HTML5 全屏，再经 `webView.evaluateJavascript` 同步调用 `window.smangaNativeBackSync()`（带 600ms 超时保护，依次询问优先级 1 弹窗 → 2 侧栏/搜索 → 3 阅读器 → 4 详情 → 5 历史 → 6 容器）；未消费再走 `webView.canGoBack()`，最后 2 秒内双击退出。 |

## 2. Liquid Glass / `backdrop-filter` 与 Edge-to-Edge 要点

- `AndroidManifest.xml` 设置 `android:hardwareAccelerated="true"`，主 Activity 设置 `android:enableOnBackInvokedCallback="false"` 保证异步 JS 返回键回调行为一致；WebView 保持默认 GPU 合成（显式 `LAYER_TYPE_HARDWARE`，不调用 `setLayerType(SOFTWARE)`），建议 Android System WebView ≥ 105 以支持现代 `backdrop-filter`。
- `WindowCompat.setDecorFitsSystemWindows(window, false)`；`statusBarColor`/`navigationBarColor` 透明；Android Q+ 关闭 `isNavigationBarContrastEnforced`；Android P+ 设置 `LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES`。
- `ViewCompat.setOnApplyWindowInsetsListener` 读取 `systemBars() | displayCutout()` 以及 `ime()` 作为根容器 padding，系统栏背后露出与前端同步的 `#F6F5FC` / `#171827` 底色；前端调用 `setStatusBarStyle`（或别名 `setSystemBarStyle`）同步根容器底色与 `isAppearanceLightStatusBars` / `isAppearanceLightNavigationBars`。
- 自托管服务常为 `http://192.168.x.x:9797`：Manifest 开启 `usesCleartextTraffic="true"`，WebView 使用 `MIXED_CONTENT_COMPATIBILITY_MODE`，同时保持 `allowFileAccess=false`、`allowFileAccessFromFileURLs=false`、`allowUniversalAccessFromFileURLs=false`。
- 启动页使用 `androidx.core:core-splashscreen`（`Theme.Smanga.Splash`）：淡紫蓝 `#F6F5FC` / 深色 `#171827` 背景 + `drawable/ic_launcher_foreground.xml` 品牌星标，`postSplashScreenTheme` 平滑衔接主界面，无白屏闪烁。
- 配置页 `SetupActivity`：`AuroraBackgroundView` 动态 Pastel 极光背景 + 圆角玻璃卡片 + 渐变 `GradientButton`；`/api/deploy/status` 异步探测（6 秒超时，http 失败自动尝试 https），支持「仅检测连通性」「仍然保存并进入」与返回阅读。
- 主容器 `MainActivity`：正常浏览与阅读器内禁用系统下拉刷新避免误触发重载，仅断网/错误态开启下拉重试；支持 `onShowCustomView`/`onHideCustomView` HTML5 全屏、主帧跨源外链转交系统浏览器、沉浸式自动隐藏右上角 ⋯ 按钮并铺满刘海区、切服自动清理旧 Cookie/缓存与 `onRenderProcessGone` 自动重建。
- 图标：`mipmap-*/ic_launcher*.png` 由 `assets/icon.icns` 透明圆角裁切生成（`ic_launcher_round` 同源），API 26+ 自适应图标 `mipmap-anydpi-v26/ic_launcher.xml` 由 `drawable/ic_launcher_background.xml` 深空渐变 + `drawable/ic_launcher_foreground.xml` Pastel 星标组成。
- Activity 声明 `configChanges="orientation|screenSize|screenLayout|smallestScreenSize|keyboardHidden|uiMode|density|fontScale"`，旋转/深色切换不重建 WebView；主题使用 `NoActionBar` 全屏内容承载前端自绘标题栏。

## 3. 工程结构与构建验证

```
android/
├── settings.gradle.kts / build.gradle.kts / gradle.properties
├── gradlew / gradlew.bat / gradle/wrapper/{gradle-wrapper.jar,gradle-wrapper.properties}  # Gradle 8.9
└── app/
    ├── build.gradle.kts / proguard-rules.pro
    └── src/main/
        ├── AndroidManifest.xml
        ├── java/com/julao/smanga/{MainActivity,SetupActivity,SmangaBridge,ServerConfig,AuroraBackgroundView,GradientButton}.kt
        └── res/{layout,drawable,drawable-night,values*,mipmap-*,xml}
```

本地构建（需 JDK 17 + Android SDK platform 35 / build-tools 35.0.0）：

```
cd android
./gradlew assembleDebug      # app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleRelease    # 配置 ANDROID_KEYSTORE_* 环境变量时产出已签名 release APK，否则为 app-release-unsigned.apk
```

CI：`.github/workflows/build-clients.yml` 的 `build-android` job 在 `ubuntu-latest` 上安装 JDK 17、Android SDK 35，还原 Secrets keystore 并执行 `./gradlew --no-daemon --stacktrace assembleDebug assembleRelease`，再用 `apksigner verify --print-certs` 校验 release 签名；推送 `v*` tag 时自动发布 `PastelComic-android-v<版本>.apk` 与 `-debug.apk` 到 GitHub Release。

## 4. 真机验收清单

1. 首次启动 Splash → 极光配置页过渡无白屏；输入自托管地址后一键探测成功并秒进 WebView。
2. 前端深浅主题切换时状态栏/导航栏图标与根容器底色同步；阅读器沉浸式隐藏/恢复系统栏。
3. 返回键优先级：弹窗 → 侧栏/搜索 → 阅读器 → 详情 → 历史 → 容器；未消费再回退 WebView 历史，最后 2 秒内双击退出。
4. 断网/服务停止时显示玻璃重试卡片；点击「重试」或「修改服务器地址」均正常；错误态下拉重试流畅，正常阅读不误触刷新。
5. 外部链接仅 `http/https` 交系统浏览器；下载在通知栏与顶部卡片均展示进度并保存到 `Downloads`；分享面板正常；`<input type=file>` 多选文件可上传。
