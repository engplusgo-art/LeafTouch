# LeafTouch — BOOX Leaf 5 / iPhone 13

**状态：开发工程快照，尚未完成整合，不能作为可安装成品 APK。**

目标设备：Android 13/14、ARM64 (`arm64-v8a`)。目标体验：单 APK 接收 iPhone AirPlay 镜像、全屏显示、透明触控层、蓝牙 HID 鼠标控制。

## 本次更新

- 新增 `AndroidHidMouse.kt`：第一版 Android Classic Bluetooth HID 鼠标注册与相对移动/点击/滚轮报告发送代码。
- 增加 HID 状态跟踪：HID 应用注册与 iPhone 主机连接分别记录。
- 新增 `docs/HID_IMPLEMENTATION.md`：权限、生命周期、实机验证要求。

## 尚未完成

- `MainActivity` 目前仍连接 `HidMousePort.NotConnected`，HID 类尚未接入界面。
- Android 12+ 蓝牙运行时权限流程、前台服务、配对/重连 UI 尚未完成。
- AirPlay 原生协议栈尚未接入；当前画面仍为占位内容。
- 未运行 Android 编译，也未在 Leaf 5 实机测试；因此没有可安装 APK。

## 开源基础与许可

- AirPlay 首选候选：<https://github.com/tomassasovsky/airplay-android-tv>，其 README 声明支持 ARM64 与 ARMv7，并以 UxPlay 提供 AirPlay 协议栈；UxPlay 为 GPL-3.0，需遵守其派生与分发要求。另一个 <https://github.com/gzhanlei/uxplay-android> 当前 README 主要面向 armeabi-v7a，不作为本工程唯一 ABI 基础。
- HID 参考：<https://github.com/HazenBabcock/android-bluetooth-mouse>，上游声明 MIT 许可。此快照中的 `AndroidHidMouse.kt` 是独立编写的初版实现，不是从 ADBTM 复制的源文件。
- 透明触控层参考：<https://github.com/iFeel-is-a-mouse/UVCPad>。

## 构建环境

- JDK 17
- Android SDK Platform 34、Build Tools 34.x
- Android Studio（推荐）
- NDK/CMake 后续集成 AirPlay native 层时需要

工程配置 `arm64-v8a`。压缩包目前不包含 Gradle Wrapper JAR；导入 Android Studio 后由 Gradle 同步依赖，或在配置好 Gradle 的开发机生成 wrapper。

## 第一阶段目标

AirPlay 全屏 + 透明触控 + HID 单指相对鼠标移动/点击、双指滚动、长按拖动。普通鼠标 HID 不等于原生多点触控，双指 pinch 不纳入第一阶段承诺。
