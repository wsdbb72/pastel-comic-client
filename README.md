# Pastel Comic Client（宇宙漫画客户端）

[![License: MITNC-1.0](https://img.shields.io/badge/license-MITNC--1.0-blue)](./LICENSE)

> 宇宙漫画（Pastel Comic）的多端原生客户端：macOS / Windows 11 桌面端与 Android 原生端，零内置后端，直接连接你自托管的漫画媒体库服务。

客户端采用瘦客户端架构：桌面端基于 Electron 33，Android 端基于 Kotlin + Material 3 原生宿主，统一承载 Liquid Glass 风格的 Web 前端，应用名、窗口标题与菜单栏统一显示「宇宙漫画」。

## 功能概览

- **macOS 桌面端**：Electron 33 壳，支持 Apple Silicon（arm64）与 Intel（x64），原生 `hiddenInset` + `vibrancy: under-window` 毛玻璃质感，输出 DMG 与 ZIP。
- **Windows 11 桌面端**：原生 Mica 背景（Windows 10 自动回退纯色 Pastel 背景），提供绿色便携 ZIP 与 NSIS 安装向导 `.exe`（x64 / arm64），构建方法详见 [BUILD-WINDOWS.md](BUILD-WINDOWS.md)。
- **Android 原生端**：`android/` 为标准 Kotlin + Gradle KTS + AndroidX + Material 3 工程（minSdk 24 / targetSdk 35），包含 SplashScreen 启动页、Edge-to-Edge 沉浸式 WebView、Liquid Glass 极光玻璃配置页与完整 Native Bridge。
- **GitHub Actions 三端自动构建与 Release**：推送 `v*` tag 或手动触发 `.github/workflows/build-clients.yml`，自动构建 macOS（arm64/x64）、Windows（x64/arm64）与 Android（debug / release signed）全部产物并发布到 GitHub Release。

## 下载

当前最新版本：**v1.2.7**。前往 [Releases](https://github.com/wsdbb72/pastel-comic-client/releases)（由 GitHub Actions 自动构建并挂载）：

| 平台 | 文件 | 说明 |
| --- | --- | --- |
| macOS (Apple Silicon) | `PastelComic-macos-v<版本>-arm64.dmg` / `.zip` | M1 / M2 / M3 / M4 |
| macOS (Intel) | `PastelComic-macos-v<版本>-x64.dmg` / `.zip` | Intel 机型 |
| Windows x64 / arm64 安装器 | `PastelComic-windows-v<版本>-x64.exe` / `-arm64.exe` | NSIS 安装向导，可选安装目录 |
| Windows x64 / arm64 绿色包 | `PastelComic-windows-v<版本>-x64.zip` / `-arm64.zip` | 解压后直接运行压缩包内主程序，免安装 |
| Android | `PastelComic-android-v<版本>.apk` / `PastelComic-android-v<版本>-debug.apk` | 原生客户端；正式签名 release 可直接安装，debug 用于调试 |

### 安装说明

- **macOS**：双击 DMG 挂载，把「宇宙漫画.app」拖入「应用程序」。未做公证，首次打开如提示「无法验证开发者」：右键 App → 打开；或执行 `xattr -cr "/Applications/宇宙漫画.app"`。
- **Windows**：双击 `PastelComic-windows-v<版本>-<arch>.exe` 按向导安装（SmartScreen 提示「更多信息 → 仍要运行」属正常）；绿色包解压到任意目录运行主程序。Windows 11 自动启用 Mica，Windows 10 回退 Pastel 纯色背景。
- **Android**：允许「安装未知来源应用」后安装 APK。首次启动进入极光玻璃配置页，输入服务器地址（如 `http://192.168.1.10:9797`），点击「进入宇宙漫画」一键探测 `/api/deploy/status` 后直达阅读页；也可点右上角 ⋯ →「切换服务器…」或长按 ⋯ 按钮重新配置。

## 使用

1. 首次启动进入「连接服务器」页，输入自托管服务地址（例如 `http://192.168.1.10:9797`），缺省协议自动补 `http://`。
2. 点击主按钮会异步探测 `/api/deploy/status`（5 秒超时；`http` 不通自动尝试 `https`）；网络层失败时按钮变为「仍然保存」，可强制保存。
3. 之后进入漫画网页界面，数据、收藏、进度与浏览器访问一致。
4. 切换服务器：macOS 菜单栏 宇宙漫画 →「切换服务器…」（⌘,）；Windows 菜单 文件 →「切换服务器…」（Ctrl+,）；Android 右上角 ⋯ →「切换服务器…」。

桌面端配置保存在系统应用数据目录（macOS `~/Library/Application Support/`、Windows `%APPDATA%`）下的固定子目录，改名 / 升级不丢配置。

## Liquid Glass 与原生桥接

- **桌面端**：macOS `hiddenInset` + `vibrancy: under-window`，Windows 11 `backgroundMaterial: mica`（不支持时自动回退 `#F6F5FC` / `#171827`）；同步前端主题切换到原生外观；开启 GPU 光栅化保证 `backdrop-filter` 流畅。
- **Android 端**：SplashScreen API 淡紫蓝 `#F6F5FC`（深色 `#171827`）启动页衔接品牌星标，无白屏闪烁；配置页 Pastel 极光动态背景 + 圆角玻璃卡片 + 渐变主按钮；主容器 Edge-to-Edge 透明系统栏、硬件加速 WebView（GPU 合成 `backdrop-filter`）、下拉刷新、顶部页面进度、玻璃卡片断网重试与下载进度卡片。
- **安全桥接**：桌面端通过 `contextIsolation + sandbox` 预加载桥接（不暴露 Node 原语）；Android 端通过 `window.javaObj` 注入原生桥（`edgeToEdge`、`hasCredentials`、`setStatusBarStyle` / `setSystemBarStyle`、`setImmersive` / `setFullscreen`、`openExternal`、`download`、`share`、`selectFile`、`postMessage`），外链仅放行 `http/https`。
- **统一返回键语义**：Android 物理 / 手势返回优先询问前端返回处理逻辑（弹窗 → 侧栏 / 搜索 → 阅读器 → 详情 → 历史 → 容器），未消费再回退 WebView 历史，最后双击退出。
- **自托管友好**：允许明文 `http://192.168.x.x`、`MIXED_CONTENT_COMPATIBILITY_MODE`、Cookie 持久化，兼容自托管局域网部署。

更多桥接契约与适配细节见 [ANDROID-COMPAT.md](ANDROID-COMPAT.md)。

## 版本兼容矩阵

| 前端 / 环境 | 桌面端（macOS / Windows） | Android 原生端 |
| --- | --- | --- |
| 新版 Liquid Glass 前端 | 完整支持（原生桥接、主题事件同步） | 完整支持（`window.javaObj` 原生桥、`edgeToEdge` 探测、横幅/下载集成） |
| 旧版 Web 前端 | 正常浏览与登录 | 正常浏览与登录；桥接对象不影响网页降级逻辑 |
| 系统要求 | macOS 12+（arm64/x64）、Windows 10 1809+（x64/arm64；Mica 需 Win11 22000+） | Android 7.0+（API 24+），建议 Android System WebView ≥ 105 以支持 `backdrop-filter` |
| 自托管服务端 | Docker 部署，`http` / `https` 均可 | 同左；明文 `http` 已放行，自签 HTTPS 证书需自行信任 |

## 从源码构建

桌面端要求 Node.js ≥ 18（建议 22）；Android 端要求 JDK 17 + Android SDK（platform 35、build-tools 35.0.0）。

```bash
npm ci
npm run make                                   # 当前 macOS 架构打包 + zip
npm run make -- --arch=arm64                   # Apple Silicon
npm run make -- --platform=win32 --arch=x64    # Windows x64 绿色 zip
npm run make -- --platform=win32 --arch=arm64  # Windows arm64 绿色 zip
npm i -D electron-builder && npm run build:win # Windows x64 NSIS 安装器
npm run build:win:arm64                        # Windows arm64 NSIS 安装器
```

- macOS DMG：先在临时目录放 `宇宙漫画.app` 和 `/Applications` 软链接，再执行 `hdiutil create -volname "Pastel Comic" -srcfolder <staging_dir> -ov -format UDZO PastelComic-macos-v<版本>-<arch>.dmg`。
- Windows 安装器输出至 `dist-builder/`，Linux 云机无 Windows 真机构建详见 [BUILD-WINDOWS.md](BUILD-WINDOWS.md)。
- Android：

```bash
cd android
./gradlew assembleDebug      # app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleRelease    # 设置 4 个 ANDROID_KEYSTORE_* 环境变量后输出已签名 app-release.apk，否则为 app-release-unsigned.apk
```

正式签名所需环境变量（不要提交到仓库）：`ANDROID_KEYSTORE_PATH`（PKCS12 keystore 文件路径）、`ANDROID_KEYSTORE_PASSWORD`、`ANDROID_KEY_ALIAS`、`ANDROID_KEY_PASSWORD`。CI 从仓库 Secrets 读取同名值（另有 `ANDROID_KEYSTORE_BASE64`）。

### GitHub Actions 自动构建

`.github/workflows/build-clients.yml` 支持 `workflow_dispatch` 手动触发及 `v*` tag 推送触发：

- `build-macos`（macos-latest，arm64/x64 矩阵）：Forge 打包 zip + `hdiutil` 生成 DMG，统一输出 `PastelComic-macos-v<版本>-<arch>.dmg/.zip`；
- `build-windows`（windows-latest，x64/arm64 矩阵）：Forge 绿色 zip + electron-builder NSIS 安装器，统一输出 `PastelComic-windows-v<版本>-<arch>.exe/.zip`；
- `build-android`（ubuntu-latest，JDK 17 + Android SDK 35）：从 Secrets 还原 release keystore，构建 debug 与正式签名 release APK（`PastelComic-android-v<版本>.apk`），并用 `apksigner verify --print-certs` 校验签名；
- `release`（tag 触发）：汇总全部产物自动发布到 GitHub Release。

## 授权说明

桌面壳与 Android 原生宿主代码为原创精简实现，不包含任何第三方闭源后端代码；本项目采用 [MIT + NO CLAUDE License (MITNC-1.0)](./LICENSE)，版权归 `2026 Pastel Comic Contributors (wsdbb72)` 所有。本项目拒绝 Anthropic PBC 及其关联方与 Claude 系列爬虫抓取、用于 AI 训练或文本数据挖掘（TDM）。
