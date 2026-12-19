# Smanga macOS

Smanga 的 macOS 桌面客户端（瘦客户端）。基于 Electron，不内置后端，直接连接你自托管的 Smanga 服务端（如 [`wsdbb72/julao-smanga`](https://github.com/wsdbb72/julao-smanga) Docker 部署）。

## 下载

前往 [Releases](https://github.com/wsdbb72/smanga-macos/releases) 下载 `Smanga-darwin-*.zip`，解压后把 `Smanga.app` 拖入「应用程序」目录。

> 当前构建未做 Apple 签名/公证。首次打开如提示「无法验证开发者」：右键点击 App → 打开；或执行
>
> ```
> xattr -cr /Applications/Smanga.app
> ```

## 使用

1. 首次启动会弹出「连接服务器」页面，输入你的 Smanga 服务地址，例如 `http://192.168.1.10:9797`。
2. 客户端会做可达性检测（任何 HTTP 响应都算可达，包括 401）；检测失败也可以强制保存。
3. 之后直接进入 Smanga 网页界面，登录原账号即可，收藏、阅读进度与浏览器访问完全一致（同一服务端同一份数据）。
4. 想换服务器：菜单栏 Smanga → 「切换服务器…」（⌘,）。

配置文件保存在 `~/Library/Application Support/smanga-macos/config.json`。

## 特性

- 原生窗口 + macOS 应用菜单（⌘R 刷新、缩放、全屏）
- 页面内 `target=_blank` 外链自动交给系统浏览器打开
- 首次连接可达性检测，6 秒超时
- 无内置后端：客户端零状态，升级 Smanga 只需要升级服务端

## 从源码构建

要求 Node.js ≥ 18（建议 22）与 macOS。

```
npm ci   # 或 npm install
npm run make
```

产物在 `out/Smanga-darwin-*/`（zip 与 .app）。

## 授权说明

本项目遵循 GNU GPL v2（与上游 Smanga 一致）。桌面壳代码为原创精简实现，不包含 `smanga-adonis`（UNLICENSED）的任何代码；若要公开分发打包产物，请自行确认上游授权范围。
