const {
  app,
  BrowserWindow,
  Menu,
  shell,
  ipcMain,
  nativeTheme,
  dialog,
  clipboard,
  session,
} = require("electron");
const path = require("node:path");
const fs = require("node:fs");
const os = require("node:os");

// 固定 userData 目录，应用改名/升级后服务器地址等配置不丢失
app.setPath("userData", path.join(app.getPath("appData"), "smanga-macos"));

// Liquid Glass 的 backdrop-filter 依赖 GPU 合成，保持硬件光栅化开启
app.commandLine.appendSwitch("enable-gpu-rasterization");

/**
 * 宇宙漫画 桌面瘦客户端（macOS / Windows / Linux）
 * - 首次启动弹出服务器地址设置页，地址保存在 userData/config.json
 * - 主窗口直接加载自托管宇宙漫画服务端（Docker 部署即可）
 * - 原生毛玻璃 / Mica 质感，与应用内 Liquid Glass 主题动态同步
 */

const APP_TITLE = "宇宙漫画";
const THEME_BG = { light: "#F6F5FC", dark: "#171827" };
const isMac = process.platform === "darwin";
const isWin = process.platform === "win32";

let mainWindow = null;
let setupWindow = null;
let currentDark = false;
const pendingDownloadPaths = new Map();

function configFile() {
  return path.join(app.getPath("userData"), "config.json");
}

function loadConfig() {
  try {
    return JSON.parse(fs.readFileSync(configFile(), "utf8"));
  } catch {
    return {};
  }
}

function saveConfig(cfg) {
  fs.mkdirSync(path.dirname(configFile()), { recursive: true });
  fs.writeFileSync(configFile(), JSON.stringify(cfg, null, 2), "utf8");
}

function normalizeUrl(raw) {
  if (typeof raw !== "string") return null;
  let url = raw.trim();
  if (!url) return null;
  if (!/^https?:\/\//i.test(url)) url = "http://" + url;
  try {
    const u = new URL(url);
    if (u.protocol !== "http:" && u.protocol !== "https:") return null;
    // 去掉末尾斜杠，保留可能存在的子路径
    return u.origin + u.pathname.replace(/\/+$/, "");
  } catch {
    return null;
  }
}

function normalizeExternalUrl(raw) {
  if (typeof raw !== "string") return null;
  const trimmed = raw.trim();
  if (!trimmed || trimmed.length > 4096) return null;
  try {
    const u = new URL(trimmed);
    if (u.protocol !== "http:" && u.protocol !== "https:") return null;
    return u.toString();
  } catch {
    return null;
  }
}

function isHttpUrl(raw) {
  return Boolean(normalizeExternalUrl(raw));
}

function sameOrigin(a, b) {
  try {
    return new URL(a).origin === new URL(b).origin;
  } catch {
    return false;
  }
}

function openExternalSafe(raw) {
  const url = normalizeExternalUrl(raw);
  if (!url) return false;
  shell.openExternal(url).catch(() => {});
  return true;
}

async function checkServer(url) {
  // 优先探测无需鉴权的 /api/deploy/status，失败再回退 /api/media
  for (const endpoint of ["/api/deploy/status", "/api/media"]) {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), 5000);
    try {
      const res = await fetch(url + endpoint, {
        signal: controller.signal,
        redirect: "follow",
      });
      return { ok: true, status: res.status };
    } catch (err) {
      if (endpoint === "/api/media") {
        return { ok: false, error: err.name === "AbortError" ? "连接超时（5 秒）" : String(err.message || err) };
      }
    } finally {
      clearTimeout(timer);
    }
  }
  return { ok: false, error: "连接失败" };
}

// ---------- 原生窗口外观（Liquid Glass / Mica） ----------

function supportsWindowsMica() {
  if (!isWin) return false;
  // Windows 11 22000+ 才支持 Mica；Windows 10 回退为纯色背景，避免报错
  const build = Number(String(os.release()).split(".")[2] || 0);
  return build >= 22000;
}

function chromeOptions() {
  const opts = {
    backgroundColor: THEME_BG.light,
  };
  if (isMac) {
    opts.titleBarStyle = "hiddenInset";
    opts.trafficLightPosition = { x: 14, y: 14 };
    opts.vibrancy = "under-window";
    opts.visualEffectState = "active";
    // 透明内容层让 vibrancy 材质透出，页面本身可绘制 Liquid Glass
    opts.backgroundColor = "#00000000";
  } else if (isWin && supportsWindowsMica()) {
    opts.backgroundMaterial = "mica";
  }
  return opts;
}

