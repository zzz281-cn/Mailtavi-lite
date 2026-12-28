# Mailtavi lite 版本发布与升级

应用在「设置 → 关于与升级」读取系统记录的版本名和版本号。在线更新源留空时，默认检查本仓库的 GitHub Releases。也可以选取本地 APK，或者填写发布者提供的 HTTPS 清单地址。只有手动点「检查更新」时才会联网。

## 本地升级

1. 提高 `app/build.gradle.kts` 中的 `versionCode`，同时更新展示用的 `versionName`。
2. 使用与已安装版本相同的签名生成完整 APK。默认 Release 产物未签名，须签名后分发。Debug 和正式签名不通用。
3. 在「选择本地 APK」中选取文件。应用核对包名、当前签名证书集合和版本号。版本号相同或更低时禁止安装。
4. 通过校验后，按需前往系统允许此来源安装，返回并点击「交给系统安装」。用户在 Android 安装界面作最终确认。

## 在线升级

留空「在线更新源」时，点击「检查更新」会默认请求 GitHub Releases 最新正式版（`https://api.github.com/repos/zzz281-cn/Mailtavi-lite/releases/latest`），优先读取 Release 资产自带的 `sha256` 摘要（缺失时自动回退读取同名 `.sha256` 文件），并在下载后校验 SHA-256、包名、签名证书与更高版本号。

默认 GitHub API 明确返回限流时，应用会检查同一仓库的最新正式发布页。备用路径只接受 `v主版本.次版本.修订号` 格式的标签，使用对应的 `Mailtavi-lite-版本号.apk` 和同名 `.apk.sha256`。自定义更新源不切换到此路径。

检查正式版会跳过文件名中包含 `debug`、`unsigned` 或 `androidTest` 的 APK。若没有有效摘要，或配套校验文件下载失败，应用会停止在线升级。请发布者补齐校验文件后重新检查。

下载时可以取消。服务器提供文件大小时显示进度百分比和已下载大小，否则显示已下载大小。下载中断或长度不符时丢弃未完成的文件，保留版本说明，可重新下载或重新检查更新。重试从头下载。选择本地 APK 时仍校验包名、签名和版本号。

应用内更新支持最多 5 跳的安全 HTTPS 重定向（逐跳校验 HTTPS，禁止降级 HTTP、账号密码和 fragment），可直接下载 GitHub Releases 跳转到 CDN 的安装包。请求遵循全局代理设置。

如需自建更新源，可将签名后的 APK 和 UTF-8 JSON 清单部署到 HTTPS 服务器，清单上限为 256 KiB，APK 上限为 128 MiB：

下面的 PowerShell 示例从已签名文件生成清单。将示例路径、版本和域名换为实际发布值。先上传 APK，再发布清单。

```powershell
$apk = "C:\releases\Mailtavi-lite-signed.apk"
$manifest = [ordered]@{
    packageName = "com.zmail.app"
    versionCode = 2
    versionName = "0.1.1"
    apkUrl = "https://updates.example.invalid/Mailtavi-lite-signed.apk"
    sha256 = (Get-FileHash -Algorithm SHA256 -LiteralPath $apk).Hash.ToLowerInvariant()
    notes = "填写用户可见的更新说明"
}
[IO.File]::WriteAllText((Join-Path (Split-Path $apk) "version.json"), ($manifest | ConvertTo-Json), [Text.UTF8Encoding]::new($false))
```

在应用内选择「设置更新源」，填写清单地址并保存。地址中不要包含密码或令牌。清空地址并保存后，会恢复为默认的 GitHub Releases 更新源。

## 验证要点

- 校验清单的包名、正整数版本号、非空版本名、HTTPS 地址和 64 位十六进制摘要。
- 同版本、降级、错误签名、包名不匹配、损坏文件和下载摘要不匹配都应阻止安装。
- 成功升级后重新打开应用，确认版本、主题、阅读字号和同步间隔。
- 自分发安装流程使用 `REQUEST_INSTALL_PACKAGES`。如改为应用商店分发，请在发布前核对目标商店的更新机制和权限要求。

## 正式签名配置（外置密钥）

`app/build.gradle.kts` 仅从仓库外置配置读取正式签名信息，**严禁将签名文件或口令提交到 Git**。

- **全部未配置**：`:app:assembleRelease` 生成未签名的 Release APK（`app/build/outputs/apk/release/app-release-unsigned.apk`，仅供本地 R8 验证）。
- **部分配置或密钥路径不存在**：构建立即失败并提示缺失项，防止静默产出未签名包。
- **临时测试签名与正式签名严格区分**：仅用于本地安装/启动验收时，可在仓库外 `$env:TEMP` 生成一次性测试密钥并同时设置 `ZMAIL_TEMP_TEST_SIGNING=true` 与 `ZMAIL_KEYSTORE_*`；构建后会输出明显 `WARNING`，测试产物须与仓库内未签名 Release 分开存放，用后立即销毁临时密钥，**禁止将其当作正式签名分发**。

二选一提供签名参数：

1. **本地 `keystore.properties`（已被 `.gitignore` 忽略）**：
   ```properties
   storeFile=C:\\secure\\mailtavi-release.jks
   storePassword=YOUR_STORE_PASSWORD
   keyAlias=mailtavi
   keyPassword=YOUR_KEY_PASSWORD
   ```
2. **CI 环境变量**：`ZMAIL_KEYSTORE_FILE`、`ZMAIL_KEYSTORE_PASSWORD`、`ZMAIL_KEY_ALIAS`、`ZMAIL_KEY_PASSWORD`。

## 安全操作要求

- 正式密钥（建议使用 PKCS12 `.jks/.p12`）与口令必须离线/密钥管理服务分离备份；一旦丢失将无法对已安装正式版进行覆盖升级。
- 每次正式发布同时私有归档 `app/build/outputs/mapping/release/mapping.txt`，并核对 `apksigner verify --print-certs` 与 `aapt2 dump badging` 中的 `versionCode` / `versionName`。
- 禁止为未达到正式发布条件的构建使用生产签名密钥。

## 从 0.1.0 Debug 预览版迁至 0.5.0 正式版

`0.5.0`（`versionCode = 5`）正式版使用独立生产签名，与旧预览版 `v0.1.0-preview.1`（Android Debug 签名）**异签，不可直接覆盖安装**（实测 `adb install -r` 触发 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`）。卸载旧包会清空全部本地数据，请务必按以下步骤操作：

1. **先保存数据并导出备份**：在旧版「设置 → 数据与备份」导出 `.zmailbak`（按需勾选含密码、Refresh Token 与规则密钥）。`ZMBK v2` 兼容读取旧版 `v1` 备份；`v2` 额外包含可信发件人、规则与**纯文本草稿**，但**明确不含邮件正文、附件（含草稿附件）、发件/回写队列及临时邮箱**。
2. **人工另存未包含内容**：卸载前请自行保存重要邮件附件、含附件的草稿、发件队列中待发/状态未知的邮件及临时邮箱地址/凭据。
3. **卸载旧版后全新安装 `0.5.0`**：下载地址为 `https://github.com/zzz281-cn/Mailtavi-lite/releases/download/v0.5.0/Mailtavi-lite-0.5.0.apk`，安装完成后导入 `.zmailbak` 并核对各账号收发与同步状态。
