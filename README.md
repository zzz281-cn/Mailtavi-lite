# Mailtavi lite

**把常用邮箱放进一个收件箱，让偶尔才用的账号随时可查。**

Mailtavi lite 是一款面向 Android 手机和平板的多邮箱客户端。你可以把工作邮箱和个人邮箱设为主力账号，在同一条时间线里看新邮件，再把项目、订阅和备用账号分组管理。手机上点开邮件即可阅读，平板上可以一边浏览列表，一边查看正文和附件。

![Android 8.0+](https://img.shields.io/badge/Android-8.0%2B-237A57)
![Kotlin 2.1.21](https://img.shields.io/badge/Kotlin-2.1.21-7541CB)
![Jetpack Compose](https://img.shields.io/badge/UI-Jetpack%20Compose-265ADC)
![正式版本 0.5.0](https://img.shields.io/badge/release-0.5.0-237A57)
![历史预览 v0.1.0-preview.1](https://img.shields.io/badge/legacy%20preview-0.1.0--preview.1-4154CA)

[快速上手](#快速上手) · [界面预览](#界面预览) · [功能清单](#功能清单) · [隐私与备份](#隐私与备份) · [从源码构建](#从源码构建) · [版本升级](docs/updates.md)

![平板横屏，左侧切换邮箱与分组，中间搜索邮件，右侧直接阅读](docs/images/delivered.png)

## 快速上手

**[下载 Mailtavi lite 0.5.0 正式版 APK](https://github.com/zzz281-cn/Mailtavi-lite/releases/download/v0.5.0/Mailtavi-lite-0.5.0.apk)** · [v0.5.0 发布说明](https://github.com/zzz281-cn/Mailtavi-lite/releases/tag/v0.5.0) · [历史预览版 v0.1.0-preview.1](https://github.com/zzz281-cn/Mailtavi-lite/releases/tag/v0.1.0-preview.1) · [自行构建](#从源码构建)

> [!IMPORTANT]
> **`0.5.0`（`versionCode = 5`）正式版与旧预览版（`v0.1.0-preview.1`，Debug 签名）使用不同签名，不可直接覆盖安装。** 升级前请先在旧版「设置 → 数据与备份」导出 `.zmailbak`（按需勾选密码/Refresh Token），**注意备份不含邮件正文、附件（含草稿附件）、发件/回写队列及临时邮箱**；请提前另存重要附件、草稿与待发邮件，再卸载旧版并安装 `0.5.0` 恢复数据（详见[版本升级与迁移指南](docs/updates.md)）。
>
> [下载 SHA-256 校验文件](https://github.com/zzz281-cn/Mailtavi-lite/releases/download/v0.5.0/Mailtavi-lite-0.5.0.apk.sha256)，签名指纹和测试结果见[0.5.0 回归报告](docs/0.5.0-regression.md)。

> [!WARNING]
> 0.1.0 预览版使用 Android Debug 签名且允许调试，仅供测试。请使用测试设备和测试邮箱，避免导入真实凭据、私人邮件或生产环境的备份。将来切换正式签名时无法直接覆盖安装。卸载会清除本地数据，请提前备份账号配置，并单独保存正文和草稿。

1. **添加邮箱**　打开「账号库」，点右下角的加号，选择「添加单个账号」。选择服务商，填入邮箱地址和授权信息，先测试连接再保存。
2. **选择主力账号**　将常用邮箱设为 P0。返回「收件箱」并刷新，即可查看主力账号的新邮件。其他账号可以从账号库单独打开。
3. **试发一封邮件**　点写信图标，确认发件账号，填写收件人、主题和正文。发送后可以在「维护」查看队列状态，再到收件端确认投递结果。
4. **设置同步与隐私**　进入「设置」，按需开启后台同步、通知和应用锁。阅读陌生邮件前，先检查远程图片加载策略。

### 邮箱接入

| 账号类型 | 接入方式 | 准备工作 |
| --- | --- | --- |
| QQ、Foxmail、网易 163 / 126 / Yeah 等 | 内置 IMAP / SMTP 参数 | 在服务商端开启所需协议，按提示使用客户端授权码 |
| Outlook / Hotmail | Microsoft OAuth、Graph、IMAP XOAUTH2 | 可使用浏览器授权。组织账号还需满足租户的访问策略 |
| Gmail、iCloud、Yahoo、Zoho、Fastmail 等 | 服务商预设 | 按服务商要求准备应用专用密码或其他受支持的凭据 |
| 企业邮箱、自建服务器 | 企业预设、自定义 IMAP / SMTP | 向管理员确认主机名、端口、加密方式及发信权限 |

预设用于填充连接参数。实际可用性取决于服务商、地区、账号权限和认证策略。连接失败时，先区分收信与发信哪个环节报错，再检查对应服务的授权、端口和加密方式。

<details>
<summary>批量导入格式与示例</summary>

在「账号库 → 批量导入账号」中每行填写一个账号，字段之间用四个半角连字符分隔。以下为虚构数据，不能用于登录。

```text
alice@example.invalid----APP_PASSWORD
bob@example.invalid----APP_PASSWORD----imap.example.invalid----993
team@example.invalid----APP_PASSWORD----imap.example.invalid----993----smtp.example.invalid----465
```

Outlook 导入还支持 `邮箱----密码----client_id----refresh_token` 以及最后两个字段互换的格式。建议先导入一条并测试。导入文本可能包含可直接访问邮箱的凭据，请勿粘贴到公开 Issue 或提交到 Git。

</details>

## 界面预览

<table>
<tr><th>手机 · 主力收件箱</th><th>手机 · 偏好设置</th></tr>
<tr><td align="center"><img src="docs/images/brandHome.png" width="300" alt="首次添加邮箱的入口"></td><td align="center"><img src="docs/images/brandSettings.png" width="300" alt="设置首页和版本入口"></td></tr>
</table>

| 平板 · 账号库 | 平板 · 双栏写信 |
| --- | --- |
| ![深色模式下的账号卡片和分类筛选](docs/images/accountsDark.png) | ![左侧填写收件人和主题，右侧编辑正文](docs/images/composeFinal.png) |
| **平板 · 维护与队列** | **平板 · 关于与升级** |
| ![授权维护和发件状态](docs/images/maintenanceDark.png) | ![左侧设置分类，右侧查看版本和更新源](docs/images/brandAbout.png) |

截图来自 Android 14 模拟器，使用本地模拟邮箱及虚构邮件。布局依据当前窗口的宽高和系统字体大小调整。进入分屏或放大字体后，应用会减少同时显示的栏数，为正文和操作按钮留出空间。

## 功能清单

| 模块 | 可以做什么 |
| --- | --- |
| 收件箱 | 汇总 P0 邮件，切换账号和分组，搜索主题、发件人和正文关键词，筛选未读、验证码和星标邮件 |
| 阅读 | 查看会话、发件信息与附件，复制识别出的验证码，标星、标记已读、回复、全部回复或转发 |
| 写信 | 切换发件账号，使用收件人建议，添加抄送和附件，在本地保存并继续编辑草稿，支持可配置的发送前撤销窗口（关闭 / 5 / 10 / 30 秒，默认 5 秒） |
| 账号库 | 按 P0 主力、P1 活跃、P2 冷备分层，使用分组、标签、别名和备注，批量调整账号或代理 |
| 维护 | 查看授权状态、刷新 Outlook Token、检查发件队列及待回写操作 |
| 自动化 | 按账号、发件人、主题或验证码匹配邮件，触发 Telegram、Webhook 或邮件转发 |
| 临时邮箱 | 接入 GPTMail、DuckMail 或自建 Cloudflare Temp Email 服务，按服务要求配置地址与凭据 |
| 阅读偏好 | 跟随系统或切换浅色、深色主题，调整正文字号、远程图片策略和受信任发件人 |
| 连接与数据 | 设置网络代理、管理缓存，导出本地加密备份或使用 WebDAV 上传与恢复 |
| 版本管理 | 查看版本和构建信息，选择本地 APK，或通过自定义 HTTPS 清单手动检查更新 |

### 常见问题

**为什么添加了邮箱，主力收件箱还是空的？**

先确认账号属于 P0，并检查该账号单独刷新时是否报错。P1 和 P2 账号可以从账号库进入，不会自动出现在主力列表中。

**发送结果不确定，应该立即重发吗？**

先核对发件队列、服务商的已发送文件夹及收件端。服务器接受邮件后，网络中断仍可能让客户端无法确认结果，重复发送可能造成重复投递。

**后台邮件为什么没有马上到达？**

检查同步开关、通知权限和系统的后台限制。周期同步受 Android 调度、网络和省电策略影响，不能保证即时到达。

## 隐私与备份

- **设备数据**　应用使用 Room（当前 `0.5.0` 为 `v8`）管理本地数据，使用 Android Keystore 和 Tink 保护账号凭据、邮件规则密钥及（`0.3.0` 起）临时邮箱令牌。应用锁可以限制界面访问。请同时启用设备锁屏，并妥善保护设备和调试权限。
- **远程内容**　加载外部图片可能向图片服务器暴露访问时间和网络信息。可以限制加载范围，仅信任已核实的发件人。
- **规则与临时邮箱**　启用推送、转发或第三方临时邮箱时，数据会按配置发送至相关服务。请先用无敏感内容的邮件测试，避免将验证码转发到共享频道。
- **备份边界**　`.zmailbak`：已发布的 `0.1.0`（`ZMBK v1`）包含分组、标签、账号配置与别名（可选含密码及 Refresh Token），不含正文与草稿；`0.3.0`–`0.5.0`（`ZMBK v2`，兼容读取 `v1`）额外包含可信图片发件人、规则（可选含密钥）和**纯文本草稿**，仍**不含邮件正文、附件（含草稿附件）、发件/回写队列及临时邮箱**。换机或卸载旧预览版前请单独处理未包含内容。
- **备份保护**　备份使用 PBKDF2-HMAC-SHA256 派生密钥和 AES-256-GCM 加密。请使用独立的长口令并分开保存。上传 WebDAV 时优先使用 HTTPS，定期验证备份能否恢复。

## 从源码构建

准备 JDK 17、Android SDK Platform 35 和 Android SDK Build Tools 35.0.0。可使用 Android Studio 打开仓库根目录并完成 Gradle 同步，也可以在终端执行以下命令。首次构建需要下载 Gradle 和依赖。

```bash
git clone https://github.com/zzz281-cn/Mailtavi-lite.git
cd Mailtavi-lite
./gradlew :app:assembleDebug
```

Windows PowerShell 下，在仓库根目录运行 `.\gradlew.bat :app:assembleDebug`。如果找不到 SDK，请配置 `ANDROID_HOME` 或在本地 `local.properties` 中设置 `sdk.dir`。

- 调试包位于 `app/build/outputs/apk/debug/app-debug.apk`。连接已授权的测试设备后，可运行 `adb install -r app/build/outputs/apk/debug/app-debug.apk`。
- 最低支持 Android 8.0（API 26），编译及目标 SDK 为 35。应用标识保留为 `com.zmail.app`，以兼容原有安装。
- 执行 `./gradlew :app:assembleRelease` 生成默认未签名的 Release APK。分发前需要自行签名。覆盖安装还需签名匹配，请勿将签名密钥上传至仓库。

### 验证与测试

```bash
./gradlew testDebugUnitTest :app:lintDebug
./gradlew :core:backup:test :core:model:test :core:network:test :core:otp:test :core:protocol-graph:test :core:protocol-imap:test :core:protocol-smtp:test
```

- **已发布 `0.1.0` 历史记录**：通过 111 项单元测试，Lint 0 错误 / 12 警告。
- **`0.5.0`（`versionCode = 5`，正式签名发布前本地验证）**：通过 **153 项单元测试（32 套件，含 `UndoSendGuardTest` 6 项确定性竞态测试）**、**13 项 API 34 只读模拟器仪器测试**（覆盖 Room `v7→8`、`1→8`、`1→7`/`2→7`/`3→7`/`6→7` 迁移与 FTS4、`OutboxDaoBackoffTest`、`OutboxStartupRecoveryTest` 启动恢复串行与退避调度、`AccountDaoSendableTest`、`BackupCoordinator` 往返与 `v1` 兼容、真实 `TinkCredentialVault` + Keystore 隔离测试别名），`:app:lintDebug` 为 **0 错误 / 0 警告**，Debug 与未签名 R8 Release 构建通过（详见[0.5.0 验证报告](docs/0.5.0-regression.md)）。正式签名包已通过 Android 14 模拟器安装与冷启动验证。实体平板及真实邮箱服务商账号仍待验证。
- **历史 `0.4.0`（`versionCode = 4`）记录**：通过 152 项单元测试、11 项仪器测试及撤销窗口/`451` 退避/`2.0x` 大字实时退避卡片端到端验收（详见[0.4.0 回归报告](docs/0.4.0-regression.md)）。
- **历史 `0.3.0`（`versionCode = 3`，未发布）记录**：通过 145 项单元测试、8 项仪器测试、7 项回归验收（详见[0.3.0 回归报告](docs/0.3.0-regression.md)）。

### 工程结构

| 路径 | 职责 |
| --- | --- |
| [app](app) | 应用入口、导航、应用锁和自适应窗口布局 |
| [feature](feature) | 收件箱、阅读、写信、账号、维护、设置六个界面模块 |
| [core/designsystem](core/designsystem) | Compose 主题、通用组件与分栏规则 |
| [core/model](core/model) · [core/otp](core/otp) | 邮箱预设、导入解析、登录诊断与验证码识别 |
| [IMAP](core/protocol-imap) · [SMTP](core/protocol-smtp) · [Graph](core/protocol-graph) | 收发协议、消息解析和 Microsoft 授权 |
| [core/sync](core/sync) · [core/network](core/network) | 同步调度、发件与回写、规则执行、网络代理 |
| [core/storage](core/storage) · [core/security](core/security) · [core/backup](core/backup) | 数据库、偏好、敏感凭据和备份恢复 |

### 更新与反馈

应用没有预设在线更新服务器。发布者可以按[版本发布与升级指南](docs/updates.md)配置 HTTPS 更新清单，用户也可以手动选择本地 APK。应用会检查包名、签名与版本号。

欢迎通过 [Issues](https://github.com/zzz281-cn/Mailtavi-lite/issues) 提交问题。请附应用版本、Android 版本、设备或窗口尺寸、复现步骤、预期结果与实际结果。涉及邮箱连接时只需说明服务商和协议类型。请遮盖邮箱地址、收件人、邮件正文、验证码、Token、代理地址与其他私人信息。
