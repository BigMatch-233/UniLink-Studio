# 参与贡献（Contributing to UniLink Studio）

欢迎提交 Issue、功能建议或 Pull Request！

## 提交 Issue
请在反馈问题时尽量附带：
- 电脑系统与架构（如 `macOS 15 arm64` / `Windows 11 x64`）
- 手机型号与系统版本（如 `Android 15 HyperOS` / `HarmonyOS NEXT 6.x`）
- 连接方式（无线 ADB / 无线 HDC / 有线 USB）
- 复现步骤与 UniLink 诊断日志（可在软件左下角点击「诊断包」导出，**上传前请自行检查并脱敏个人隐私信息**）

## 本地开发与测试

### 环境要求
- JDK 21+（推荐 Eclipse Temurin 21）
- Apache Maven 3.9+

### 运行测试
```bash
cd mac-client
mvn test
```

Windows 平台打包测试：
```powershell
cd mac-client
mvn -Pwindows-x64 test
```

## 开源合规要求
- 请勿在 PR 中提交任何个人 API Key、Token、设备序列号、签名证书（`.p12`/`.jks`/`.p7b`）或大体积本地构建缓存。
- 引入第三方开源代码或二进制时，请同步在根目录 `NOTICE` 与 `THIRD-PARTY-NOTICES.md` 中如实声明许可证与来源。
- 提交给 `mac-client/` 与 `android-icon-helper/` 的代码默认遵循项目根目录的 [Apache License 2.0](LICENSE)。
