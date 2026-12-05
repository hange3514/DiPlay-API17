# DiPlay 0.44.75 有线 CarPlay 正式版

有线 0.44.75 采用车机在线更新通道的原签名 APK，版本码 **210**。已安装同一更新包的用户无需重装。

## 本次更新

- **应用双向语音。** 按实际协商的麦克风输入识别兼容 PCM 语音流。电话、Siri 和豆包等应用的双向语音可使用对应的车机语音路由、播放预缓冲和短时丢包恢复。
- **麦克风处理。** 统一通话和应用语音的采集处理。支持车机 ALSA 直采时，使用相应回声参考和滤波，降低车载扬声器声音回灌。
- **兼容性改进。** 延续通话音量补偿、外拨回铃缓冲、挂断后的媒体恢复、有线自动连接及方向盘按键。支持按车机屏幕参数适配画面、双指触控和帧率对照。原车空调等系统弹窗可通过「原车弹窗 → 保留系统栏」兼容，匹配的 ATC8317 车机可使用「导航音质」对照。

## 安装与验证范围

使用 USB 数据线连接 iPhone。首次按系统提示授权 DiPlay 访问 USB，如弹出图库访问 iPhone 的对话框，选择「取消」。通过 APK 内的 USB NCM 网络协议栈运行 CarPlay，连接过程无需 Android 系统 VPN 授权。同签名的旧有线版可直接覆盖。

项目的实车参考为 **2018 款比亚迪宋 DM**、Freescale MX9A0、Android 4.2.2（API 17）、固件 `V4.2.2.30.170830`、1024 × 600，手机为 **iPhone 15 Pro Max / iOS 26.2.1**。本版通过 **573 项本地回归**，已校验 API 17 签名和在线升级包一致性。

停车时可在「问题反馈」填写现象并提交报告。 [反馈与隐私说明](https://github.com/hange3514/DiPlay-API17/blob/main/docs/COMPATIBILITY_TESTING.md)

## 下载与源码

- `local.headunit.diplay`，应用内版本 `0.44.75-app-voice-playout`，versionCode **210**，Android 4.2.2 / API 17，ARMv7。
- [下载 APK](https://github.com/hange3514/DiPlay-API17/releases/download/v0.44.75/DiPlay_API17_0.44.75-app-voice-playout.apk) · [SHA‑256 校验文件](https://github.com/hange3514/DiPlay-API17/releases/download/v0.44.75/SHA256SUMS-v0.44.75.txt)
- [对应源码](https://github.com/hange3514/DiPlay-API17/tree/v0.44.75/legacy) · [构建说明](https://github.com/hange3514/DiPlay-API17/blob/v0.44.75/docs/BUILD.md) · [附件身份来源](https://github.com/hange3514/DiPlay-API17/blob/v0.44.75/docs/AUTH_PROVENANCE.md)

项目基于 DiPlay，源码按 GPL-3.0 发布。回声消除所用 SpeexDSP 的版权与许可随 APK 和源码提供。
