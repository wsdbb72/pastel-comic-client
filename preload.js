const { contextBridge, ipcRenderer } = require("electron");

/**
 * 安全桥接层：只暴露白名单方法，绝不暴露 ipcRenderer / require / process / fs 等 Node 原语。
 * 方法名与前端 src/utils/native-bridge.ts 对齐并做安全降级。
 */

const platform =
  process.platform === "darwin"
    ? "macos"
    : process.platform === "win32"
      ? "windows"
      : process.platform === "linux"
        ? "linux"
        : "web";

function parseOSVersion(ua, p) {
  try {
    if (p === "macos") {
      const m = ua.match(/Mac OS X\s(\d+[_.]\d+(?:[_.]\d+)?)/i);
      return m ? m[1].replace(/_/g, ".") : "";
    }
    if (p === "windows") {
      const m = ua.match(/Windows NT\s(\d+(?:\.\d+)*)/i);
      return m ? m[1] : "";
    }
    if (p === "linux") {
      const m = ua.match(/Linux\s([\w.-]+)/i);
      return m ? m[1] : "";
    }
  } catch {
    /* ignore */
  }
  return "";
}

function detectEnv() {
  const ua = typeof navigator !== "undefined" ? navigator.userAgent || "" : "";
  return {
    environment: "desktop-browser",
    platform,
    osVersion: parseOSVersion(ua, platform),
    isWebView: false,
    isMobile: false,
    isAndroid: false,
    isIOS: false,
    isDesktop: true,
    hasAndroidBridge: false,
    hasIOSBridge: false,
    isElectron: true,
    userAgent: ua,
  };
}

