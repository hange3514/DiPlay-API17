# DiPlay 0.44.82 速派有线兼容性测试版

这是供车主复查和修改的测试源码。适配对象为斯柯达速派老款安卓车机，Haoke AC822X / AC8317，Android 4.2.2（API 17），ARMv7，屏幕 1024 × 600。应用版本为 `0.44.82-ac822x-wired-compat-test`，版本码为 `217`。

## 实车反馈

车主反馈这台车机有时能出画，有时连接失败。已分析的一次失败记录中，手机系统为 iOS 14.5，手机型号未记录。USB 授权和 Lockdown TLS 均成功，iPhone 确认信任后仍拒绝切换完整的 CarPlay USB 模式，返回 `EPIPE`。当次设备只提供配置 1 到 5，两种顺序下请求启动 `com.apple.carkit.service` 均返回 `InvalidService`。这份记录提供了失败路径的证据。成功场次的手机系统和 USB 配置仍待核对。

## 可以从这里开始排查

- [WiredService.kt](../legacy/src/local/headunit/diplay/WiredService.kt) 负责选择配置、管理 USB 连接，以及在信任成功后复核模式切换。
- [IphoneUsbHost.kt](../legacy/src/com/shilapi/xcertplay/transport/IphoneUsbHost.kt) 和 [usb.c](../legacy/native/usb.c) 处理手机重枚举、读取描述符和 USB 模式请求。
- [LockdownCarKitClient.kt](../legacy/src/com/shilapi/xcertplay/transport/LockdownCarKitClient.kt) 和 [LockdownPlistChannel.kt](../legacy/src/com/shilapi/xcertplay/transport/LockdownPlistChannel.kt) 负责安全会话、服务启动和回复解析。
- [UsbCapabilityEvidence.kt](../legacy/src/local/headunit/diplay/UsbCapabilityEvidence.kt) 记录每次尝试的 USB 拓扑、回复及连接结果。对照成功和失败场次时，优先比对 USB 配置、`StartService` 回复和是否出现首帧。

## 本地构建

使用 Windows、Python 3.11 或以上、JDK 21 和 Android 构建工具。按[有线构建说明](BUILD.md)配置工具链和本地签名，按[原生音频库说明](../legacy/native/call-echo/README.md)准备 ARMv7 回声消除库。在 `legacy/` 下运行 `python build.py`。如需在实车完成附件认证，请在本机准备有权使用的附件身份材料。

本次 GitHub 预发布提供源码。签名凭据、附件身份材料和用户诊断日志保留在各自的本地环境。
