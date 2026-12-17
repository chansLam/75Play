# 75Play

**把 iPhone 的 CarPlay，投到长安 CS75 Plus 2020 车机。**

面向原厂车机（`OS_S311-WT` · Android 4.4.2 / API 19 · `armeabi-v7a`）的开源 CarPlay 接收端。默认无线：Wi‑Fi Direct、车机热点（SoftAP）、局域网（Existing Wi‑Fi），另支持有线 USB。内置 MFi 认证材料，无需越狱、转接盒或账号。

> 独立实现，**非** Apple 认证，与 Apple / 长安无隶属关系。请在安全停车后操作。
>
> 基于 [DiPlay-Legacy-Android](https://github.com/programmerguohuajing/DiPlay-Legacy-Android) 修改优化。当前版本为 **v2.0.6 正式版**。

本次更新改进了从主页返回 CarPlay 时的画面恢复，减少了静止画面恢复更新时的误判，并优化了 USB 数据传输和日志写入。详见[更新日志](CHANGELOG.md#206)。

[下载 APK](https://github.com/chansLam/75Play/releases) · [项目主页](https://chansLam.github.io/75Play/) · [English](README.en.md)

---

## 亮点

- **三种无线** — Wi‑Fi Direct 默认且只用 IPv4；车机热点与局域网仍可选。直连失败先自动重置一次
- **有线 USB** — 数据线接到车机数据口后点连接。若 USB 上已有 iPhone，会自动改走有线，不依赖车机 TUN
- **壳层壁纸** — 支持默认背景、本地自选、每日必应/Wallhaven 自动下载与多源在线搜索（支持全屏预览与上下滑动切图）
- **方向盘按键** — 语音唤醒 Siri，上一曲 / 下一曲，接听 / 挂断。音量短按调节车机音量，长按缩放地图；SRC 切换地图视角。设置里可打开通用方控（默认关闭）并学习按键码
- **全屏画面** — 固定全屏，SurfaceView，H.264。帧率 15 / 30 / 45 / 60，默认 30。中、小尺寸可在 iPhone 上看到智能缩放
- **仪表与温度** — CarPlay 导航转向发到原厂仪表。车机有仪表副屏时，导航开始后在中控多指左滑（默认三指，与回主页的手势相同），地图画到仪表上并保持到这次连接结束。只有中控屏时仍只发转向。顶部温度栏显示室外、车内和设定温度，可在显示设置里关闭
- **设置在壳层** — 显示与音频、关于都是三列，不在投屏画面里改
- **多语言** — 简 / 繁中文、英文、阿拉伯语、西班牙语、俄语、乌克兰语
- **安卓终端**（实验性）

## 实机截图

下面四张来自较早实机。2.0.3 起设置和关于是三列；2.0.4 起有顶部温度栏；2.0.5 采用了半透明玻璃质感并收紧了应用列表。图中版面与现在不同：

<div align="center">
  <img src="site/assets/screenshots/carplay-home.png" width="280" alt="已连接 CarPlay 主页"/>
  <img src="site/assets/screenshots/home.png" width="280" alt="连接中心主页"/>
  <img src="site/assets/screenshots/settings-display.png" width="280" alt="设置·显示/音频"/>
  <img src="site/assets/screenshots/about.png" width="280" alt="关于"/>
</div>

## 快速安装

1. 若装过**其他签名**的 75Play，先卸载。
2. 从 [Releases](https://github.com/chansLam/75Play/releases) 下载 APK，**安装到车机**（不是 iPhone）。
3. 打开 75Play，iPhone 保持蓝牙开启；在主页选连接方式：
   - **Wi‑Fi Direct** / **车机热点**：切换后会自动开 Wi‑Fi 或配置热点，再点 **连接 CarPlay**
   - **局域网**：选网并输入密码，连上 Wi‑Fi 后会**自动**连 CarPlay
   - **有线 USB**：用数据线接到车机数据口，再点 **连接 CarPlay**，并允许 USB 权限
4. 在 iPhone 上允许 CarPlay。

完整步骤与连接方式说明：[docs/INSTALL.md](docs/INSTALL.md)

## 文档

| 文档 | 说明 |
| --- | --- |
| [安装与使用](docs/INSTALL.md) | 目标机型、安装、连接、设置 |
| [构建与发布](docs/BUILD.md) | 环境、签名、Actions、应用内更新 |
| [安全与隐私](SECURITY.md) | 密钥、诊断、隐私约定 |
| [贡献指南](CONTRIBUTING.md) | Issue / PR 与本地检查 |
| [第三方致谢](docs/THIRD_PARTY_NOTICES.md) | 上游 tip 与许可摘要 |
| [版本说明](CHANGELOG.md) | 发布记录 |

## 范围

| 支持 | 不支持 |
| --- | --- |
| CS75 Plus **2020** · `OS_S311-WT` | 其他车机 / 年款 |
| 无线（Wi‑Fi Direct、车机热点 SoftAP、局域网）与有线 USB | 内核 TUN、BYD HUD |
| `armeabi-v7a` | x86 / arm64 车机包 |

## 反馈

在 [Issues](https://github.com/chansLam/75Play/issues) 开单，并附上：

1. 「关于 → 诊断报告 → 导出」得到的报告（`.txt`）
2. 车机固件、iPhone / iOS 版本
3. 复现步骤

**不要**附热点密码或配对材料。见 [SECURITY.md](SECURITY.md)。

## 协议与商标

- 源码：**GPL-3.0**（见 [`LICENSE`](LICENSE)）
- CarPlay 归 Apple Inc. 所有；使用本软件不代表 Apple 认证