function normalizeHttpUrl(raw) {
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

function normalizeTheme(value) {
  if (value && typeof value === "object") value = value.theme ?? value.dark ?? value.colorTheme;
  if (value === true) return "dark";
  if (value === false) return "light";
  if (typeof value === "string") {
    const v = value.toLowerCase();
    if (v === "dark" || v === "light" || v === "system") return v;
  }
  return null;
}

function setTheme(theme) {
  const t = normalizeTheme(theme);
  if (!t) return Promise.resolve({ ok: false, error: "invalid theme" });
  return ipcRenderer.invoke("smanga:set-theme", t).catch(() => ({ ok: false }));
}

function setStatusBarStyle(style, color) {
  const s = style === "dark" ? "dark" : style === "light" ? "light" : null;
  if (!s) return Promise.resolve({ ok: false, error: "invalid style" });
  const safeColor = typeof color === "string" ? color.slice(0, 32) : undefined;
  return ipcRenderer
    .invoke("smanga:set-status-bar-style", s, safeColor)
    .catch(() => ({ ok: false, environment: "desktop-browser", style: s }));
}

function setImmersive(enabled) {
  return ipcRenderer.invoke("smanga:set-immersive", Boolean(enabled)).catch(() => false);
}

function setFullscreen(enabled) {
  return ipcRenderer.invoke("smanga:set-fullscreen", Boolean(enabled)).catch(() => false);
}

function toggleFullscreen() {
  return ipcRenderer.invoke("smanga:toggle-fullscreen").catch(() => false);
}

function onThemeChange(callback) {
  if (typeof callback !== "function") return () => {};
  const listener = (_event, payload) => {
    try {
      callback(payload);
    } catch {
      /* ignore */
    }
  };
  ipcRenderer.on("smanga:theme-changed", listener);
  return () => ipcRenderer.removeListener("smanga:theme-changed", listener);
}

function openExternal(url) {
  const target = normalizeHttpUrl(url);
  if (!target) return false;
  ipcRenderer.send("smanga:open-external", target);
  return true;
}

function downloadFile(payload) {
  const options = typeof payload === "string" ? { url: payload } : payload || {};
  if (typeof options.url === "string" && /^https?:\/\//i.test(options.url.trim())) {
    const target = normalizeHttpUrl(options.url);
    if (!target) return false;
    ipcRenderer.send("smanga:download-url", {
      url: target,
      filename: typeof options.filename === "string" ? options.filename.slice(0, 120) : "",
    });
    return true;
  }
  if (typeof document === "undefined" || !document.body) return false;
  const href = options.blob
    ? URL.createObjectURL(options.blob)
    : typeof options.data === "string"
      ? options.data
      : typeof options.url === "string"
        ? options.url
        : "";
  if (!href) return false;
  const link = document.createElement("a");
  link.href = href;
  if (typeof options.filename === "string" && options.filename) link.download = options.filename;
  link.rel = "noopener";
  link.style.display = "none";
  document.body.append(link);
  link.click();
  link.remove();
  if (options.blob) window.setTimeout(() => URL.revokeObjectURL(href), 60000);
  return true;
}

async function shareContent(payload = {}) {
  const data = {
    title: typeof payload.title === "string" ? payload.title : "",
    text: typeof payload.text === "string" ? payload.text : "",
    url: typeof payload.url === "string" ? payload.url : "",
  };
  try {
    if (typeof navigator !== "undefined" && typeof navigator.share === "function") {
      await navigator.share(data);
      return { shared: true, method: "web-share" };
    }
  } catch {
    return { shared: false, method: "cancelled" };
  }
  const text = [data.title, data.text, data.url].filter(Boolean).join("\n");
  if (text) {
    try {
      const ok = await ipcRenderer.invoke("smanga:copy-text", text);
      if (ok) return { shared: true, method: "clipboard" };
    } catch {
      /* ignore */
    }
  }
  return { shared: false, method: "unsupported" };
}

function pickFile(options = {}) {
  if (typeof document === "undefined") return Promise.resolve([]);
  return new Promise((resolve) => {
    const input = document.createElement("input");
    input.type = "file";
    if (typeof options.accept === "string" && options.accept) input.accept = options.accept;
    if (options.multiple) input.multiple = true;
    if (typeof options.capture === "string" && options.capture) input.setAttribute("capture", options.capture);
    input.style.position = "fixed";
    input.style.left = "-9999px";
    input.style.opacity = "0";
    let settled = false;
    const finish = (files) => {
      if (settled) return;
      settled = true;
      input.remove();
      resolve(files);
    };
    input.addEventListener("change", () => finish(Array.from(input.files || [])));
    input.addEventListener("cancel", () => finish([]));
    if (!document.body) {
      resolve([]);
      return;
    }
    document.body.append(input);
    input.click();
  });
}

function selectFile(options = {}) {
  const payload = {
    multiple: Boolean(options && options.multiple),
    accept: options && typeof options.accept === "string" ? options.accept.slice(0, 256) : "",
  };
  return ipcRenderer
    .invoke("smanga:show-open-dialog", payload)
    .catch(() => ({ canceled: true, filePaths: [] }));
}

function copyText(text) {
  if (typeof text !== "string") return Promise.resolve(false);
  return ipcRenderer.invoke("smanga:copy-text", text).catch(() => false);
}

const envInfo = detectEnv();
const platformInfo = {
  environment: envInfo.environment,
  platform: envInfo.platform,
  osVersion: envInfo.osVersion,
  isWebView: envInfo.isWebView,
  isMobile: envInfo.isMobile,
  isIOS: envInfo.isIOS,
  isAndroid: envInfo.isAndroid,
  isElectron: true,
};

contextBridge.exposeInMainWorld("smangaClient", {
  // 设置页配置（沿用既有契约）
  getConfig: () => ipcRenderer.invoke("get-config"),
  checkServer: (url) => ipcRenderer.invoke("check-server", typeof url === "string" ? url : ""),
  saveServerUrl: (url) => ipcRenderer.invoke("save-server-url", typeof url === "string" ? url : ""),
  openSetup: () => ipcRenderer.invoke("open-setup"),
  closeSetup: () => ipcRenderer.invoke("close-setup"),
  reloadServer: () => ipcRenderer.invoke("reload-server"),

  // 与 src/utils/native-bridge.ts 对齐的桌面桥接
  isElectron: true,
  platform,
  detectEnv,
  getEnv: detectEnv,
  refreshEnv: detectEnv,
  getPlatformInfo: () => ({ ...platformInfo }),
  getAppInfo: () => ipcRenderer.invoke("smanga:get-app-info").catch(() => ({})),
  getVersion: () =>
    ipcRenderer
      .invoke("smanga:get-app-info")
      .then((info) => (info && info.version) || "")
      .catch(() => ""),
  setTheme,
  setNativeTheme: setTheme,
  setStatusBarStyle,
  setImmersive,
  setFullscreen,
  toggleFullscreen,
  onThemeChange,
  openExternal,
  download: downloadFile,
  share: shareContent,
  pickFile,
  selectFile,
  copyText,
});

// 监听前端 Liquid Glass 主题类（html.smanga-dark-ui）与显式事件，同步原生窗口外观
(function observeFrontendTheme() {
  const inAppPage = typeof location !== "undefined" && /^https?:$/.test(location.protocol);
  if (!inAppPage || typeof document === "undefined") return;

  let lastDark = null;
  let timer = null;

  const readDark = () => {
    const root = document.documentElement;
    if (!root) return false;
    if (root.classList.contains("pastel-dark-ui") || root.classList.contains("smanga-dark-ui") || root.classList.contains("sa-dark")) return true;
    const attr = (root.getAttribute("data-theme") || root.getAttribute("data-color-theme") || "").toLowerCase();
    if (attr === "dark") return true;
    if (document.body && (document.body.classList.contains("pastel-dark-ui") || document.body.classList.contains("smanga-dark-ui") || document.body.classList.contains("sa-dark"))) return true;
    if (document.querySelector && document.querySelector(".sa-dark, .tb-dark, .sd-dark")) return true;
    return false;
  };

  const notify = () => {
    const dark = readDark();
    if (dark === lastDark) return;
    lastDark = dark;
    ipcRenderer.send("smanga:theme-detect", { dark });
  };

  const schedule = () => {
    clearTimeout(timer);
    timer = setTimeout(notify, 50);
  };

  const start = () => {
    notify();
    const root = document.documentElement;
    if (root) {
      new MutationObserver(schedule).observe(root, {
        attributes: true,
        attributeFilter: ["class", "data-theme", "data-color-theme"],
      });
    }
    window.addEventListener("smanga:theme-change", (event) => {
      const theme = normalizeTheme(event && event.detail);
      if (theme !== "dark" && theme !== "light") return;
      const dark = theme === "dark";
      if (dark === lastDark) return;
      lastDark = dark;
      ipcRenderer.send("smanga:theme-detect", { dark });
    });
  };

  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", start, { once: true });
  } else {
    start();
  }
})();

