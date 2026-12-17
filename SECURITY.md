# 安全与隐私

## 密钥与签名

- 公开发布的 APK **可以**捆绑实验性 accessory 身份；持有 APK 即可提取。本地重新编译或清理 Git 历史**无法**收回已分发密钥。
- Git 树与源码归档**不得**包含：签名密钥库、密码、`offline-mfi/*`、`DIPLAY_AUTH_ASSETS_DIR` / `.private/` 内容。CI 会拒绝凭据容器。
- APK 签名密钥与 accessory 身份分离，只放在 GitHub Actions Secrets 或本机 `.private/`。构建步骤见 [docs/BUILD.md](docs/BUILD.md)。
- 某一版 iOS 接受实验身份 ≠ Apple 认证。

## 隐私与诊断

- **无账号、无远程认证、无自动上传。** 车机与 iPhone 经 Wi‑Fi Direct、车机热点（SoftAP）、同一局域网，或有线 USB 直连。
- 偏好与配对材料在应用私有存储；不进 Android 备份；卸载即清除。导出到下载目录的文件需自行删除。
- 诊断报告仅在你主动导出时生成；公开发布前请审阅，**勿**含热点密码或配对记录。
- USB Lockdown 使用配对记录里的设备公钥校验对端。首次配对时请在 iPhone 上核对信任提示。
- 应用将最近一次崩溃记录脱敏后写入私有目录。升级不会删除旧版留在外部存储根目录和下载目录的 `diplay-crash.log`、`diplay-boot.log` 或应用外部目录中的 `logs/diplay_crash.log`。如无需排查，请自行删除旧日志。
- 扫码下载通过局域网 HTTP 传输，仅在可信网络中使用。链接最多有效三分钟，成功下载一次或关闭弹窗后失效。请勿公开二维码或链接。
- 敏感漏洞请优先使用 GitHub 私密漏洞报告（若仓库已开启）。

## English (short)

Do not commit keystores, passwords, or offline-MFi assets. Public APKs may embed an extractable experimental accessory identity. There is no account or telemetry. The phone links over Wi‑Fi Direct, the car hotspot, the same LAN, or a USB cable. Review diagnostics before posting. Build notes: `docs/BUILD.md`.