function secureWebPreferences() {
  return {
    preload: path.join(__dirname, "preload.js"),
    contextIsolation: true,
    nodeIntegration: false,
    nodeIntegrationInWorker: false,
    nodeIntegrationInSubFrames: false,
    sandbox: true,
    webSecurity: true,
    allowRunningInsecureContent: false,
    webviewTag: false,
    spellcheck: false,
    safeDialogs: true,
    navigateOnDragDrop: false,
  };
}

function createBrowserWindow(options) {
  try {
    return new BrowserWindow(options);
  } catch {
    // 优雅回退：去掉当前系统可能不支持的毛玻璃参数，使用纯色背景
    const fallback = { ...options };
    delete fallback.vibrancy;
    delete fallback.visualEffectState;
    delete fallback.backgroundMaterial;
    delete fallback.titleBarStyle;
    delete fallback.trafficLightPosition;
    fallback.backgroundColor = THEME_BG.light;
    return new BrowserWindow(fallback);
  }
}

function applyWindowBackground(win, dark) {
  if (!win || win.isDestroyed()) return;
  const bg = dark ? THEME_BG.dark : THEME_BG.light;
  try {
    if (isMac) {
      // macOS 由 NSAppearance 驱动 vibrancy 材质与 trafficLights 明暗
      win.setBackgroundColor("#00000000");
    } else {
      win.setBackgroundColor(bg);
    }
  } catch {
    /* ignore */
  }
}

function applyTheme(dark, source = "frontend") {
  currentDark = Boolean(dark);
  try {
    nativeTheme.themeSource = currentDark ? "dark" : "light";
  } catch {
    /* ignore */
  }
  const payload = {
    dark: currentDark,
    theme: currentDark ? "dark" : "light",
    backgroundColor: currentDark ? THEME_BG.dark : THEME_BG.light,
    source,
  };
  for (const win of BrowserWindow.getAllWindows()) {
    if (!win || win.isDestroyed()) continue;
    applyWindowBackground(win, currentDark);
    try {
      win.webContents.send("smanga:theme-changed", payload);
    } catch {
      /* ignore */
    }
  }
  return payload;
}

// ---------- 窗口创建与安全护栏 ----------

function windowForSender(event) {
  if (!event || !event.sender) return null;
  const win = BrowserWindow.fromWebContents(event.sender);
  if (!win || win.isDestroyed()) return null;
  if (win !== mainWindow && win !== setupWindow) return null;
  return win;
}

function attachWindowGuards(win, { serverUrl = null, allowSameOrigin = false } = {}) {
  win.webContents.setWindowOpenHandler(({ url }) => {
    openExternalSafe(url);
    return { action: "deny" };
  });

  win.webContents.on("will-attach-webview", (event) => {
    event.preventDefault();
  });

  win.webContents.on("will-navigate", (event, targetUrl) => {
    if (!isHttpUrl(targetUrl)) {
      event.preventDefault();
      return;
    }
    if (allowSameOrigin && serverUrl && sameOrigin(targetUrl, serverUrl)) return;
    event.preventDefault();
    openExternalSafe(targetUrl);
  });
}

async function dispatchFrontendBack(win) {
  try {
    const handled = await win.webContents.executeJavaScript(
      `(async () => {
        try {
          const fn = window.smangaNativeBack || window.onBackPressed || window.onAndroidBackPressed;
          if (typeof fn === "function") return Boolean(await fn());
          return false;
        } catch { return false; }
      })()`,
      true,
    );
    return Boolean(handled);
  } catch {
    return false;
  }
}

async function goBack(win) {
  if (!win || win.isDestroyed()) return;
  if (await dispatchFrontendBack(win)) return;
  if (win.isDestroyed()) return;
  const nav = win.webContents.navigationHistory;
  try {
    if (nav) {
      if (nav.canGoBack()) nav.goBack();
    } else if (win.webContents.canGoBack()) {
      win.webContents.goBack();
    }
  } catch {
    /* ignore */
  }
}

function goForward(win) {
  if (!win || win.isDestroyed()) return;
  const nav = win.webContents.navigationHistory;
  try {
    if (nav) {
      if (nav.canGoForward()) nav.goForward();
    } else if (win.webContents.canGoForward()) {
      win.webContents.goForward();
    }
  } catch {
    /* ignore */
  }
}

