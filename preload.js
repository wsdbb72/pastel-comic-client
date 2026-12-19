const { contextBridge, ipcRenderer } = require("electron");

contextBridge.exposeInMainWorld("smangaClient", {
  getConfig: () => ipcRenderer.invoke("get-config"),
  checkServer: (url) => ipcRenderer.invoke("check-server", url),
  saveServerUrl: (url) => ipcRenderer.invoke("save-server-url", url),
});
