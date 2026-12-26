const path = require("node:path");

module.exports = {
  packagerConfig: {
    asar: true,
    // 排除开发 / 构建目录，避免把 Android 产物及打包输出打进客户端
    ignore: [
      /^\/android($|\/)/,
      /^\/android-bridge($|\/)/,
      /^\/out($|\/)/,
      /^\/dist-builder($|\/)/,
      /^\/\.github($|\/)/,
      /^\/\.git($|\/)/,
      /^\/node_modules($|\/)/,
      /^\/README\.md$/,
      /^\/ANDROID-COMPAT\.md$/,
      /^\/BUILD-WINDOWS\.md$/,
    ],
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
