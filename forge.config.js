const path = require("node:path");

module.exports = {
  packagerConfig: {
    asar: true,
    executableName: "smanga",
    // Electron Packager 会按平台自动补扩展名（darwin -> .icns）
    icon: path.resolve(__dirname, "assets/icon"),
    // 未签名：自用可直接打开；如需分发请自行添加 osxSign / osxNotarize 配置
  },
  rebuildConfig: {},
  makers: [
    {
      name: "@electron-forge/maker-zip",
      platforms: ["darwin", "win32"],
    },
  ],
  plugins: [],
};
