# 在 Linux 云机（instabox）上构建 Windows 版

本仓库的 Windows 产物（便携 zip 与 NSIS 安装器 Setup.exe）均可在任意 Linux x64 机器上构建，无需 Windows 真机。本文以 instabox Debian 13 云机为例，全部命令已实测通过（2026-12-21，产出 v1.1.2）。

## 0. 连接机器

instabox 实例：`ssh -p 2222 <token>@ssh.instabox.sh`

**注意**：国内网络下域名可能被代理接管（fake-ip），2222 端口不通。此时用真实 IP 直连：

```
dig +short ssh.instabox.sh @223.5.5.5   # 拿真实 IP（AWS）
ssh -p 2222 <token>@<真实IP>
```

环境要求（instabox 已预装）：

| 项目 | 要求 |
| --- | --- |
| 系统 | Linux x64（Debian/Ubuntu 均可） |
| Node.js | ≥ 18（instabox 预装 22） |
| git | 预装 |
| 磁盘 | ≥ 5G 可用（重要，见第 4 节） |
| wine | 仅 NSIS 安装器需要，第 3 节安装 |

## 1. 拉取代码并安装依赖

```
git clone --depth 1 https://github.com/wsdbb72/pastel-comic-client /tmp/pastel-comic-build
cd /tmp/pastel-comic-build
npm install --no-audit --no-fund
```

## 2. 构建 Windows 便携版（zip）

Electron Forge 直接交叉打包，无需额外依赖：

```
npx electron-forge make --platform=win32 --arch=x64
ls -lh out/make/zip/win32/x64/
# → 宇宙漫画-win32-x64-<版本>.zip（CI 发布时会重命名为 PastelComic-windows-v<版本>-x64.zip）
```

## 3. 构建 Windows 安装器（Setup.exe，推荐）

### 3.1 安装 wine（首次）

NSIS 打包后 electron-builder 要在 wine 里运行一次安装器来生成卸载程序，**必须同时有 32 位支持**，否则报 `wine: failed to load syswow64\ntdll.dll`：

```
sudo apt-get update
sudo apt-get install -y wine wine64
sudo dpkg --add-architecture i386
sudo apt-get update && sudo apt-get install -y wine32:i386
rm -rf ~/.wine   # 若之前用残缺环境建过 prefix
wine cmd /c "echo ok"   # 验证：输出 ok 即就绪
```

（instabox 有免密 sudo；无 sudo 权限的机器可跳过本节，只构建第 2 节的 zip。）

### 3.2 打包

配置已在仓库 `electron-builder.yml`（`directories.output: dist-builder`，支持 x64 / arm64 NSIS），直接：

```
npm i -D electron-builder          # 首次
npx electron-builder --win nsis --x64
ls -lh dist-builder/*.exe
# → PastelComic-windows-v<版本>-x64.exe
```

说明：
- 未配置签名证书，SmartScreen 可能提示，属正常（个人分发场景）
- 也可以在 macOS 上执行本节命令，NSIS 依赖为原生 Linux/macOS 二进制，不依赖 Windows

## 4. 磁盘空间（16G 小盘机器必看）

构建过程会同时存在：Linux 版 Electron（npm install 下载）+ Windows 版 Electron（打包下载）+ 解包产物 + zip。实测峰值超出 10G 可用盘会 `ENOSPC`。建议：

```
# 构建前清理
rm -rf node_modules/electron/dist ~/.npm/_cacache ~/.cache/electron
# 只需要 NSIS 时可跳过第 2 节；只要 zip 时做完第 2 节再删 out/
df -h /   # 确认 ≥ 4G 可用再跑 electron-builder
```

## 5. 取回产物

在本机执行（中文文件名可直接用）：

```
scp -P 2222 <token>@<真实IP>:/tmp/pastel-comic-build/dist-builder/PastelComic-windows-v*-x64.exe ./
scp -P 2222 <token>@<真实IP>:/tmp/pastel-comic-build/out/make/zip/win32/x64/宇宙漫画-win32-x64-*.zip ./PastelComic-windows-v<版本>-x64.zip
```

## 6. 发布到 GitHub Release

```
gh release upload v<版本> PastelComic-windows-v<版本>-x64.exe PastelComic-windows-v<版本>-x64.zip
```

## 7. 收尾清理（instabox 是共享/临时盘）

```
rm -rf /tmp/pastel-comic-build ~/.wine
```

## 附：常见问题

| 现象 | 原因 | 处理 |
| --- | --- | --- |
| `ssh: Operation timed out` | 域名被 fake-ip 代理接管，非标准端口不通 | 用真实 IP 直连（第 0 节） |
| `ERR_INVALID_PACKAGE_CONFIG ... app-builder-bin` | npm 缓存中的包损坏 | `rm -rf node_modules package-lock.json && npm cache clean --force && npm install` |
| `ENOSPC: no space left on device` | 16G 盘被多套 Electron 二进制占满 | 第 4 节清理后重跑 |
| `spawn wine ENOENT` | 未装 wine | 第 3.1 节 |
| `wine: failed to load syswow64\ntdll.dll` / `FormatMessage failed` | wine prefix 缺 32 位支持 | `dpkg --add-architecture i386` + `apt install wine32:i386`，删 `~/.wine` 重建 |
| `wine64: command not found` | Debian 13 的命令名是 `wine`（含 64 位运行时） | 用 `wine` 即可 |
