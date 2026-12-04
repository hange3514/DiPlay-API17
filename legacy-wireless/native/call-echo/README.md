# 通话回声消除库

本目录提供 APK 中 `libdiplay_call_echo.so` 的 C、JNI 和定点 SpeexDSP 源码。MDF 源文件包含多路参考重置、宽采样率系数和采集信号频响恢复。SpeexDSP 版权和许可见 [COPYING](speexdsp/COPYING)。

在 Windows 安装 Android NDK r23c 后运行以下命令，生成 ARMv7/API 17 动态库。构建路径不同可能改变 ELF 内的源文件路径。

```powershell
python build-native.py --target arm --ndk C:/Android/android-ndk-r23c --output build
$env:DIPLAY_CALL_ECHO_NATIVE = (Resolve-Path build/libdiplay_call_echo.so).Path
```

如需通过 Windows 合成夹具检查双讲、尾音与多采样率，可运行 `python build-native.py --target host --zig C:/zig/zig.exe --expect-uncolored-capture --output build`。
