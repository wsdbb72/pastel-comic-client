# 宇宙漫画

Smanga 桌面/移动端客户端发布仓（原名 smanga-macos）。桌面端为 Electron 瘦客户端，不内置后端，直接连接你自托管的 Smanga 服务端（如 [`wsdbb72/julao-smanga`](https://github.com/wsdbb72/julao-smanga) Docker 部署）。应用名/菜单栏显示「宇宙漫画」。

## 下载

前往 [Releases](https://github.com/wsdbb72/smanga-macos/releases)：

| 平台 | 文件 | 说明 |
| --- | --- | --- |
| macOS (Apple Silicon) | `宇宙漫画-darwin-arm64-*.dmg` | M1/M2/M3/M4 |
| macOS (Intel) | `宇宙漫画-darwin-x64-*.dmg` | Intel 机型 |
| Windows x64 | `宇宙漫画-win32-x64-*.zip` | 解压后运行 `smanga.exe` |
| Android | `宇宙漫画-android-*.apk` | 上游 smanga 安卓版重打包发布 |

macOS 安装：双击 DMG 挂载，把「宇宙漫画.app」拖入「应用程序」。

> macOS 包未做签名/公证，首次打开如提示「无法验证开发者」：右键 App → 打开；或执行
>
> ```
> xattr -cr "/Applications/宇宙漫画.app"
> ```

## 使用

1. 首次启动弹出「连接服务器」页，输入 Smanga 服务地址，例如 `http://192.168.1.10:9797`。
2. 自动做可达性检测（任何 HTTP 响应都算可达）；失败也可强制保存。
3. 之后进入 Smanga 网页界面，数据、收藏、进度与浏览器访问一致。
4. 想换服务器：菜单栏 宇宙漫画 → 「切换服务器…」（⌘,）。

配置保存在 `~/Library/Application Support/smanga-macos/config.json`（固定目录，改名/升级不丢）。

## 特性

- 原生窗口 + 系统菜单（⌘R 刷新、缩放、全屏），菜单栏/Dock 显示「宇宙漫画」
- 页面内 `target=_blank` 外链自动交给系统浏览器
- 首次连接可达性检测（6 秒超时）
- 无内置后端：客户端零状态，升级 Smanga 只需要升级服务端

## 从源码构建

要求 Node.js ≥ 18（建议 22）。macOS 上可交叉打包 Windows 版（zip）；Linux 云机可构建 NSIS 安装器，详见 [BUILD-WINDOWS.md](BUILD-WINDOWS.md)。

```
npm ci   # 或 npm install
npm run make                          # darwin 原生架构
npm run make -- --arch=arm64          # Apple Silicon
npm run make -- --platform=win32      # Windows x64
```

产物在 `out/`；macOS DMG 用 `hdiutil create -volname 宇宙漫画 -srcfolder <app> -format UDZO xxx.dmg` 生成。

## 授权说明

桌面壳代码为原创精简实现，不包含 `smanga-adonis`（UNLICENSED）的任何代码；上游 Smanga 为 GNU GPL v2，本项目遵循 GPL v2。安卓 APK 来自上游 smanga 安卓版，若要公开分发请自行确认上游授权范围。
