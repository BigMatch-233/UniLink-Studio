<div align="center">

# UniLink Studio

**跨平台无线投屏 · 多端互联 · 玩机实验室 · 零安装 AI 手机助手**

支持 **macOS（Apple Silicon / Intel）** 与 **Windows x64** 桌面端  
原生兼容 **Android（无线 ADB / scrcpy v3.1）** 与 **HarmonyOS NEXT（无线 HDC）**

[![Build Windows x64](https://github.com/BigMatch-233/UniLink-Studio/actions/workflows/build-windows.yml/badge.svg)](https://github.com/BigMatch-233/UniLink-Studio/actions/workflows/build-windows.yml)
[![License: Apache-2.0](https://img.shields.io/badge/License-Apache_2.0-blue.svg)](LICENSE)
[![Java 21](https://img.shields.io/badge/Java-21-orange.svg)](https://adoptium.net/)
[![JavaFX 21](https://img.shields.io/badge/UI-JavaFX_21-5B6CF9.svg)](https://openjfx.io/)

</div>

---

## ✨ 核心特性

| 模块 | 功能亮点 |
|------|----------|
| **无线设备中心** | 局域网 mDNS 自动发现、Android 无线调试**二维码配对 + 6 位配对码双支持**、局域网动态端口扫描、离开后自动断线重连（有线 USB 作为备用通道） |
| **高清投屏 & 独立虚拟屏多开** | 60 FPS 低延迟 H.264 投屏与键鼠控制；支持 **Android 10+ 独立虚拟屏应用多开**（同时在电脑打开微信、美团、B 站等独立窗口，与手机主屏互不干扰） |
| **仅听声迷你窗 & 系统音频接管** | 一键只流转声音不传画面；实时显示手机真实音量 + 一键彻底静音；macOS 原生接管媒体键（`Fn+F7/F8/F9` / 控制中心播放暂停切歌）；关闭主界面自动隐藏后台常驻托盘 |
| **无线相册与文件互传** | Android 相册缩略图墙（免安装 App，微型 DEX 助手按需提取）、全目录读写与拖拽互传；鸿蒙端配套 `UniLink 伴侣` 实现图库/文件双向传输 |
| **通知与剪贴板互联** | 跨端实时通知同步（支持 macOS 原生通知 & Windows 系统托盘通知）、**短信验证码智能提取自动复制**、电脑与手机双向剪贴板同步 |
| **实时硬件性能监控** | 零安装读取每颗物理 CPU 核心频率/负载、GPU 占用与显存、电池快充功率、核心温度与帧率曲线，支持多档与自定义刷新率 |
| **玩机实验室 2.0（Geek Lab）** | 8 大分区极客工作台（概览 / 应用 / 显示 / 界面 / 电池 / 调校 / 脚本 / 终端）：Split APK 安装、GMS 管理、DPI/分辨率调校、双栏沉浸模式、电池诊断与 CSV 导出、自定义脚本库与双平台终端 |
| **零安装 AI 手机助手 & MCP 网关** | 独立悬浮双栏 Copilot（左侧极简对话 + 折叠思考链 + 实时 Token 统计；右侧 60 FPS 实时手机画面 + 扫光/点击光效）；采用 **Set-of-Mark `[1][2][3]` + 1080p 刻度标尺归一化坐标**精准操控；支持 20+ 主流大模型官方 API & 订阅模板；内置本地 **Streamable HTTP MCP Server** (`127.0.0.1:18765/mcp`) 可直接接入 Hermes 等外部智能体 |

---

## 📦 快速开始

### 方式一：直接下载绿色成品包（推荐）
前往本仓库右侧 **[Releases](https://github.com/BigMatch-233/UniLink-Studio/releases)** 下载对应平台压缩包：

- **Windows 10 / 11 (x64)**：下载 `UniLink-Windows-x64.zip` → 解压 → 双击 `UniLink/UniLink.exe` 即可运行。
  - **零环境依赖**：已内置独立 JDK 21 运行时、JavaFX 21、FFmpeg 7.1、官方 Windows `adb.exe` 及 `hdc.exe`。
  - 首次启动如遇 SmartScreen 提示，点击「更多信息 → 仍要运行」；防火墙提示请允许专用网络访问。

### 方式二：从源码本地构建

#### 环境要求
- **JDK 21+**（推荐 Eclipse Temurin 21）
- **Maven 3.9+**

#### 1. 运行单元测试
```bash
cd mac-client
mvn test
```

#### 2. 打包桌面客户端
- **macOS (Apple Silicon / Intel)**：
  ```bash
  cd mac-client
  mvn package -DskipTests
  # 复制运行时依赖并用 jpackage 打包原生 .app
  mvn dependency:copy-dependencies -DincludeScope=runtime -DoutputDirectory=target/libs
  cp target/hnscrcpy-1.0.3.jar target/libs/
  jpackage --type app-image --name UniLink --app-version 2.0.0 \
    --input target/libs --main-jar hnscrcpy-1.0.3.jar \
    --main-class com.hnscrcpy.Launcher \
    --java-options "-Xmx1G" --java-options "-Djava.awt.headless=true" \
    --icon design/icon/hnscrcpy.icns --dest target/dist
  ```
- **Windows x64**：
  项目已配置全自动 GitHub Actions 流水线（见 [.github/workflows/build-windows.yml](.github/workflows/build-windows.yml)），推送代码到 `main` 或在 Actions 页面手动点击 `Run workflow` 即可自动下载官方 `adb.exe` 并构建 `UniLink-Windows-x64.zip`。

### 3. 鸿蒙手机声音同步与文件传输伴侣（可选）
由于 HarmonyOS NEXT 零售真机强制校验开发者签名，若需开启鸿蒙端「电脑听声音 + 手机静音」与无线文件传输，可使用免费华为账号在 [DevEco Studio](https://developer.huawei.com/consumer/cn/deveco-studio/) 中对 `phone-audio-hap/` 完成个人签名安装：

1. 使用 DevEco Studio 打开仓库内的 `phone-audio-hap/` 目录。
2. 如包名冲突，修改 `AppScope/app.json5` 中的 `"bundleName"` 为个人唯一包名。
3. 在 **File → Project Structure → Signing Configs** 勾选 **Automatically generate signature** 登录个人华为账号。
4. 点击运行安装到手机（或将编译出的 `.hap` 直接拖入 UniLink 投屏窗口完成安装）。

---

## 🗂️ 仓库目录结构

```text
UniLink-Studio/
├── mac-client/                 # 跨平台 Java 21 / JavaFX 21 桌面端核心源码（macOS & Windows）
│   ├── src/main/java/          # 投屏、ADB/HDC、虚拟屏多开、音频、文件、监控、玩机实验室、AI 助手与 MCP
│   ├── src/main/native/macos/  # macOS 原生 Objective-C 媒体中心 / Dock / 状态栏桥接
│   └── src/test/java/          # 188+ 跨平台自动化单元测试
├── android-icon-helper/        # Android 免安装微型 DEX 助手源码（图标、相册缩略图、剪贴板中文粘贴）
├── phone-audio-hap/            # 鸿蒙手机端伴侣 App（系统内录音频流 + 无线文件桥，BSL-1.1 单独授权）
├── .github/workflows/          # GitHub Actions Windows x64 自动测试与打包流水线
├── LICENSE                     # Apache License 2.0 主许可证
├── NOTICE                      # 上游项目版权与归属声明
└── THIRD-PARTY-NOTICES.md      # 第三方开源/闭源组件完整许可清单
```

---

## 🙏 开源致谢（Acknowledgements）

**UniLink Studio** 站在众多优秀开源项目的肩膀上构建，在此向所有上游作者与开源社区致以诚挚感谢：

- **[taxiao213/hnscrcpy](https://github.com/taxiao213/hnscrcpy)**（Apache-2.0）— 本项目桌面端基于 `hnscrcpy` 的鸿蒙投屏、H.264 解码与输入转发核心深度演进而来。
- **[Genymobile/scrcpy](https://github.com/Genymobile/scrcpy)**（Apache-2.0）— 感谢 Romain Vimont 与 Genymobile 团队打造的 `scrcpy-server v3.1`，为本项目提供强大的 Android 无线投屏、音频转发与独立虚拟屏应用多开能力。
- **[obeiipcom/jmScrcpy](https://github.com/obeiipcom/jmScrcpy)**（BSL-1.1 非商用）— 感谢建木手机投屏项目开源的鸿蒙系统内录音频采集组件，`phone-audio-hap/` 基于其源码演进并继续严格遵守其 BSL-1.1 非商用许可。
- **[CzJam/gjgjxweb](https://github.com/CzJam/gjgjxweb)** — 玩机实验室 2.0（Geek Lab）的功能模块组织与交互设计灵感参考。
- **[Android SDK Platform-Tools](https://developer.android.com/tools/releases/platform-tools)**（Apache-2.0）、**[Bytedeco JavaCPP & FFmpeg 7.1](https://github.com/bytedeco/javacpp-presets)**（LGPL-3.0）、**[OpenJFX](https://openjfx.io/)**（GPLv2+CE）、**[SLF4J](https://www.slf4j.org/)**（MIT）与 **[Logback](https://logback.qos.ch/)**（EPL-1.0）。
- **[Model Context Protocol (MCP)](https://modelcontextprotocol.io/)** 与 **Hermes Agent** 社区 — 本地 MCP 网关与零安装手机智能体交互范式灵感来源。

---

## ⚖️ 开源协议与免责声明

1. **主代码许可**：本项目 `mac-client/` 与 `android-icon-helper/` 自有代码采用 **[Apache License 2.0](LICENSE)** 开源授权。
2. **鸿蒙伴侣子目录许可**：`phone-audio-hap/` 衍生自 `jmScrcpy Audio Capture`，单独受 **[Business Source License 1.1](phone-audio-hap/LICENSE)** 约束（**允许个人非商业使用、学习研究与教学，禁止未经授权的商业用途**）。
3. **第三方与闭源组件**：本仓库与发行包中涉及的第三方库（FFmpeg LGPL-3.0、OpenJFX 等）以及华为 `hosScrcpy` / `hdc` 组件均不受本项目 Apache-2.0 覆盖，详见 **[NOTICE](NOTICE)** 与 **[THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md)**。
4. **学习研究声明**：本项目仅供个人学习、技术研究与日常效率体验使用，**禁止用于任何商业用途或违反目标设备/应用服务条款的自动化滥用行为**。如有版权或合规问题，请提交 Issue，我们将第一时间核实处理。
