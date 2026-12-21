# 宇宙漫画

Smanga 桌面 / Android 原生客户端发布仓（原名 smanga-macos）。客户端为瘦客户端、零内置后端，直接连接你自托管的 Smanga 服务端（如 [`wsdbb72/julao-smanga`](https://github.com/wsdbb72/julao-smanga) Docker 部署）。应用名/窗口标题/菜单栏统一显示「宇宙漫画」。

- **macOS / Windows 桌面端**：Electron 33 壳，原生毛玻璃 / Mica 质感，与新版 Liquid Glass 前端外观实时同步。
- **Android 原生端**：`android/` 为标准 Kotlin + Gradle KTS + AndroidX + Material 3 工程（包名 `com.julao.smanga`，minSdk 24 / targetSdk 35），启动页、极光玻璃配置页、Edge-to-Edge 沉浸式 WebView 与完整原生桥接。

## 下载

前往 [Releases](https://github.com/wsdbb72/smanga-macos/releases)（由 GitHub Actions 自动构建并挂载）：

| 平台 | 文件 | 说明 |
| --- | --- | --- |
| macOS (Apple Silicon) | `宇宙漫画-darwin-arm64-*.dmg` / `.zip` | M1/M2/M3/M4 |
| macOS (Intel) | `宇宙漫画-darwin-x64-*.dmg` / `.zip` | Intel 机型 |
| Windows x64 / arm64 安装器 | `宇宙漫画-Setup-<版本>-x64.exe` / `-arm64.exe` | NSIS 安装向导，可选安装目录 |
| Windows x64 / arm64 绿色包 | `宇宙漫画-win32-x64-*.zip` / `宇宙漫画-win32-arm64-*.zip` | 解压后直接运行 `smanga.exe`，免安装 |
| Android | `宇宙漫画-android-<版本>-debug.apk` / `-release-unsigned.apk` | 原生客户端；release 未签名，可自行用 apksigner 签名 |

### 安装说明

- **macOS**：双击 DMG 挂载，把「宇宙漫画.app」拖入「应用程序」。未做公证，首次打开如提示「无法验证开发者」：右键 App → 打开；或执行 `xattr -cr "/Applications/宇宙漫画.app"`。
- **Windows**：双击 `Setup.exe` 按向导安装（SmartScreen 提示「更多信息 → 仍要运行」属正常）；绿色包解压到任意目录运行 `smanga.exe`。Windows 11 自动启用 Mica，Windows 10 回退 Pastel 纯色背景。
- **Android**：允许「安装未知来源应用」后安装 APK。首次启动进入极光玻璃配置页，输入服务器地址（如 `http://192.168.1.10:9797`），点击「进入宇宙漫画」一键探测 `/api/deploy/status` 后直达阅读页；也可点右上角 ⋯ →「切换服务器…」或长按 ⋯ 按钮重新配置。

## 使用

1. 首次启动进入「连接服务器」页，输入 Smanga 服务地址（例如 `http://192.168.1.10:9797`），缺省协议自动补 `http://`。
2. 点击主按钮会异步探测 `/api/deploy/status`（6 秒超时；`http` 不通自动尝试 `https`）；网络层失败时按钮变为「仍然保存并进入」，可强制保存。
3. 之后进入 Smanga 网页界面，数据、收藏、进度与浏览器访问一致。
4. 切换服务器：macOS 菜单栏 宇宙漫画 →「切换服务器…」（⌘,）；Windows 菜单 文件 →「切换服务器…」（Ctrl+,）；Android 右上角 ⋯ →「切换服务器…」。

桌面端配置保存在固定目录 `smanga-macos/config.json`（macOS `~/Library/Application Support/`、Windows `%APPDATA%`），改名/升级不丢。

## Liquid Glass 特性

- 桌面端：macOS `hiddenInset` + `vibrancy: under-window`，Windows 11 `backgroundMaterial: mica`（不支持时自动回退 `#F6F5FC` / `#171827`）；监听 `html.smanga-dark-ui` 与主题事件同步原生外观；GPU 光栅化开启保证 `backdrop-filter` 流畅。
- Android 端：SplashScreen API 淡紫蓝 `#F6F5FC`（深色 `#171827`）启动页衔接品牌星标，无白屏闪烁；配置页 Pastel 极光动态背景 + 圆角玻璃卡片 + 渐变主按钮；主容器 Edge-to-Edge 透明系统栏、硬件加速 WebView（GPU 合成 `backdrop-filter`）、下拉刷新、顶部页面进度、玻璃卡片断网重试与下载进度卡片。
- 安全桥接：桌面端 `window.smangaClient`（contextIsolation + sandbox，不暴露 Node 原语）；Android 端 `window.javaObj`（`SmangaBridge`：`edgeToEdge`、`hasCredentials`、`setStatusBarStyle`/`setSystemBarStyle`、`setImmersive`/`setFullscreen`、`openExternal`、`download`、`share`、`selectFile`、`postMessage`），外链仅放行 `http/https`。
- 统一返回键语义：Android 物理/手势返回优先调用前端 `window.smangaNativeBack()`（弹窗 → 侧栏/搜索 → 阅读器 → 详情 → 历史 → 容器），未消费再 `goBack()`，最后双击退出。
- 服务地址自托管友好：允许明文 `http://192.168.x.x`、`MIXED_CONTENT_COMPATIBILITY_MODE`、Cookie 持久化与 UA 追加 `SmangaAPK/1.0`。

## 版本兼容矩阵

| 前端 / 环境 | 桌面端（macOS / Windows） | Android 原生端 |
| --- | --- | --- |
| 新版 Liquid Glass 前端 | 完整支持（`window.smangaClient`、主题事件同步） | 完整支持（`window.javaObj`、UA `SmangaAPK/1.0`、`edgeToEdge` 探测） |
| 旧版 Smanga Web 前端 | 正常浏览与登录 | 正常浏览与登录；`javaObj` 为方法对象，不影响网页降级逻辑 |
| 系统要求 | macOS 12+（arm64/x64）、Windows 10 1809+（x64/arm64；Mica 需 Win11 22000+） | Android 7.0+（API 24+），建议 Android System WebView ≥ 105 以支持 `backdrop-filter` |
| 自托管服务端 | `julao-smanga` / `smanga` Docker，`http`/`https` 均可 | 同左；明文 `http` 已放行，自签 HTTPS 证书需自行信任 |

更多桥接契约与适配细节见 [ANDROID-COMPAT.md](ANDROID-COMPAT.md)。

## 从源码构建

桌面端要求 Node.js ≥ 18（建议 22）；Android 端要求 JDK 17 + Android SDK（platform 35、build-tools 35.0.0）。

```
npm ci
npm run make                                   # 当前 macOS 架构打包 + zip
npm run make -- --arch=arm64                   # Apple Silicon
npm run make -- --platform=win32 --arch=x64    # Windows x64 绿色 zip
npm run make -- --platform=win32 --arch=arm64  # Windows arm64 绿色 zip
npm i -D electron-builder && npm run build:win # Windows x64 NSIS 安装器
npm run build:win:arm64                        # Windows arm64 NSIS 安装器
```

- macOS DMG：`hdiutil create -volname 宇宙漫画 -srcfolder "out/宇宙漫画-darwin-<arch>/宇宙漫画.app" -ov -format UDZO xxx.dmg`。
- Windows 安装器输出至 `dist-builder/`，Linux 云机无 Windows 真机构建详见 [BUILD-WINDOWS.md](BUILD-WINDOWS.md)。
- Android：

```
cd android
./gradlew assembleDebug      # app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleRelease    # app/build/outputs/apk/release/app-release-unsigned.apk
```

### GitHub Actions 自动构建

`.github/workflows/build-clients.yml` 支持 `workflow_dispatch` 手动触发及 `v*` tag 推送触发：

- `build-macos`（macos-latest，arm64/x64 矩阵）：Forge 打包 zip + `hdiutil` 生成 DMG；
- `build-windows`（windows-latest，x64/arm64 矩阵）：Forge 绿色 zip + electron-builder NSIS `Setup.exe`；
- `build-android`（ubuntu-latest，JDK 17 + Android SDK 35）：构建 debug 与 release unsigned APK；
- `release`（tag 触发）：汇总全部产物自动发布到 GitHub Release。

## 授权说明

桌面壳与 Android 原生宿主代码为原创精简实现，不包含 `smanga-adonis`（UNLICENSED）的任何代码；上游 Smanga 为 GNU GPL v2，本项目遵循 GPL v2。
