# DiPlay 0.44.74 有线 CarPlay 通话与兼容性测试版

## 本次更新

- **通话音量补偿** 在系统媒体音量的基础上增加 −12 至 +12 dB 补偿，默认 0 dB。日常音乐继续通过媒体音量调节。
- **ALSA 直采回声消除** 使用应用实际播放的通话、媒体和导航等可用参考信号，减少扬声器声音回灌到麦克风。原车应用直接播放且未经过 DiPlay 的声音不在此参考范围内。
- **通话流畅度和挂断恢复** 调整语音包排序、通话和回铃音的起播缓冲及短时丢包补偿，处理挂断后媒体音频的路径恢复。
- **原车空调等弹窗兼容** 前台焦点恢复时同步投屏状态，增加「原车弹窗 → 保留系统栏」选项。默认仍可全屏投屏。
- **画面和导航音质对照** 保留原生分辨率，补充 25 FPS 档和 USB 到达、解码、提交画面的分段统计。匹配的 ATC8317 车机可对照导航音质，默认沿用已有方式。

## 安装与验证范围

通过 USB 数据线连接 iPhone，按系统提示允许 DiPlay 访问 USB。若弹出图库访问 iPhone 的对话框，选择「取消」。投屏走应用内网络协议栈，无需 Android VPN 授权。 相同签名的旧版本可覆盖安装。

项目实车参考为 **2018 款比亚迪宋 DM**、Freescale MX9A0（Android 4.2.2/API 17，1024 × 600）、iPhone 15 Pro Max（iOS 26.2.1）。本次 APK 已通过 API 17 签名和包内容核对。有线 JVM 协议和行为回归通过 567 项。新增功能的实际效果与其他车型的兼容性仍需实车确认。

遇到问题可停车后在应用内填写现象并提交日志。主动提交的诊断报告会发送至维护者的服务器。[反馈与隐私](https://github.com/hange3514/DiPlay-API17/blob/main/docs/COMPATIBILITY_TESTING.md)

## 下载与源码

- [下载 APK](https://github.com/hange3514/DiPlay-API17/releases/download/v0.44.74-call-audio-continuity-test/DiPlay_API17_0.44.74-call-audio-continuity-test.apk)
- 包名 `local.headunit.diplay`，versionCode `209`，Android 4.2.2/API 17，ARMv7。
- SHA-256 `931bd9ef35e922d1e5eedd75cb8a8304d93a5561048223ea1d4ad163a94ac065`。
- [对应源码](https://github.com/hange3514/DiPlay-API17/tree/v0.44.74-call-audio-continuity-test/legacy) · [构建说明](https://github.com/hange3514/DiPlay-API17/blob/v0.44.74-call-audio-continuity-test/docs/BUILD.md) · [附件身份来源](https://github.com/hange3514/DiPlay-API17/blob/v0.44.74-call-audio-continuity-test/docs/AUTH_PROVENANCE.md)。

项目基于 [DiPlay](https://github.com/shihabal3amri/DiPlay)，按 GPL-3.0 发布。回声消除使用 SpeexDSP，版权与许可随 APK 和源码提供。
