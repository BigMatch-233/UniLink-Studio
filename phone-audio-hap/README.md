# UniLink Companion — 鸿蒙手机端伴侣组件

**UniLink Studio** 配套的 HarmonyOS NEXT / 6.0 手机端轻量伴侣应用（100% 原创自研，遵循项目根目录 [Apache License 2.0](../LICENSE)）。

## 核心功能
1. **系统内录音频流转（ULKA v1 协议）**：基于官方 HarmonyOS NDK `OH_AVScreenCapture` 采集 48kHz Stereo PCM 系统内录音频，经 `hdc rport` 反向隧道（默认端口 `19960`）低延迟推送至 Mac / Windows 端播放，并在授权后自动将手机本地外放静音，关闭同步后自动恢复原音量。
2. **双向无线文件互传**：内置 `FileBridge`，支持从系统相册/文件管理多选或通过系统「分享 → UniLink 伴侣」直传电脑，同时接收电脑推送的文件到本地收件箱。

## 本地签名与安装
由于 HarmonyOS NEXT 零售真机要求开发者签名：
1. 使用华为官方免费的 [DevEco Studio](https://developer.huawei.com/consumer/cn/deveco-studio/) 打开本目录（`phone-audio-hap/`）。
2. 如包名冲突，修改 `AppScope/app.json5` 中的 `bundleName`（如 `com.yourname.unilink.companion`）。
3. 在 **File → Project Structure → Signing Configs** 勾选 **Automatically generate signature** 登录免费华为账号完成签名。
4. 点击顶部运行按钮直接安装到手机（或将编译出的签名 `.hap` 拖入 UniLink 桌面端投屏窗口）。