// ---------- macOS 客户端安全区（避开红绿灯，保留顶部拖拽条） ----------
(function setupMacosSafeArea() {
  if (platform !== "macos") return;
  if (typeof document === "undefined") return;

  const applyRoot = (fullscreen = false) => {
    const root = document.documentElement;
    if (!root) return;
    root.classList.add("is-macos-client");
    root.classList.toggle("is-macos-fullscreen", Boolean(fullscreen));
    root.style.setProperty("--mac-titlebar-safe-top", fullscreen ? "0px" : "38px");
  };

  const syncReaderDragbar = () => {
    const bar = document.getElementById("pastel-macos-dragbar");
    if (!bar) return;
    const isReader =
      Boolean(document.querySelector(".reader-shell, .browse-view, [data-reader-shell]")) ||
      /\/(?:reader|browse|flow|single|double|half|pdf)\b/i.test(
        (location.pathname || "") + " " + (location.hash || ""),
      );
    bar.classList.toggle("is-reader-narrow", isReader);
  };

  const injectStyle = () => {
    if (document.getElementById("pastel-macos-safe-style")) return;
    const style = document.createElement("style");
    style.id = "pastel-macos-safe-style";
    style.textContent = `
html.is-macos-client .sa-sidebar,
html.is-macos-client .pa-sidebar {
  box-sizing: border-box !important;
  height: 100% !important;
  max-height: 100% !important;
  min-height: 0 !important;
  overflow: hidden !important;
  padding-bottom: calc(12px + env(safe-area-inset-bottom, 0px)) !important;
}
html.is-macos-client .sa-logo-wrap,
html.is-macos-client .pa-sidebar-brand,
html.is-macos-client .ta-sidebar-brand,
html.is-macos-client .pa-brand,
html.is-macos-client .ta-brand,
html.is-macos-client .sidebar-brand,
html.is-macos-client .app-brand,
html.is-macos-client .brand-logo {
  flex: 0 0 auto !important;
  flex-shrink: 0 !important;
  padding-top: var(--mac-titlebar-safe-top, 38px) !important;
  box-sizing: border-box !important;
}
html.is-macos-client .sa-sidebar-scroll {
  flex: 1 1 auto !important;
  min-height: 0 !important;
  overflow-y: auto !important;
  overflow-x: hidden !important;
}
html.is-macos-client .sa-user {
  flex: 0 0 auto !important;
  flex-shrink: 0 !important;
  padding-bottom: env(safe-area-inset-bottom, 0px) !important;
  box-sizing: border-box !important;
}
html.is-macos-client #pastel-macos-dragbar {
  position: fixed;
  top: 0;
  left: 0;
  right: 0;
  height: var(--mac-titlebar-safe-top, 38px);
  z-index: 2147483000;
  -webkit-app-region: drag;
  app-region: drag;
  background: transparent;
  pointer-events: none;
}
html.is-macos-fullscreen #pastel-macos-dragbar {
  display: none !important;
}
html.is-macos-client #pastel-macos-dragbar.is-reader-narrow {
  right: auto;
  width: 96px;
}
html.is-macos-client button,
html.is-macos-client a,
html.is-macos-client input,
html.is-macos-client select,
html.is-macos-client [role="button"] {
  -webkit-app-region: no-drag !important;
  app-region: no-drag !important;
}
`;
    (document.head || document.documentElement).appendChild(style);
  };

  const ensureDragbar = () => {
    if (document.getElementById("pastel-macos-dragbar")) {
      syncReaderDragbar();
      return;
    }
    const bar = document.createElement("div");
    bar.id = "pastel-macos-dragbar";
    bar.setAttribute("aria-hidden", "true");
    (document.body || document.documentElement).appendChild(bar);
    syncReaderDragbar();
  };

  ipcRenderer.on("smanga:fullscreen-changed", (_event, payload) => {
    applyRoot(Boolean(payload && payload.fullscreen));
  });

  const applyAll = () => {
    applyRoot(false);
    injectStyle();
    ensureDragbar();
    window.addEventListener("hashchange", syncReaderDragbar);
    window.addEventListener("popstate", syncReaderDragbar);
    if (document.body) {
      let t = null;
      new MutationObserver(() => {
        clearTimeout(t);
        t = setTimeout(syncReaderDragbar, 120);
      }).observe(document.body, { childList: true, subtree: false });
    }
  };

  if (document.readyState === "loading") {
    applyRoot();
    document.addEventListener("DOMContentLoaded", applyAll, { once: true });
  } else {
    applyAll();
  }
})();