function attachNavigationShortcuts(win) {
  win.webContents.on("before-input-event", (event, input) => {
    if (input.type !== "keyDown") return;
    const altOnly = input.alt && !input.control && !input.meta;
    if (altOnly && input.key === "ArrowLeft") {
      event.preventDefault();
      void goBack(win);
    } else if (altOnly && input.key === "ArrowRight") {
      event.preventDefault();
      goForward(win);
    }
  });

  win.on("app-command", (_event, command) => {
    if (command === "browser-backward") void goBack(win);
    else if (command === "browser-forward") goForward(win);
  });

  if (isMac) {
    win.on("swipe", (_event, direction) => {
      if (direction === "right") void goBack(win);
      else if (direction === "left") goForward(win);
    });
  }
}

function createMainWindow(serverUrl) {
  if (mainWindow && !mainWindow.isDestroyed()) {
    mainWindow.focus();
    return;
  }
  mainWindow = createBrowserWindow({
    width: 1280,
    height: 820,
    minWidth: 960,
    minHeight: 600,
    title: APP_TITLE,
    autoHideMenuBar: true,
    show: false,
    ...chromeOptions(),
    webPreferences: secureWebPreferences(),
  });
  applyWindowBackground(mainWindow, currentDark);
  mainWindow.loadURL(serverUrl);

  const showMain = () => {
    if (mainWindow && !mainWindow.isDestroyed() && !mainWindow.isVisible()) mainWindow.show();
  };
  mainWindow.once("ready-to-show", showMain);
  mainWindow.webContents.once("did-finish-load", showMain);
  // 远端页面整页导航后补注 macOS 安全区标记，避免 preload 场景差异导致丢失
  mainWindow.webContents.on("did-finish-load", () => {
    if (!isMac || !mainWindow || mainWindow.isDestroyed()) return;
    mainWindow.webContents
      .executeJavaScript(
        `(() => {
          try {
            const root = document.documentElement;
            if (!root) return;
            root.classList.add("is-macos-client");
            root.style.setProperty("--mac-titlebar-safe-top", "38px");
          } catch {}
        })()`,
        true,
      )
      .catch(() => {});
  });

  // 主文档加载失败时展示友好重试页（忽略主动取消 -3）
  mainWindow.webContents.on("did-fail-load", (_event, errorCode, errorDescription, validatedURL, isMainFrame) => {
    if (!isMainFrame || errorCode === -3 || !mainWindow || mainWindow.isDestroyed()) return;
    showMain();
    const safeDesc = String(errorDescription || "网络连接失败").replace(/[<>&"]/g, "");
    const safeUrl = String(validatedURL || serverUrl || "").replace(/[<>&"]/g, "");
    const html = `<!doctype html><html lang="zh-CN"><head><meta charset="utf-8"><title>连接失败 · 宇宙漫画</title>
<style>body{margin:0;min-height:100vh;display:grid;place-items:center;font-family:-apple-system,BlinkMacSystemFont,"PingFang SC","Microsoft YaHei",sans-serif;background:${currentDark ? "#171827;color:#F0F0FA" : "#F6F5FC;color:#252840"}}
.card{max-width:420px;padding:28px 30px;border-radius:20px;text-align:center;background:${currentDark ? "rgba(37,40,64,.88);border:1px solid rgba(255,255,255,.12)" : "rgba(255,255,255,.88);border:1px solid rgba(102,137,245,.2)"};box-shadow:0 18px 44px rgba(40,50,110,.16)}
h2{margin:0 0 8px;font-size:19px}p{margin:0 0 18px;font-size:13px;opacity:.78;word-break:break-all}
.btns{display:flex;gap:10px;justify-content:center}button{height:38px;padding:0 18px;border-radius:999px;border:0;font-weight:700;cursor:pointer}
.pri{background:linear-gradient(135deg,#6689F5,#A78BFA);color:#fff}.sec{background:rgba(130,140,180,.18);color:inherit}</style></head>
<body><div class="card"><h2>无法连接服务器</h2><p>${safeUrl}<br/>${safeDesc} (${Number(errorCode) || 0})</p>
<div class="btns"><button class="pri" onclick="location.href=${JSON.stringify(serverUrl)}">重新连接</button>
<button class="sec" onclick="window.smangaClient&&window.smangaClient.openSetup&&window.smangaClient.openSetup()">切换服务器</button></div></div></body></html>`;
    mainWindow.loadURL("data:text/html;charset=utf-8," + encodeURIComponent(html)).catch(() => {});
  });

  // 锁定窗口标题为「宇宙漫画」，不被网页 document.title 覆盖
  mainWindow.on("page-title-updated", (event) => {
    event.preventDefault();
    if (mainWindow && !mainWindow.isDestroyed()) mainWindow.setTitle(APP_TITLE);
  });

  attachWindowGuards(mainWindow, { serverUrl, allowSameOrigin: true });
  attachNavigationShortcuts(mainWindow);

  mainWindow.on("closed", () => {
    mainWindow = null;
  });
}

function createSetupWindow() {
  setupWindow = createBrowserWindow({
    width: 640,
    height: 540,
    resizable: false,
    title: "连接服务器 · 宇宙漫画",
    show: false,
    ...chromeOptions(),
    webPreferences: secureWebPreferences(),
  });
  applyWindowBackground(setupWindow, currentDark);
  setupWindow.loadFile("setup.html");
  setupWindow.once("ready-to-show", () => {
    if (setupWindow && !setupWindow.isDestroyed()) setupWindow.show();
  });
  attachWindowGuards(setupWindow, {});
  setupWindow.on("closed", () => {
    setupWindow = null;
  });
}

function openSetupWindow() {
  if (setupWindow && !setupWindow.isDestroyed()) {
    setupWindow.focus();
    return;
  }
  const prevMain = mainWindow;
  createSetupWindow();
  if (prevMain && !prevMain.isDestroyed()) prevMain.close();
}

function activeMainWindow() {
  const focused = BrowserWindow.getFocusedWindow();
  if (focused && focused === mainWindow && !focused.isDestroyed()) return focused;
  return mainWindow && !mainWindow.isDestroyed() ? mainWindow : null;
}

function buildMenu() {
  const appMenu = isMac
    ? {
        label: app.name,
        submenu: [
          { role: "about" },
          { type: "separator" },
          {
            label: "切换服务器…",
            accelerator: "CmdOrCtrl+,",
            click: openSetupWindow,
          },
          { type: "separator" },
          { role: "hide" },
          { role: "hideOthers" },
          { role: "unhide" },
          { type: "separator" },
          { role: "quit" },
        ],
      }
    : {
        label: "文件",
        submenu: [
          {
            label: "切换服务器…",
            accelerator: "CmdOrCtrl+,",
            click: openSetupWindow,
          },
          { type: "separator" },
          { role: "quit", label: "退出" },
        ],
      };

  const template = [
    appMenu,
    {
      label: "编辑",
      submenu: [
        { role: "undo" },
        { role: "redo" },
        { type: "separator" },
        { role: "cut" },
        { role: "copy" },
        { role: "paste" },
        { role: "selectAll" },
      ],
    },
    {
      label: "导航",
      submenu: [
        {
          label: "后退",
          accelerator: "CmdOrCtrl+[",
          click: () => {
            const win = activeMainWindow();
            if (win) void goBack(win);
          },
        },
        {
          label: "前进",
          accelerator: "CmdOrCtrl+]",
          click: () => {
            const win = activeMainWindow();
            if (win) goForward(win);
          },
        },
        { type: "separator" },
        { role: "reload" },
        { role: "forceReload" },
        { type: "separator" },
        { role: "zoomIn" },
        { role: "zoomOut" },
        { role: "resetZoom" },
        { type: "separator" },
        { role: "togglefullscreen" },
      ],
    },
    {
      label: "窗口",
      submenu: [
        { role: "minimize" },
        { role: "close" },
      ],
    },
    {
      label: "帮助",
      submenu: [
        {
          label: "宇宙漫画项目主页",
          click: () => openExternalSafe("https://github.com/wsdbb72/pastel-comic"),
        },
        {
          label: "Pastel Comic 服务端 (Docker)",
          click: () => openExternalSafe("https://github.com/wsdbb72/pastel-comic"),
        },
      ],
    },
  ];
  Menu.setApplicationMenu(Menu.buildFromTemplate(template));
}

// ---------- IPC（设置页 + Native Bridge） ----------
ipcMain.handle("get-config", (event) => (windowForSender(event) ? loadConfig() : {}));
ipcMain.handle("open-setup", (event) => {
  if (!windowForSender(event)) return false;
  openSetupWindow();
  return true;
});

ipcMain.handle("check-server", async (event, raw) => {
  if (!windowForSender(event)) return { ok: false, error: "未授权的请求" };
  const url = normalizeUrl(raw);
  if (!url) return { ok: false, error: "地址无效，请输入 http(s)://host[:port]" };
  let result = await checkServer(url);
  // http 不通时自动尝试 https（常见：服务端只配了 443，80 端口无跳转）
  if (!result.ok && url.startsWith("http://")) {
    const httpsUrl = url.replace(/^http:\/\//, "https://");
    const retry = await checkServer(httpsUrl);
    if (retry.ok) return { ...retry, url: httpsUrl, upgraded: true };
  }
  return { ...result, url };
});

ipcMain.handle("save-server-url", (event, raw) => {
  if (!windowForSender(event)) return { ok: false, error: "未授权的请求" };
  const url = normalizeUrl(raw);
  if (!url) return { ok: false, error: "地址无效" };
  saveConfig({ serverUrl: url });
  if (setupWindow && !setupWindow.isDestroyed()) setupWindow.close();
  if (mainWindow && !mainWindow.isDestroyed()) mainWindow.close();
  createMainWindow(url);
  return { ok: true, url };
});

ipcMain.handle("smanga:get-app-info", (event) => {
  if (!windowForSender(event)) return {};
  const platform = isMac ? "macos" : isWin ? "windows" : process.platform === "linux" ? "linux" : "web";
  return {
    name: APP_TITLE,
    productName: APP_TITLE,
    version: app.getVersion(),
    platform,
    arch: process.arch,
    osVersion: typeof process.getSystemVersion === "function" ? process.getSystemVersion() : os.release(),
    isPackaged: app.isPackaged,
    isElectron: true,
    versions: {
      electron: process.versions.electron,
      chrome: process.versions.chrome,
      node: process.versions.node,
    },
    backgroundColor: currentDark ? THEME_BG.dark : THEME_BG.light,
    theme: currentDark ? "dark" : "light",
  };
});

ipcMain.handle("smanga:set-theme", (event, raw) => {
  if (!windowForSender(event)) return { ok: false };
  let theme = raw;
  if (theme && typeof theme === "object") theme = theme.theme ?? theme.dark ?? theme.colorTheme;
  if (typeof theme === "boolean") theme = theme ? "dark" : "light";
  if (typeof theme === "string") theme = theme.toLowerCase();
  if (theme !== "dark" && theme !== "light" && theme !== "system") return { ok: false, error: "invalid theme" };
  if (theme === "system") {
    return { ok: true, ...applyTheme(nativeTheme.shouldUseDarkColors, "system") };
  }
  return { ok: true, ...applyTheme(theme === "dark", "frontend") };
});

ipcMain.handle("smanga:set-status-bar-style", (event, style) => {
  if (!windowForSender(event)) return { ok: false };
  // 与 native-bridge.ts 一致：'dark' 表示深色背景（深色主题），'light' 表示浅色背景
  if (style !== "dark" && style !== "light") return { ok: false, error: "invalid style" };
  return { ok: true, ...applyTheme(style === "dark", "status-bar") };
});

ipcMain.on("smanga:theme-detect", (event, payload) => {
  if (!windowForSender(event)) return;
  if (!payload || typeof payload.dark !== "boolean") return;
  if (payload.dark !== currentDark) applyTheme(payload.dark, "frontend");
});

ipcMain.handle("smanga:set-immersive", (event, enabled) => {
  const win = windowForSender(event);
  if (!win) return false;
  const next = Boolean(enabled);
  try {
    win.setFullScreen(next);
  } catch {
    return false;
  }
  return next;
});

ipcMain.handle("smanga:set-fullscreen", (event, enabled) => {
  const win = windowForSender(event);
  if (!win) return false;
  const next = Boolean(enabled);
  try {
    win.setFullScreen(next);
  } catch {
    return false;
  }
  return next;
});

ipcMain.handle("smanga:toggle-fullscreen", (event) => {
  const win = windowForSender(event);
  if (!win) return false;
  try {
    const next = !win.isFullScreen();
    win.setFullScreen(next);
    return next;
  } catch {
    return false;
  }
});

ipcMain.on("smanga:open-external", (event, raw) => {
  if (!windowForSender(event)) return;
  openExternalSafe(raw);
});

ipcMain.on("smanga:download-url", async (event, payload) => {
  const win = windowForSender(event);
  if (!win) return;
  const options = typeof payload === "string" ? { url: payload } : payload || {};
  const url = normalizeExternalUrl(options.url);
  if (!url) return;
  let defaultPath = "download";
  try {
    const preferred = typeof options.filename === "string" ? options.filename.trim() : "";
    const rawName = preferred || decodeURIComponent(new URL(url).pathname.split("/").pop() || "");
    const safeName = rawName.replace(/[\\/:*?"<>|\u0000-\u001f]/g, "_").trim().slice(0, 120);
    if (safeName) defaultPath = safeName;
  } catch {
    /* ignore */
  }
  try {
    const result = await dialog.showSaveDialog(win, { defaultPath });
    if (result.canceled || !result.filePath) return;
    const queue = pendingDownloadPaths.get(win.webContents.id) || [];
    queue.push({ url, filePath: result.filePath });
    pendingDownloadPaths.set(win.webContents.id, queue);
    win.webContents.downloadURL(url);
  } catch {
    /* ignore */
  }
});

ipcMain.handle("smanga:copy-text", (event, text) => {
  if (!windowForSender(event)) return false;
  if (typeof text !== "string") return false;
  try {
    clipboard.writeText(text.slice(0, 100000));
    return true;
  } catch {
    return false;
  }
});

ipcMain.handle("smanga:show-open-dialog", async (event, options) => {
  const win = windowForSender(event);
  if (!win) return { canceled: true, filePaths: [] };
  const opts = options && typeof options === "object" ? options : {};
  const properties = ["openFile"];
  if (opts.multiple) properties.push("multiSelections");
  const dialogOptions = { properties };
  if (typeof opts.accept === "string" && opts.accept.trim()) {
    const exts = opts.accept
      .split(",")
      .map((s) => s.trim().replace(/^\./, "").toLowerCase())
      .filter((s) => /^[a-z0-9*+_-]+$/.test(s))
      .slice(0, 8);
    if (exts.length && !exts.includes("*")) {
      dialogOptions.filters = [{ name: "支持的文件", extensions: exts }];
    }
  }
  try {
    const result = await dialog.showOpenDialog(win, dialogOptions);
    return { canceled: result.canceled, filePaths: result.filePaths };
  } catch {
    return { canceled: true, filePaths: [] };
  }
});

// ---------- 生命周期 ----------
nativeTheme.on("updated", () => {
  const dark = nativeTheme.shouldUseDarkColors;
  if (dark === currentDark) return;
  currentDark = dark;
  const payload = {
    dark: currentDark,
    theme: currentDark ? "dark" : "light",
    backgroundColor: currentDark ? THEME_BG.dark : THEME_BG.light,
    source: "system",
  };
  for (const win of BrowserWindow.getAllWindows()) {
    if (!win || win.isDestroyed()) continue;
    applyWindowBackground(win, currentDark);
    try {
      win.webContents.send("smanga:theme-changed", payload);
    } catch {
      /* ignore */
    }
  }
});

app.whenReady().then(() => {
  if (isWin) app.setAppUserModelId("com.pastelcomic.desktop");
  currentDark = nativeTheme.shouldUseDarkColors;

  session.defaultSession.on("will-download", (_event, item, webContents) => {
    const id = webContents && webContents.id;
    const queue = id != null ? pendingDownloadPaths.get(id) : null;
    if (Array.isArray(queue) && queue.length) {
      const chain = item.getURLChain ? item.getURLChain() : [item.getURL()];
      let idx = queue.findIndex((entry) => chain.includes(entry.url));
      if (idx < 0) idx = 0;
      const [picked] = queue.splice(idx, 1);
      if (!queue.length) pendingDownloadPaths.delete(id);
      if (picked && picked.filePath) {
        try {
          item.setSavePath(picked.filePath);
        } catch {
          /* ignore */
        }
      }
    }
  });

  buildMenu();
  const cfg = loadConfig();
  if (cfg.serverUrl) {
    createMainWindow(cfg.serverUrl);
  } else {
    createSetupWindow();
  }

  app.on("activate", () => {
    if (!mainWindow && !setupWindow) {
      const c = loadConfig();
      if (c.serverUrl) createMainWindow(c.serverUrl);
      else createSetupWindow();
    }
  });
});

app.on("window-all-closed", () => {
  if (process.platform !== "darwin") app.quit();
});
