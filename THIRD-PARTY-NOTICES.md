# THIRD-PARTY NOTICES — 第三方开源与闭源组件声明

本文件列出 **UniLink Studio** 源码仓库与发行包中包含或引用的全部第三方组件及其各自许可条款。

> **核心说明**：
> - 本项目 `mac-client/` 与 `android-icon-helper/` 自有代码以 **[Apache License 2.0](LICENSE)** 开源授权；
> - 本项目 `phone-audio-hap/` 子目录衍生自 `jmScrcpy Audio Capture`，单独遵循 **[Business Source License 1.1（非商用）](phone-audio-hap/LICENSE)**；
> - 下述第三方组件的许可条款独立于本项目主许可，以其各自上游许可为准。

---

## 一、核心上游与开源项目致谢

| 项目 | 版权 / 维护者 | 许可证 | 在本项目中的用途 |
|------|---------------|--------|------------------|
| **[hnscrcpy](https://github.com/taxiao213/hnscrcpy)** | Copyright 2026 taxiao | Apache-2.0 | 桌面客户端基础框架、鸿蒙 NEXT 投屏流解码与输入转发核心 |
| **[scrcpy (v3.1)](https://github.com/Genymobile/scrcpy)** | Copyright 2018 Genymobile / Romain Vimont | Apache-2.0 | Android 无线投屏、音频转发、剪贴板同步与独立虚拟屏应用多开服务端 (`scrcpy-server-v3.1`) |
| **[Android Platform-Tools (adb)](https://developer.android.com/tools/releases/platform-tools)** | Google LLC / AOSP | Apache-2.0 | Android 无线配对、mDNS 发现、投屏隧道、文件传输与调试执行 |
| **[jmScrcpy Audio Capture](https://github.com/obeiipcom/jmScrcpy)** | Copyright 2026 jmScrcpy Project | **BSL-1.1（仅限个人/学习/研究非商业使用）** | `phone-audio-hap/` 鸿蒙手机端系统内录音频采集组件原始代码基础 |
| **[gjgjxweb](https://github.com/CzJam/gjgjxweb)** | CzJam | 社区致谢 | 玩机实验室 2.0（Geek Lab）模块布局与常用 ADB 调试功能设计参考 |

---

## 二、鸿蒙手机伴侣模块许可说明（BSL-1.1 非商用）

`phone-audio-hap/` 目录包含基于 **建木手机投屏项目（jmScrcpy Project）** 音频采集组件的衍生修改（新增动态包名读取、实时媒体音量查询/调节与无线文件传输桥接），受 **[Business Source License 1.1](phone-audio-hap/LICENSE)** 约束：

- **允许**：个人非商业使用、研究/学习/教学用途、组织内部非商业测试与评估；
- **禁止**：未经上游权利人书面许可，不得将其用于任何形式的商业产品集成、收费分发或商业服务；
- 商业授权请联系上游权利人（见 `phone-audio-hap/LICENSE`）。

---

## 三、华为闭源组件声明（不属于 Apache-2.0 授权范围）

以下组件版权归 **华为技术有限公司（Huawei Technologies Co., Ltd.）** 所有，并未获得华为官方的再分发授权：

| 组件 | 来源 |
|------|------|
| `mac-client/src/main/resources/lib/hosScrcpy-1.0.20-beta.jar`（含设备侧原生库） | 华为 DevEco Testing (Hypium) 插件组件 |
| `mac-client/src/main/resources/hdc/`（linux-64 / mac-arm64 / mac-x64 / windows-x64 四平台 `hdc` 及 `libusb`） | HarmonyOS Device Connector |

特此声明：
1. 上述组件的著作权与一切权利归华为技术有限公司所有；
2. 它们**不在**本项目 Apache-2.0 授权范围内，本项目的开源许可不构成对它们的任何授权；
3. 本项目仅供**个人学习与技术研究**使用，**严禁用于任何商业用途**；
4. 若权利人认为本仓库的分发方式侵犯其合法权益，请通过本仓库 GitHub Issue 联系维护者，我们将在核实后立即移除相关组件。

`hosScrcpy-1.0.20-beta.jar` 内嵌的第三方开源库均按各自上游许可授权：
- gRPC / Netty / Guava / Gson / fastjson / perfmark / error-prone / JSR-305：Apache-2.0
- Protocol Buffers：BSD-3-Clause
- Checker Framework：MIT

---

## 四、FFmpeg（LGPL-3.0）

发行包通过 Bytedeco 引入 **FFmpeg 7.1** 动态共享库（`--enable-shared --enable-version3`，未启用 GPL 组件），以 **GNU Lesser General Public License v3.0（LGPL-3.0）** 授权：

- 上游构建源码：https://github.com/bytedeco/javacpp-presets （tag `ffmpeg-7.1-1.5.11`，上游 https://ffmpeg.org）
- 本项目以动态链接方式使用 FFmpeg；用户可在 LGPL-3.0 条款下自行替换对应动态库
- LGPL-3.0 完整文本：https://www.gnu.org/licenses/lgpl-3.0.html

---

## 五、Maven 运行时与构建依赖

| 组件 | 版本 | 许可证 |
|------|------|--------|
| [OpenJFX / JavaFX](https://openjfx.io/)（base / graphics / controls） | 21.0.4 | GPLv2 + Classpath Exception |
| [JavaCPP](https://github.com/bytedeco/javacpp) | 1.5.11 | Apache-2.0 |
| [SLF4J API](https://www.slf4j.org/) | 2.0.13 | MIT |
| [Logback](https://logback.qos.ch/)（classic / core） | 1.5.6 | EPL-1.0 或 LGPL-2.1 |
| [JUnit Jupiter](https://junit.org/junit5/)（仅测试） | 5.10.2 | EPL-2.0 |
| [AssertJ](https://assertj.github.io/doc/)（仅测试） | 3.25.3 | Apache-2.0 |
| [Android R8 / D8](https://r8.googlesource.com/r8)（仅构建 `unilink-icon-helper.jar`） | — | BSD-3-Clause |
