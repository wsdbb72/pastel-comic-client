module.exports = {
  packagerConfig: {
    asar: true,
    executableName: "smanga",
    // 未签名：自用可直接打开；如需分发请自行添加 osxSign / osxNotarize 配置
  },
  rebuildConfig: {},
  makers: [
    {
      name: "@electron-forge/maker-zip",
      platforms: ["darwin"],
    },
  ],
  plugins: [],
};
