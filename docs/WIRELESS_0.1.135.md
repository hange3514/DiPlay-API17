# DiPlay 0.1.135 无线 CarPlay 连接与通话测试版

## 本次更新

- **无线连接第 10 步** 改进 MX9 系列连接时 AirPlay 配对验证与已配对 iPhone 的身份核对。验证过的旧身份可按公钥对应继续连接，换机或记录不一致时给出针对性指引。
- **蓝牙回连** 调整搜索和已配对手机的尝试顺序，处理旧连接尚未释放和单台手机暂时不可用的情况。
- **通话音量补偿** 在媒体音量基础上增加 −12 至 +12 dB 补偿，默认 0 dB。设置保存在车机端。
- **通话与语音播放** 改进语音起播和接收顺序处理，减少短缺包导致的断续。ALSA 直采增加基于应用播放参考的回声消除，尽量减少对端回声和应用内导航声回灌。

## 安装与验证范围

车机使用自带 Wi-Fi 创建 Wi-Fi Direct 群组，蓝牙主要用绿联 CM591（USB ID `10D7:B012`）。保持 iPhone 蓝牙和 Wi-Fi 开启，由手机自动加入投屏网络。代码中保留 CM390 路径，参考下方实车范围选择适配器。 相同签名的旧版本可覆盖安装。

项目实车参考为 **2018 款比亚迪宋 DM**、Freescale MX9A0（Android 4.2.2/API 17，1024 × 600）、iPhone 15 Pro Max（iOS 26.2.1）。本次 APK 已通过 API 17 签名和包内容核对。无线配对验证、回连和会话授权的 JVM 回归通过 32 项。新增功能的实际效果与其他车型的兼容性仍需实车确认。

遇到问题可停车后在应用内填写现象并提交日志。主动提交的诊断报告会发送至维护者的服务器。[反馈与隐私](https://github.com/hange3514/DiPlay-API17/blob/main/docs/COMPATIBILITY_TESTING.md)

## 下载与源码

- [下载 APK](https://github.com/hange3514/DiPlay-API17/releases/download/wireless-v0.1.135-mx9-airplay-binding-test/DiPlay_API17_0.1.135-mx9-airplay-binding-test.apk)
- 包名 `local.headunit.diplay.hybrid`，versionCode `136`，Android 4.2.2/API 17，ARMv7。
- SHA-256 `a2769b50e47ce3b17e6f24508556dd6f8628366a0e9a39b6def52bcad6b6b7a7`。
- [对应源码](https://github.com/hange3514/DiPlay-API17/tree/wireless-v0.1.135-mx9-airplay-binding-test/legacy-wireless) · [构建说明](https://github.com/hange3514/DiPlay-API17/blob/wireless-v0.1.135-mx9-airplay-binding-test/legacy-wireless/BUILD.md) · [附件身份来源](https://github.com/hange3514/DiPlay-API17/blob/wireless-v0.1.135-mx9-airplay-binding-test/docs/AUTH_PROVENANCE.md)。

项目基于 [DiPlay](https://github.com/shihabal3amri/DiPlay)，按 GPL-3.0 发布。回声消除使用 SpeexDSP，版权与许可随 APK 和源码提供。
