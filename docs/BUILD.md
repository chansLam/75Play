# 构建与发布

在仓库根目录执行。密钥与 offline-MFi **不要**提交进 Git（见 [SECURITY.md](../SECURITY.md)）。

## 模块

| 模块 | 用途 |
| --- | --- |
| `:mobile` | APK 壳（`com.shihab.diplay`） |
| `:common` | 设置 UI、CarPlay Host |
| `:shared` | 协议、SoftAP、媒体、JNI |

## 环境

- JDK 25
- Android SDK Platform 37
- NDK 25.2.9519653
- `ANDROID_HOME` / `ANDROID_SDK_ROOT`，或 gitignored 的 `local.properties`（`sdk.dir=`）

ABI 仅 `armeabi-v7a`（见各模块 `abiFilters` / `Application.mk`）。

libopus 与 lwIP 源码不入库。本地编原生库、CI 和发布都会先执行：

```sh
python3 scripts/prepare-libopus.py
python3 scripts/prepare-lwip.py
```

## 调试包

```sh
./gradlew :mobile:assembleDebug
```

产物位于 `mobile/build/outputs/apk/debug/mobile-debug.apk`。缺少 MFi 材料时无法独立完成认证。Debug 包含多个 DEX，目标车机曾在 `MultiDex.install` 阶段崩溃。车上安装请使用经过单 DEX 检查的签名独立发布包。

与 CI 一致的检查（见 `.github/workflows/android.yml`）：

```sh
./gradlew :shared:testDebugUnitTest :common:testDebugUnitTest \
  :mobile:lintDebug :mobile:assembleDebug
```

## API 19 与单 DEX 检查

生成 Debug APK 后，可在仓库根目录运行以下命令。脚本从本机 Android SDK Platform 37 的 `api-versions.xml` 读取接口版本。

```sh
python -m pip install androguard==4.1.4
python scripts/check_api19.py
```

检查其他 APK 时，把文件路径作为第一个参数传入。默认列出项目包名下的高版本直接引用，发现此类引用时返回非零退出码。加 `--show-dependencies` 可展开其他包的结果。扫描不覆盖反射、JNI、资源属性和代码可达性，不能替代车机实测。

发布前用 `apkanalyzer dex list <APK路径>` 查看最终签名包，应只列出 `classes.dex`。同时核对 `armeabi-v7a` 原生库，并在车机验证冷启动、无线和 USB 认证、返回投屏及仪表导航。

### 包体试验记录

在 2.0.6 开发期间，用同一份源码做了三次体积测量。以下 APK 均未签名，未包含离线 MFi 材料，大小按十进制 MB 计算。

| 构建方式 | APK 大小 | DEX 数量 |
| --- | ---: | ---: |
| 原 Release 配置 | 7.33 MB | 2 |
| 精简 BouncyCastle 保留规则、移除未使用的 Picnic 表并裁剪资源 | 4.27 MB | 2 |
| 在裁剪版基础上用 dexlib2 合并兼容库并重新对齐 | 4.43 MB | 1 |

裁剪和合并仅在隔离目录中验证，尚未接入正式构建。试验包保留了 11 个原生库，合并前后的类名集合一致。认证流程和车机运行效果尚未实测，不能将 4.43 MB 作为发布包大小。

## 含 offline-MFi 的独立调试包

将认证材料放到：

```text
<DIPLAY_AUTH_ASSETS_DIR>/offline-mfi/{identity.pk8,certificate.p7b}
```

也可用 `.private/runtime-assets/`（已 gitignore）。

```sh
export DIPLAY_AUTH_ASSETS_DIR=...
./gradlew :mobile:assembleStandaloneDebug
```

PowerShell：

```powershell
$env:DIPLAY_AUTH_ASSETS_DIR="..."
.\gradlew.bat :mobile:assembleStandaloneDebug "-PDIPLAY_AUTH_ASSETS_DIR=$env:DIPLAY_AUTH_ASSETS_DIR"
```

## 本机正式签名

环境变量：`ANDROID_KEYSTORE_PATH`、`ANDROID_KEYSTORE_PASSWORD`、`ANDROID_KEY_ALIAS`、`ANDROID_KEY_PASSWORD`、`DIPLAY_AUTH_ASSETS_DIR`。

```powershell
powershell -ExecutionPolicy Bypass -File scripts\build-cs75plus-release.ps1
```

产物默认：`dist/75Play-v<version>-release.apk`。

## 应用内更新

- 打开主界面时检查本仓库 **稳定版** Release（成功后约 24h 内不重复）；也可在 **关于 → 检查更新** 手动触发。
- 只接受标签 `vX.Y.Z` 或 `vX.Y.Z-cs75plus`。带 `-beta`、`-alpha`、`-rc` 的预发布不会被选中。
- Release 须同时提供 `75Play-vX.Y.Z-release.apk` 与同名 `.sha256`，且通过包名、`versionCode`、签名证书校验后才调安装器。本次正式版文件名为 `75Play-v2.0.6-release.apk`。

## 打 tag 发布（Actions）

需要 6 个 Secrets：

| Secret | 用途 |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | 签名库 |
| `ANDROID_KEYSTORE_PASSWORD` | 库密码 |
| `ANDROID_KEY_ALIAS` | 别名 |
| `ANDROID_KEY_PASSWORD` | 密钥密码 |
| `DIPLAY_AUTH_IDENTITY_PK8_BASE64` | offline-MFi 身份 |
| `DIPLAY_AUTH_CERTIFICATE_P7B_BASE64` | offline-MFi 证书 |

本机生成（勿提交）：`scripts\generate-cs75plus-ci-secrets.ps1` → `.private/cs75plus-ci-secrets/`。

发布前清单：

1. 确认 `mobile/build.gradle.kts` 的 `versionName` 和 `versionCode`。本次正式版为 `2.0.6` / `206`，与同系列测试版共用版本码。
2. 在 `CHANGELOG.md` 增加同名小节，标题与标签去掉 `v` 后一致，例如 `## 2.0.6`。
3. 更新 `site/config.json` 的 `version`、`tag` 和 `apk_asset`。主页文案有变化时同步修改 `site/content.json`。
4. 运行 `python scripts/build_site.py`，核对语言页面中的版本和下载地址。
5. 确认发布检查完成且变更已提交后，再创建并推送对应标签，例如 `git tag v2.0.6 && git push origin v2.0.6`。

带 `-beta` / `-alpha` / `-rc` 的标签会自动标成 GitHub 预发布；无后缀标签为正式 Release。Actions 会先准备 libopus 与 lwIP，再打签名包。产物名来自 `site/config.json` 的 `apk_asset`。

改仓库名时同步 `site/config.json` 的 `github_repository`，以及应用内更新检查用的仓库常量。

## 项目主页

静态页由 `scripts/build_site.py` 根据 `site/content.json` + `CHANGELOG.md` 生成，部署见 `.github/workflows/pages.yml`。
