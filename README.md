# HarmonyRemote — macOS 鸿蒙 6.0 局域网远控与系统传声套件

针对 **macOS (Apple Silicon / Intel) + HarmonyOS 6.0+（原生鸿蒙）** 打造的免费开源局域网远控与声音同步方案，实现 **60FPS 低延迟键鼠远控 + 电脑实时听手机声音 + 手机外放自动静音**。

## 目录结构

- `mac-client/`：**PC/Mac 桌面客户端源码与独立应用包**（基于 Apache-2.0 开源项目 `taxiao213/hnscrcpy` 深度集成音频同步服务 `AudioSyncService`、`.hap` 包名自动解析安装器与局域网动态端口扫描器 `LanScanner`）。
  - 打包产物：`mac-client/target/dist/HarmonyRemote.app`（内置完整 JRE、FFmpeg 与 `hdc`，双击即用，无需外部安装任何环境）。
- `phone-audio-hap/`：**鸿蒙手机端系统内录推流配套组件**（基于 `obeiipcom/jmScrcpy` 个人免费授权源码整理，已优化动态包名读取，支持任意自定义开发者包名签名安装）。
- `vendor/`：原始上游参考仓库。

---

## 快速使用指南

### 1. 启动 Mac 客户端（已打包完成）

直接打开打包好的应用：
```bash
open /Users/bg/.gemini/antigravity/scratch/harmony-remote/mac-client/target/dist/HarmonyRemote.app
```

### 2. 局域网无线连接鸿蒙 6.0 手机

1. 手机与 Mac 连接同一个 Wi-Fi。
2. 手机进入 **设置 → 系统 → 开发者选项**，打开 **「无线调试」**。
3. 在 `HarmonyRemote` 主界面的「无线」输入框中：
   - 直接输入手机显示的 `IP:端口` 点 **「连接」**；
   - **或者只填手机局域网 IP（如 `192.168.1.50`）点「扫端口」**，客户端会自动扫描动态无线调试端口并完成握手连接。
4. 双击列表中的设备即可弹出高清远控窗口（左键点滑、滚轮上下翻页、`⌘⌫` 返回、`⇧⌘H` 桌面、`⌘I` 中文输入、`⌘V` 粘贴剪贴板）。

### 3. 开启「电脑听声音 + 手机自动静音」（首次签名安装手机配套组件）

由于鸿蒙 6.0 零售真机强制校验应用开发者签名，首次使用声音同步需用你自己的免费华为账号对 `phone-audio-hap/` 签名一次：

1. 安装打开华为官方免费的 **[DevEco Studio](https://developer.huawei.com/consumer/cn/deveco-studio/)**，打开目录：
   `/Users/bg/.gemini/antigravity/scratch/harmony-remote/phone-audio-hap`
2. 若提示包名已被占用，将 `AppScope/app.json5` 中的 `"bundleName"` 改为任意唯一名称（例如 `"com.yourname.audiocapture"`）。
3. 打开菜单 **File → Project Structure → Signing Configs**，勾选 **Automatically generate signature** 并登录个人华为账号完成自动签名。
4. 直接在 DevEco Studio 点击顶部绿色运行按钮安装到手机（**或者**编译出已签名的 `.hap` 文件后，直接**拖进 `HarmonyRemote` 投屏窗口** / 点击右侧菜单「配置传声组件 (.hap)…」）。
5. 之后每次双击设备开启远控：
   - 客户端会自动建立 `hdc rport` 音频隧道并拉起手机内录服务；
   - 在电脑投屏画面上用鼠标点一下手机弹出的 **「允许」**；
   - **手机外放会自动将媒体音量置 0 静音，同时所有系统内部声音以 48kHz PCM 无损流实时从 Mac 播放！**
   - 按 `⌘M` 或点击右侧悬浮栏耳机图标可随时开关声音同步；关闭投屏窗口时会自动恢复手机原本的媒体音量并清理后台卡片。
