const { app, BrowserWindow, Menu, shell, ipcMain } = require("electron");
const path = require("node:path");
const fs = require("node:fs");

// 固定 userData 目录，应用改名/升级后服务器地址等配置不丢失
app.setPath("userData", path.join(app.getPath("appData"), "smanga-macos"));

/**
 * Smanga macOS 瘦客户端
 * - 首次启动弹出服务器地址设置页，地址保存在 userData/config.json
 * - 主窗口直接加载自托管 Smanga 服务端（Docker 部署即可）
 * - 应用菜单支持随时「切换服务器」
 */

let mainWindow = null;
let setupWindow = null;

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

async function checkServer(url) {
  // 任何 HTTP 响应（含 401/404）都视为可达，能区分网络层错误即可
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), 6000);
  try {
    const res = await fetch(url + "/api/media", {
      signal: controller.signal,
      redirect: "follow",
    });
    return { ok: true, status: res.status };
  } catch (err) {
    return { ok: false, error: err.name === "AbortError" ? "连接超时（6 秒）" : String(err.message || err) };
  } finally {
    clearTimeout(timer);
  }
}

function createMainWindow(serverUrl) {
  mainWindow = new BrowserWindow({
    width: 1280,
    height: 820,
    minWidth: 960,
    minHeight: 600,
    title: "宇宙漫画",
    backgroundColor: "#1f1f1f",
    autoHideMenuBar: true,
    webPreferences: {
      preload: path.join(__dirname, "preload.js"),
      contextIsolation: true,
      nodeIntegration: false,
      spellcheck: false,
    },
  });
  mainWindow.loadURL(serverUrl);

  // 锁定窗口标题为「宇宙漫画」，不被网页 document.title 覆盖
  mainWindow.on("page-title-updated", (event) => {
    event.preventDefault();
    mainWindow.setTitle("宇宙漫画");
  });

  // 外部链接（帮助页、文档站等 target=_blank）交给系统浏览器
  mainWindow.webContents.setWindowOpenHandler(({ url }) => {
    if (/^https?:\/\//i.test(url)) shell.openExternal(url);
    return { action: "deny" };
  });

  // 防止页面 title 覆盖成乱码之外的体验问题：保留页面标题即可
  mainWindow.on("closed", () => {
    mainWindow = null;
  });
}

function createSetupWindow() {
  setupWindow = new BrowserWindow({
    width: 560,
    height: 420,
    resizable: false,
    title: "连接服务器 · 宇宙漫画",
    backgroundColor: "#f5f6f8",
    webPreferences: {
      preload: path.join(__dirname, "preload.js"),
      contextIsolation: true,
      nodeIntegration: false,
      spellcheck: false,
    },
  });
  setupWindow.loadFile("setup.html");
  setupWindow.on("closed", () => {
    setupWindow = null;
  });
}

function openSetupWindow() {
  if (setupWindow) {
    setupWindow.focus();
    return;
  }
  if (mainWindow) mainWindow.close();
  createSetupWindow();
}

function buildMenu() {
  const template = [
    ...(process.platform === "darwin"
      ? [
          {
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
          },
        ]
      : []),
    {
      label: "窗口",
      submenu: [
        { role: "reload" },
        { role: "forceReload" },
        { type: "separator" },
        { role: "zoomIn" },
        { role: "zoomOut" },
        { role: "resetZoom" },
        { type: "separator" },
        { role: "togglefullscreen" },
        { role: "minimize" },
        { role: "close" },
      ],
    },
    {
      label: "帮助",
      submenu: [
        {
          label: "Smanga 项目主页",
          click: () => shell.openExternal("https://github.com/lkw199711/smanga"),
        },
        {
          label: "julao-smanga (Docker fork)",
          click: () => shell.openExternal("https://github.com/wsdbb72/julao-smanga"),
        },
      ],
    },
  ];
  Menu.setApplicationMenu(Menu.buildFromTemplate(template));
}

// ---------- IPC（设置页使用） ----------
ipcMain.handle("get-config", () => loadConfig());

ipcMain.handle("check-server", async (_e, raw) => {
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

ipcMain.handle("save-server-url", (_e, raw) => {
  const url = normalizeUrl(raw);
  if (!url) return { ok: false, error: "地址无效" };
  saveConfig({ serverUrl: url });
  if (setupWindow) setupWindow.close();
  createMainWindow(url);
  return { ok: true, url };
});

// ---------- 生命周期 ----------
app.whenReady().then(() => {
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
