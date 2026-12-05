# DiPlay API 17 · 有线和无线 CarPlay

基于 [DiPlay](https://github.com/shihabal3amri/DiPlay) 的 Android 4.2.2（API 17）车机移植，兼顾开机自动连接、原车音频和方向盘按键。项目代码按 GPL-3.0 发布。

## 正式版下载

| 版本 | 下载和说明 | 适用方式 |
| --- | --- | --- |
| **有线 0.44.75** | [**下载 APK**](https://github.com/hange3514/DiPlay-API17/releases/download/v0.44.75/DiPlay_API17_0.44.75-app-voice-playout.apk) · [发布说明及校验文件](https://github.com/hange3514/DiPlay-API17/releases/tag/v0.44.75) | iPhone 通过 USB 数据线连接。改善双向语音、通话和原车兼容性。 |
| **无线 0.1.148** | [**下载 APK**](https://github.com/hange3514/DiPlay-API17/releases/download/wireless-v0.1.148/DiPlay_API17_0.1.148-phone-enrollment-test.apk) · [发布说明及校验文件](https://github.com/hange3514/DiPlay-API17/releases/tag/wireless-v0.1.148) | CM390 或 CM591 配合车机 Wi-Fi Direct，支持多 iPhone 自动切换。 |

两个 APK 都支持 **Android 4.2.2 / API 17、ARMv7**。同签名的旧版可以覆盖安装。GitHub 提供与各自在线更新通道相同的安装包，已更新至上表版本的用户无需重新安装。无线包保留实车验证时的版本名后缀。

[实测车型与 iOS 对照](#实测车型与兼容性) · [历史版本与测试版](https://github.com/hange3514/DiPlay-API17/releases) · [完整更新记录](CHANGELOG.md)

**QQ群「就是耍」 · `1078069411`**。用 QQ 扫码或搜索群号加入，欢迎交流不同车型的适配情况。

<a href="docs/images/qq-group-1078069411.jpg"><img src="docs/images/qq-group-1078069411.jpg" width="230" alt="QQ群「就是耍」1078069411 的加群二维码"></a> [提交问题与日志](#适配交流与问题反馈)

## 开机自动连接，全程免系统 VPN

- **有线。** 首次插线时，允许 DiPlay 访问 USB 设备，并在 iPhone 上确认 CarPlay。若车机弹出图库访问 iPhone 的窗口，选择「取消」。开启自动连接后，车机会在开机时检测设备，插入哪台 iPhone 就连接哪台。
- **无线。** 插入外置 USB 蓝牙适配器，保持 iPhone 蓝牙和 Wi-Fi 开启，并在两端完成首次配对和 CarPlay 确认。投屏所需的 Wi-Fi Direct 群组由支持该能力的车机创建，iPhone 自动加入。使用前关闭车机普通热点，车载移动数据可以保持开启。两款实测可用的外置蓝牙为绿联 CM390 和 CM591。 [适配器与连接原理](#无线蓝牙适配器与连接原理)
- **在应用内处理网络。** 有线版将 USB NCM 上的 IPv6、TCP、UDP 交给 APK 内的 lwIP 协议栈。无线版使用车机 Wi-Fi Direct 的本地链路。两种方式在日常使用时均无需创建 Android 系统 VPN 或重复确认 VPN 授权。

## 无线蓝牙适配器与连接原理

**CM390 和 CM591 都已实测可以连接无线 CarPlay。** 在维护者的测试环境中，**CM390 连得更快**。

| USB 蓝牙适配器 | 本项目的底层连接方式 |
| --- | --- |
| **绿联 CM390** | Realtek RTL8761BU 系列，实测 USB ID `2B89:6275`。应用在识别到需要补丁的控制器时，通过 USB HCI 加载固件。正常回连会先尝试已配对 iPhone，还可发布 CarPlay 蓝牙发现信息，接受手机发起的连接。 |
| **绿联 CM591** | Actions ATS2851，USB ID `10D7:B012`。使用芯片自带固件，应用按该芯片的 HCI 响应处理可发现状态。在本项目中优先由车机主动连接已配对手机，首次配对时可主动搜索和连接。 |

**蓝牙负责建立会话。** DiPlay 通过 USB HCI 直接操作适配器，在应用内处理经典蓝牙连接、服务发现、配对与 RFCOMM。iAP2 通过 RFCOMM 完成认证和投屏邀请，iPhone 随后加入车机的 Wi‑Fi Direct 网络。画面、声音和触控数据通过 Wi‑Fi 传输。

**连接速度受回连流程影响。** 两款芯片的初始化、设备发现和回连策略有差别。在等待回连时，CM390 可接受 iPhone 主动建立的蓝牙连接，随后进入 iAP2。CM591 主动连接时如果手机暂时未响应，可能需要重试。这些是代码中影响此前等待时间的环节。实测结论适用于本次测试环境，投屏后的画面和声音还取决于 Wi‑Fi 链路及车机处理能力。 [蓝牙初始化源码](https://github.com/hange3514/DiPlay-API17/blob/wireless-v0.1.148/legacy-wireless/src/com/shilapi/xcertplay/usbbt/UsbBtFirmwareLoader.kt#L117) · [自动回连与设备选择源码](https://github.com/hange3514/DiPlay-API17/blob/wireless-v0.1.148/legacy-wireless/src/local/headunit/diplay/WiredService.kt#L1609) · [Bluetooth SIG 的 USB HCI 规范](https://www.bluetooth.com/wp-content/uploads/Files/Specification/HTML/Core-62/out/en/host-controller-interface/usb-transport-layer.html)

## 两个正式版的功能

### 有线 0.44.75

- **统一麦克风处理。** 电话、Siri 和应用语音会话在相应采集模式下共享麦克风处理逻辑。支持 ALSA 直采的车机使用回声消除和降噪，减少应用内扬声器声音回灌。
- **改善双向语音的起播和连续性。** 已实际协商麦克风输入的兼容 PCM 语音流按语音播放处理，使用相应的起播缓冲和短时丢包恢复。导航提示继续使用其原有音频策略。保留通话回铃、挂断后媒体恢复和相对媒体音量的通话补偿。
- **兼容原车界面与导航音质。** 原车空调等界面受全屏投屏影响时，可打开「原车弹窗 → 保留系统栏」。匹配的 ATC8317 车机可使用「导航音质」对照。
- **显示和按键。** 投屏分辨率随可用的车机屏幕参数自动适配。默认请求 **60 FPS**，支持 15、20、25、30、40、50、60 FPS。画面支持 H.264 硬解适配、卡顿后的关键帧恢复和双指触控转发。显示首帧后接管可用的方向盘媒体键，退出时交还系统。

### 无线 0.1.148

- **多台 iPhone 自动选择。** 多台已配对手机同时在场时优先尝试上次成功投屏的手机。它不在场或连接失败时，自动尝试其他已配对手机。日常切换无需在车机上选择手机。
- **修复第 10 步卡住。** 当两台手机的历史 AirPlay 身份记录重叠时，核对当前蓝牙连接、投屏邀请确认、AirPlay 验签与传输身份。首次出画后为当前手机保存自己的绑定，保留其他手机的配对记录。本次已有用户反馈多手机切换恢复正常。
- **无线连接与双向语音。** 外置 USB 蓝牙负责配对和发起 CarPlay，画面、声音及触控通过车机 Wi-Fi。车载音频保留通话补偿、ALSA 直采回声消除和双向语音缓冲。支持的车型可同步大灯日夜状态及可读取的定位辅助数据。
- **显示和按键。** 支持按屏幕参数适配投屏分辨率、H.264 硬解适配、双指触控和方向盘媒体键。默认请求 **20 FPS**，可选 15、20、30、40、50、60 FPS。

### 画面与声音设置

- 投屏界面按返回键进入控制面板。可使用「画面帧率」选择下次连接的请求帧率，或运行自动对比。测试分别统计 iPhone 来帧、车机解码后提交屏幕的帧数和长间隔。实际显示效果取决于手机、车机解码器和网络。
- 「通话音量补偿」以系统媒体音量为基准，范围 **−12 至 +12 dB**，默认为 0 dB。对应用可取得的播放参考信号进行回声消除。支持独立导航流的车机可分开调节导航和媒体音量。

## 实测车型与兼容性

下表按维护者确认的实测情况和车机报告整理。「有线」指 USB 数据线直连 iPhone，「无线」指 USB 蓝牙适配器配合车机 Wi-Fi。不同车机固件的结果分开记录。

| 车型或车机 | 车机系统与固件 | 实测连接方式 | iPhone / iOS | 说明 |
| --- | --- | --- | --- | --- |
| **2018 款比亚迪宋 DM（SAH）** · Freescale MX9A0 | Android 4.2.2 / API 17，`V4.2.2.30.170830`，1024 × 600 | **有线、无线** | **iPhone 15 Pro Max / iOS 26.2.1** | 维护者实测车辆。无线用过绿联 CM390 和 CM591。 |
| **比亚迪宋 DM（SAH）** · Freescale MX9 | Android 4.2.2 / API 17，`V4.2.2.30.180428`，1024 × 600 | **有线、无线** | 报告未记录 | 车型系列由原厂车机属性识别。无线记录使用 CM591，已收到多手机切换正常的用户反馈。 |
| **2026 款长安 Lumin（糯玉米）** · ATC8317，`at8317_1753788561` | Android 4.2.2 / API 17，1920 × 720 | **有线** | 报告未记录 | 用户反馈目前有线使用正常。 |
| **雪佛兰科帕奇** · 用户反馈 | Android 4.2.2 / API 17 | **有线** | 反馈未记录 | 用户反馈提供的车型，年款待补。 |

iOS 版本按实测手机的记录填写。标为「未记录」的资料可在收到对应测试配置后补齐。同款车型如果换过车机，适配情况还取决于车机平台、固件、声卡和 Wi-Fi 能力。

**待复核的有线报告。** GM C140A（`m805_893x`，Android 4.2.2 / API 17，1024 × 600）曾用 0.44.63 提交首次连接时异常重启的报告。报告中未记录首帧或完整退出原因，整车型号和当前版本的运行情况仍待确认。

正式版回归测试分别为有线 **573 项**、无线 **227 项**，两者均通过 Android API 17 签名校验。

<img src="docs/images/tested-byd-song-dm-2018.png" width="520" alt="实测车辆，白色 2018 款比亚迪宋 DM">

我此前把实测车辆误写为 2017 款，实际为 **2018 款**。此前说明可能误导读者，在此致歉。

## 适配交流与问题反馈

停车后复现问题，在有线版点「问题反馈」，在无线版点「提交日志」。用户填写现象即可，程序会附带能读取的车机、固件、ALSA、按键和连接证据。经用户确认后，报告发送至维护者的私人服务器。可按需选择附带车机上可读取的原厂 CarLife 安装包，无线诊断还可选择短时测试录音。 [反馈与隐私说明](docs/COMPATIBILITY_TESTING.md)

## 对应源码与构建

- [有线 0.44.75 源码](https://github.com/hange3514/DiPlay-API17/tree/v0.44.75/legacy) · [有线构建](https://github.com/hange3514/DiPlay-API17/blob/v0.44.75/docs/BUILD.md)
- [无线 0.1.148 源码](https://github.com/hange3514/DiPlay-API17/tree/wireless-v0.1.148/legacy-wireless) · [无线构建](https://github.com/hange3514/DiPlay-API17/blob/wireless-v0.1.148/legacy-wireless/BUILD.md) · [无线第三方组件](https://github.com/hange3514/DiPlay-API17/blob/wireless-v0.1.148/legacy-wireless/THIRD_PARTY_NOTICES.md)

构建者在本机提供 Android 工具链、签名和有权使用的附件身份材料。公开源码排除私人服务器令牌、签名密钥和离线身份文件。公开 APK 沿用上游实验性附件材料。 [附件身份来源](docs/AUTH_PROVENANCE.md)
