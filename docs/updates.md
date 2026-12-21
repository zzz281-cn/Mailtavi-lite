# Mailtavi lite 版本发布与升级

应用在「设置 → 关于与升级」读取系统记录的版本名和版本号。没有内置发布服务器。用户可以选取本地 APK，或填入发布者提供的 HTTPS 清单地址。只有手动点「检查更新」才会请求清单。

## 本地升级

1. 提高 `app/build.gradle.kts` 中的 `versionCode`，同时更新展示用的 `versionName`。
2. 使用与已安装版本相同的签名生成完整 APK。默认 Release 产物未签名，须签名后分发。Debug 和正式签名不通用。
3. 在「选择本地 APK」中选取文件。应用核对包名、当前签名证书集合和版本号。版本号相同或更低时禁止安装。
4. 通过校验后，按需前往系统允许此来源安装，返回并点击「交给系统安装」。用户在 Android 安装界面作最终确认。

## 在线升级

将签名后的 APK 和 UTF-8 JSON 清单部署到 HTTPS 服务器。两者都应直接返回 HTTP 200，不使用跳转。清单上限为 64 KiB，APK 上限为 128 MiB。请求遵循全局代理设置。APK 下载需单独点击，下载后还会校验 SHA-256 与清单版本号。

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

在应用内选择「设置更新源」，填写清单地址并保存。地址中不要包含密码或令牌。清空地址并保存可关闭在线更新。

## 验证要点

- 校验清单的包名、正整数版本号、非空版本名、HTTPS 地址和 64 位十六进制摘要。
- 同版本、降级、错误签名、包名不匹配、损坏文件和下载摘要不匹配都应阻止安装。
- 成功升级后重新打开应用，确认版本、主题、阅读字号和同步间隔。
- 自分发安装流程使用 `REQUEST_INSTALL_PACKAGES`。如改为应用商店分发，请在发布前核对目标商店的更新机制和权限要求。
