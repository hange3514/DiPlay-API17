# DiPlay 0.1.148 无线 CarPlay 正式版

已收到实车反馈，之前卡在第 10 步的多 iPhone 切换现在可以正常完成。本次正式版沿用验证通过的 APK，保留原有签名和版本号，可覆盖安装同签名的旧无线版。已通过在线更新安装该包的用户可以继续使用。

## 无线多手机自动连接

- **只带一台已配对 iPhone 上车**时，车机自动尝试连接这台手机。上次投屏的手机不在场时，会继续尝试其他已配对手机。
- **多台已配对 iPhone 同时在场**时，优先尝试最近一次成功投屏的手机。需要时按此前成功投屏的顺序尝试其他手机。日常使用自动选机，首次使用新手机仍需在 iPhone 上完成系统配对和 CarPlay 确认。
- **修复第二台手机卡在第 10 步。** 旧逻辑遇到两台手机的历史 AirPlay 身份记录重叠时，要求第二台先有已保存的投屏绑定才允许接入。现在会核对当前蓝牙连接、投屏邀请确认、AirPlay Pair Verify 签名和传输身份，首次出画后为这台手机保存独立绑定，同时保留其他手机的记录。
- 保留上车自动连接和车机 Wi‑Fi Direct 组网。车机内置 Wi‑Fi 用于投屏、声音与触控，USB 蓝牙适配器用于配对和发起会话。全程无需 Android 系统 VPN 授权。

## 安装和验证范围

- **参考环境。** 2018 款比亚迪宋 DM，Freescale MX9A0，Android 4.2.2（API 17），车机固件 `V4.2.2.30.170830`，屏幕 1024 × 600。项目此前实测手机为 iPhone 15 Pro Max，iOS 26.2.1，主要使用绿联 CM591（USB ID `10D7:B012`）。CM390 代码参考开源上游，项目尚未在实车验证。
- **本次验证。** 用户反馈多手机切换已恢复。此前卡第 10 步的报告来自 Freescale MX9/API 17。通过 227 项本地回归，并完成 API 17 安装签名及在线更新包校验。
- **使用方式。** 插入 USB 蓝牙适配器，保持 iPhone 的蓝牙和 Wi‑Fi 开启。让 iPhone 通过 CarPlay 自动加入车机的 Wi‑Fi Direct 网络。已配对手机升级后可以保留原有记录。
- **反馈。** 如需提交问题，在车机内说明现象并主动提交日志。诊断报告发送至维护者的服务器。 [反馈与隐私](https://github.com/hange3514/DiPlay-API17/blob/main/docs/COMPATIBILITY_TESTING.md)

## APK 和源码

- 包名 `local.headunit.diplay.hybrid`，版本码 **149**，Android 4.2.2/API 17，ARMv7。
- APK 沿用实车验证包，文件名和应用内版本名保留原测试构建后缀。GitHub Release 按正式版发布。
- [下载 APK](https://github.com/hange3514/DiPlay-API17/releases/download/wireless-v0.1.148/DiPlay_API17_0.1.148-phone-enrollment-test.apk) · [SHA‑256 校验文件](https://github.com/hange3514/DiPlay-API17/releases/download/wireless-v0.1.148/SHA256SUMS-wireless-v0.1.148.txt)
- [对应源码](https://github.com/hange3514/DiPlay-API17/tree/wireless-v0.1.148/legacy-wireless) · [构建说明](https://github.com/hange3514/DiPlay-API17/blob/wireless-v0.1.148/legacy-wireless/BUILD.md) · [附件身份来源](https://github.com/hange3514/DiPlay-API17/blob/wireless-v0.1.148/docs/AUTH_PROVENANCE.md)

项目基于 DiPlay 和 xcertplay，USB 蓝牙栈参考 DiPlay-Legacy-Nissan，源码按 GPL-3.0 发布。 [第三方组件及许可](https://github.com/hange3514/DiPlay-API17/blob/wireless-v0.1.148/legacy-wireless/THIRD_PARTY_NOTICES.md)
