# Mailtavi lite 升级方案（0.1.0 预览版 → 0.1.1 → 0.2.0 → 1.0）

> 本文保留截至 0.4.0 的历史规划和当时的验收结果。当前版本见 [0.5.0 正式版验证报告](0.5.0-regression.md)。
> 核查基线：HEAD `0e0c7a2`（`master` 跟踪 `origin/main`），`app/build.gradle.kts` 当前 `applicationId = "com.zmail.app"`、`versionCode = 4`、`versionName = "0.4.0"`、`minSdk = 26`、`targetSdk = 35`。

## 0.0 本地执行结果（2026-12-24 · 0.4.0）

主题：**“发送前可撤销，发送后防重复”**（完整证据、截图、原始 JSON 与 APK 哈希见 [docs/0.4.0-regression.md](0.4.0-regression.md)；历史 `0.3.0` 报告 [docs/0.3.0-regression.md](0.3.0-regression.md) 与基线 APK 已完整保留）。

- **发送前可撤销窗口**：设置 → 写信与发送新增 `关闭 / 5秒 / 10秒 / 30秒`（默认 `5秒`），仅对手动写信生效；先可靠保存含附件草稿再显示倒计时卡片，窗口内不连接网络、不入发件队列，旋转保留状态，返回/切后台/进程中止安全取消并保留草稿，`立即发送` 与自然到期各仅入队一次。
- **Room `v7→8` 与退避/原子状态防护**：`outbox_queue` 新增 `next_retry_at` 与复合索引，导出真实 `8.json`；`getDueQueued(nowUtc)` 严格按到期时间筛选，启动恢复/新信入队/刷新/`处理待发队列`/后台 Worker 均不得绕过退避并按最早到期时间安排唤醒；领取/更新/手动重发/移除改为原子 SQL 条件更新，严禁已接收/发送中任务重发或误删，`UNKNOWN` 继续仅经确认弹窗后手动重发。
- **验证摘要**：单元测试 **152/152**（32 套件，含 `UndoSendGuardTest` 5 项延迟保存取消测试）、`:app:lintDebug` **0 错误 / 0 警告**、仪器测试 **11/11**（含 `v7→8`、`1→8`、`OutboxDaoBackoffTest`；于仅修改 `feature:maintenance` 与 `feature:composer` 前运行）；已通过严格全项复测 [results_040_final_gaps.json](screenshots/0.4.0/results_040_final_gaps.json)（`passed=true`）：`2.0x` 实时 `待发送 · SMTP` 退避卡片（`下次尝试`/`失败原因`/标题/按钮全部清晰可见），连续两次 `451` 双时钟实证（`18:32:00` → 重启早排空被拦 → `18:32:15` `+15.09s` → `2.0x` 早排空被拦 → `18:32:45` `+29.90s` 单次投递）。
- **最新产物**：Debug（`25,079,587` B，SHA-256 `4d21a8b9fbeb7ef68a1697b75b807b62b3ac369d93fbeff07fd8be9d3f035dc1`）、未签名 R8 Release（`3,052,886` B，SHA-256 `4d531635c74da4493c09d34e27fafdbd4fdf1fb72754f9254335581500c79c6d`）、仓库外临时测试签名 R8 Release（`3,073,643` B，SHA-256 `007261c68e77321ce091e80c91b13cdf207a6e90f032052ea5367b90daed4827`，临时密钥已销毁）；`0.3.0` 基线 APK 已归档于 `%TEMP%\zmail-0.3.0-baseline-apks\`。

## 0. 本地执行结果（2026-12-23 · 0.3.0）

已按方案在工作区完成可在本地执行的代码、测试、Lint、外置签名校验与文档改造（保留原有全部修改与未跟踪文件；未提交、未推送、未发布、未生成正式密钥）。

### 0.1 已完成（本地 `0.3.0`）

- **版本与文档区分**：`app/build.gradle.kts` 设为 `versionCode = 3`、`versionName = "0.3.0"`；同步更新 `README.md`、`docs/updates.md` 与本文档，明确区分**已发布旧版 `v0.1.0-preview.1`**（`0e0c7a2`，`versionCode = 1`，Debug 签名）与**本地新版 `0.3.0`**（未发布）。
- **0.1.1 安全与边界收口**：新增 `SensitiveClipboard.kt` 统一携带 `android.content.extra.IS_SENSITIVE`（Android 13+ 遮罩）并支持 60 秒后仅在未被覆盖时尝试清空；`AccountsScreen.kt` / `AccountsViewModel.kt` 为完整明文导出增加高危二次确认与启用应用锁时的 PIN 重验，删除账号弹窗明示联动删除草稿与发件队列；`AccountTextExport.kt` / `BackupCoordinator.kt` 校验 `----`/换行符冲突并显式跳过缺少 RT 的 Outlook Graph 账号。
- **0.2.0 Room v7、历史迁移与 FTS4 验证**：
  - `ZmailDatabase` 升至 `version = 7`，生成 `core/storage/schemas/com.zmail.core.storage.ZmailDatabase/7.json`（**未伪造 `1.json` / `2.json`**）。
  - `MIGRATION_2_3` 的 FTS4 重建异常改为 `Log.w` 可观测记录；`MIGRATION_6_7` 新增 `temp_mailboxes.encrypted_auth_token`、`writeback_queue.failed` / `last_error`；`TempMailClient` 使用 Tink AEAD 加密落盘并清空明文 `auth_token`，`ZmailApplication` 启动时自动迁移遗留明文令牌。
  - `ZmailDatabaseMigrationTest.kt` 基于 `git show 1935b75` 实录 DDL 重建 `v2` 基线，基于 `MIGRATION_1_2` 与 `1935b75` 推断重建 `v1` 基线（**测试代码内明确标注推断，非官方 schema JSON**），在只读临时模拟器上实跑 `1→7`、`2→7`、`3→7`、`6→7`，校验数据保留、Room 运行时 v7 结构校验、`CjkFtsTokenizer` 中英文 FTS4 搜索及 `trg_messages_fts_delete` 删除触发器。
- **0.2.0 发件、回写、后台与备份可靠性**：`OutboxCoordinator.enqueueSend()` 事务化入队与删草稿（提交后再删附件 blob），`retryManually()` 校验缓存存在，`MaintenanceScreen.kt` 对 `UNKNOWN` 重发增加防重复投递确认；`WritebackCoordinator` 达重试上限后保留 `failed = 1` 与错误信息并在维护页可重试/忽略；`P0SyncWorker` 记录异常并有限 `Result.retry()`；`ZMBK v2` 纳入可信图片发件人、邮件规则（可选含密钥）与纯文本草稿，兼容读取 `v1`。
- **真实 `TinkCredentialVault` + Android Keystore 验证**：为 `TinkCredentialVault` 增加可选隔离测试参数（生产默认值不变）；`RealTinkInstrumentedTest.kt` 使用独立随机测试 Keystore 别名与偏好文件（`finally` 清理），实测 AAD 跨账号/跨类型隔离、`SecretRepository`、`BackupCoordinator` 跨库加密备份/恢复及 `TempMailClient` 令牌迁移。
- **外置签名配置校验与临时测试签名分离**：`app/build.gradle.kts` 改为「全未设→未签名 Release；部分设置或密钥文件缺失→`GradleException` 快速失败；`ZMAIL_TEMP_TEST_SIGNING=true`→输出 `WARNING`」；已实测残缺配置快速失败（退出码 `1`）。未生成正式密钥，仅在 `$env:TEMP` 用一次性测试密钥构建并验证临时测试签名 R8 Release（构建后立即销毁临时密钥，与仓库内未签名 Release 分开存放）。
- **Lint 警告清零**：复核原有 12 项警告均为 `androidx.lifecycle:*` `2.8.7 → 2.9.4` 的 `GradleDependency` 提示（本地已缓存且兼容 `compileSdk = 35` / Kotlin `2.1.21`），安全升级 `gradle/libs.versions.toml` 后 `:app:lintDebug` 为 **0 错误 / 0 警告**。

### 0.2 本地实测结果与产物校验（已同步至 7 项回归修复后重构建）

> 详细截图、7 项回归验收结果与新发现问题请见 [docs/0.3.0-regression.md](0.3.0-regression.md)。

- **单元测试（去重统计 `testDebugUnitTest` + 纯 JVM `test`）**：**145/145 通过（30 套件），0 失败 / 0 错误 / 0 跳过**（较初版新增 `SmtpModuleTest` Okio 脱敏与 `ReaderErrorTest` 2 项）。
- **仪器测试（隔离只读 `zmail_api34` / `emulator-5580` API 34，`-read-only -no-snapshot -no-window`）**：**8/8 通过，0 失败 / 0 错误 / 0 跳过**：
  - `core:storage`（5/5）：`AccountDaoSendableTest#sendableQueriesIncludeActiveAndErrorOnlyAndKeepActiveQueriesUnchanged`（`0.221s`）、`migrate1To7FromInferredBaselinePreservesDataAndRebuildsFts`（`0.452s`）、`migrate2To7From1935b75BaselinePreservesDataAndRebuildsFts`（`0.371s`）、`migrate3To7PreservesDataAndValidatesSchemas`（`0.191s`）、`migrate6To7PreservesExistingDataAndDefaults`（`0.269s`）。
  - `core:sync`（3/3）：`backupCoordinatorRoundTripV2AndIdempotentRestoreAndLegacyV1`（`3.783s`）、`tempMailLegacyPlaintextTokenMigratesToEncryptedColumn`（`0.077s`）、`realTinkEnforcesAadBindingAndCrossDbBackupAndTokenMigration`（`2.457s`）。
- **Lint**：`:app:lintDebug` **0 错误、0 警告**；`:app:lintVitalRelease` 通过。
- **临时测试签名 R8 Release 安装、启动与本地 IMAP/SMTP UI 端到端验收（`-read-only` 一次性覆盖层，本机 mock `127.0.0.1:21143/21025` + 虚构账号 `alice@example.invalid`）**：
  - 尝试 `-r` 覆盖原 AVD Debug 版 `0.1.0` 时按预期触发 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`（验证签名不一致拦截）。
  - 在一次性 `-read-only` 覆盖层卸载旧包后全新安装成功：`versionCode=3`、`versionName=0.3.0`、无 debuggable 标志。
  - 冷启动 `com.zmail.app/com.zmail.MainActivity`：`Status: ok`、`LaunchState: COLD`、`TotalTime: 448ms`，窗口聚焦正常，全程 `NO_CRASHES_DETECTED`。
  - **Release UI 收信、阅读与已读回写**：通过 `uiautomator` 批量导入 `alice@example.invalid----demo-pass----127.0.0.1----21143----127.0.0.1----21025`（选 `P0 主力`，提示「导入成功 1，重复跳过 0，格式错误 0」）→ 返回主力收件箱点刷新 → mock IMAP 日志实录 `LIST` / `STATUS` / `EXAMINE` / `UID SEARCH ALL` / `UID FETCH 7`（头与 `BODY.PEEK[]<0.16384>` 预览）→ 收件箱显示 `1 封未读` 与 `E2E 收信验收 030` → 点开阅读页触发 `BODY.PEEK[]` 全文拉取与 `UID STORE 7 +FLAGS.SILENT (\Seen)` 已读回写，UI 正确显示主题 `E2E 收信验收 030`、发件人 `Mock Sender <mock-sender@example.invalid>` 及从 base64 UTF-8 正文提取的验证码 `482910`（注：正文渲染在 WebView 内，无障碍树未直接枚举正文文本节点，正文解析由全文拉取与 OTP 提取结果间接核验）。
  - **Release UI 发信与 SMTP 投递内容核验**：点 `写邮件` → 填写收件人 `bob@example.invalid`、主题 `E2E_SMTP_030`、正文 `Release UI SMTP delivery check 0.3.0` → 点 `发送` → mock SMTP 实录 `EHLO` / `AUTH PLAIN` / `MAIL FROM:<alice@example.invalid>` / `RCPT TO:<bob@example.invalid>` / `DATA` / `QUIT`，捕获投递报文 `from: "alice <alice@example.invalid>"`、`to: "bob@example.invalid"`、`subject: "E2E_SMTP_030"`、`body: "Release UI SMTP delivery check 0.3.0"`、`raw_len: 339`。
  - 测试结束已清理 mock 服务、`adb reverse` 与 `emulator-5580`，无残留进程。
- **APK 产物与签名状态（分开存放，修复复测后最新构建）**：
  - Debug APK（Android Debug 签名，debuggable）：`app\build\outputs\apk\debug\app-debug.apk`（`25,428,734` 字节，SHA-256 `30956bedeba2965252a813d60bfb1d0e47c31a56de872da82003faf5ae6cffbd`）
  - **未签名** R8 Release APK（仓库保留，非 debuggable）：`app\build\outputs\apk\release\app-release-unsigned.apk`（`3,036,502` 字节，SHA-256 `157121dcff6bd5c4639656742f5fea1ac6d3658fc922e9822cf8846bb3ee2b53`，`apksigner` 确认缺失 `META-INF/MANIFEST.MF`）
  - **临时测试签名** R8 Release APK（仓库外隔离存放，仅用于本地验收，临时密钥已销毁）：`%TEMP%\zmail-0.3.0-temp-test-signing\Mailtavi-lite-0.3.0-TEMP-TEST-SIGNED.apk`（`3,057,261` 字节，SHA-256 `6ecd648500e1adba4b277f79c55ad671e989aa68eb7d123f5985bf56709e72d7`，证书 DN `CN=TEMP TEST ONLY NOT PRODUCTION, O=Mailtavi Local Test, C=CN`，证书 SHA-256 `0f2049bcf40453d43f584b1e96e78d46c500a30ec309dd5518bf7cfde913b097`）

### 0.3 真实阻断与待手工验收（未验证）

1. **正式签名密钥缺失**：当前未提供生产 keystore（禁止擅自生成），无法产出可公开发布的正式签名 Release APK 及验证正式同签名在线升级闭环。
2. **真机与多服务商兼容矩阵（未验证）**：本环境无实体平板/多 Android 版本真机及真实邮箱测试凭据。可重复验收步骤：
   1. 在 Android 8/10/13/14+ 手机与实体平板上安装正式签名（或测试签名）Release 包，验证横竖屏、分屏、大字体与短窗口布局及生物识别应用锁。
   2. 依次使用测试专用 QQ、163、Outlook（OAuth + Graph / IMAP XOAUTH2）、Gmail、自定义 IMAP/SMTP（独立端口 + 代理）账号完成：连接测试 → 首次拉信 → 搜索 → 回复/附件（SAF 另存）→ 发件与已读/星标回写。
   3. 验证弱网断连后 `outbox_queue` 进入 `UNKNOWN` 不自动重发且二次确认弹窗可见；验证「完整导出」二次确认 + 应用锁 PIN + Android 13+ 剪贴板遮罩。
   4. 验证旧版 `0.1.0` 导出 `.zmailbak` → 卸载旧包 → 安装新版 → 恢复后分组/标签/账号/别名/代理完整，且 `ZMBK v2` 往返保留规则/可信发件人/纯文本草稿。
   5. 使用 `docs/updates.md` 示例在测试 HTTPS 静态源部署 `version.json`（HTTP 200 直链、无跳转），验证正常升级及错签/降级/错 SHA-256 拦截。
3. **WebView 正文视觉渲染与真实附件/大邮件 UI（未验证）**：本轮已通过无障碍树 + mock 协议日志验证收信、验证码提取、已读回写及 SMTP 投递内容；WebView 内正文像素渲染（未截图）、附件另存及 `UNKNOWN` 态弹窗仍待真机手工验收。

---

## 1. 状态图例与总览

全文统一区分三种状态：

- **已发布**：已进入提交历史并随 `v0.1.0-preview.1`（`0e0c7a2`）体现的现状。
- **工作区**：当前本地未提交的修改（17 个已修改文件）及未跟踪文件（11 个新增路径/目录项）。
- **提案**：尚未实现，建议在对应版本完成的工作。

| 版本 | 目标定位 | 核心主题 | 建议 `versionCode` | 估时假设（1 名全栈 Android 开发） |
| --- | --- | --- | --- | --- |
| **0.1.0 预览版** | 已发布基线 | Debug 签名预览包、Room v6、多邮箱与规则/临时邮箱基础能力 | `1`（现状） | — |
| **0.1.1** | 工作区收口与安全止血 | 冻结并评审工作区改动，收敛明文导出与剪贴板风险 | `2` | **2.5～4 人日** |
| **0.2.0** | 可靠性版本 | Room 迁移验证与凭据加固、发件/回写同步可靠性、备份边界明晰或扩展 | `3` | **6～9 人日** |
| **1.0** | 正式签名发布 | 独立 Release 签名、从预览版迁移引导、真机/多服务商验收与发布流水线 | `100`（或连续递增 `4`） | **4～6 人日** |

> 估时假设：按熟悉 Kotlin/Compose/Room/Hilt 的单名开发者估算，包含编码、单测/仪器测试及模拟邮箱回归，不含等待第三方邮箱账号审批或应用商店审核的外部耗时。

---

## 2. 现状核查（已发布 vs 工作区）

### 2.1 已发布（`0e0c7a2` / `v0.1.0-preview.1`）

- **构建与签名**：`app/build.gradle.kts` 的 `release` 开启 `isMinifyEnabled = true` 与 `isShrinkResources = true`，但**未配置 `signingConfigs`**，默认产物未签名。`README.md` 指向的预览包 `Mailtavi-lite-0.1.0-debug.apk` 使用 Android Debug 签名且允许调试。
- **应用内更新**：`feature/settings/src/main/kotlin/com/zmail/feature/settings/AppUpdates.kt` 与 `docs/updates.md` 要求同包名、同签名证书集合、严格递增 `versionCode`、HTTPS 直链（HTTP 200，禁跳转）及 SHA-256 校验；清单声明 `REQUEST_INSTALL_PACKAGES`（`app/src/main/AndroidManifest.xml`）。
- **数据库与 schema**：`core/storage/src/main/kotlin/com/zmail/core/storage/ZmailDatabase.kt` 当前 `version = 6`、`exportSchema = true`，已实现 `MIGRATION_1_2` 至 `MIGRATION_5_6`（未调用 `fallbackToDestructiveMigration`）。但 `core/storage/schemas/com.zmail.core.storage.ZmailDatabase/` 仅包含 `3.json`、`4.json`、`5.json`、`6.json`，**缺失 `1.json` 与 `2.json`**；所有 `build.gradle.kts` 中均未配置 `room-testing`、`testInstrumentationRunner` 或 `androidTest`。
- **凭据存储**：账号密码/Token 通过 Tink AEAD 加密存于 `account_secrets`（`core/storage/src/main/kotlin/com/zmail/core/storage/SecretRepository.kt`），规则密钥加密存于 `mail_rules.encrypted_secret`（`core/sync/src/main/kotlin/com/zmail/core/sync/MailRuleEngine.kt`）；但 **`temp_mailboxes.auth_token` 为明文 `TEXT NOT NULL`**（`core/storage/src/main/kotlin/com/zmail/core/storage/Entities.kt`）。
- **系统备份禁用**：`app/src/main/AndroidManifest.xml` 设 `allowBackup="false"`，`app/src/main/res/xml/backup_rules.xml` 与 `data_extraction_rules.xml` 均排除了 `root/file/database/sharedpref/external` 全部域。
- **历史测试记录**：`README.md` 记录 0.1.0 本地基线为 111 项单元测试通过、Lint 0 错误 / 12 警告（**本轮未复跑，仅引用既有记录**）。

### 2.2 工作区（未提交改动与未跟踪文件）

| 模块 | 文件路径 | 改动摘要 |
| --- | --- | --- |
| 账号筛选与别名 | `core/storage/src/main/kotlin/com/zmail/core/storage/Daos.kt`、`feature/accounts/build.gradle.kts`、`feature/accounts/src/main/kotlin/com/zmail/feature/accounts/AccountsScreen.kt`、`AccountsViewModel.kt`、新增 `AccountAliases.kt`、`AccountAliasesTest.kt` | 抽出 `ACCOUNT_FILTER` 与 `observeMatchingIds`（支持跨分页全选），别名行校验/规范化，代理模板与重复标签校验，紧凑宽度批操作收进「更多」，删除分组确认，隐藏列表中的分组代理原文，完整剪贴板导出增加 `android.content.extra.IS_SENSITIVE`。 |
| 文本导出格式 | `core/sync/src/main/kotlin/com/zmail/core/sync/BackupCoordinator.kt`、新增 `AccountTextExport.kt`、`AccountTextExportTest.kt` | `custom` 账号导出改用 `customImportLine(pw)`，保留独立的 `smtpHost----smtpPort`；无 SMTP 时退回旧 4 段格式。 |
| 写信与草稿 | `feature/composer/src/main/kotlin/com/zmail/feature/composer/ComposerScreen.kt`、`ComposerViewModel.kt`、`RecipientSuggestionHelper.kt`、`ComposerHelpersTest.kt`、新增 `ComposerReview.kt`、`RecipientCheck.kt`、`ComposerReviewTest.kt`、`DraftStateTest.kt`、`RecipientCheckTest.kt` | 发送前异常确认（无主题/无正文/提及附件未添加）、收件人格式校验与去重、草稿搜索/切换与删除二次确认、草稿保存改为写库成功后再删旧附件 blob、完整地址不再自我联想。 |
| 收件箱与阅读删除 | `app/src/main/kotlin/com/zmail/MainActivity.kt`、`feature/inbox/src/main/kotlin/com/zmail/feature/inbox/InboxScreen.kt`、`InboxViewModel.kt`、`feature/reader/src/main/kotlin/com/zmail/feature/reader/ReaderScreen.kt`、`ReaderViewModel.kt` | 阅读页删除统一走 `inboxModel.deleteMessage` 以保留撤销 Snackbar；搜索展开自动聚焦与返回键关闭；避免 Paging 与 Swipe 残留隐藏行；`ReaderViewModel` 增加消息切换竞态保护。 |
| 附件另存 | `feature/reader/build.gradle.kts`、`ReaderScreen.kt`、`ReaderViewModel.kt`、新增 `AttachmentFiles.kt`、`AttachmentFilesTest.kt` | 增加 SAF `CreateDocument` 另存附件、文件名清洗/截断及 `shared_attachments/{id}` 隔离缓存。 |
| 登录诊断 | `core/model/src/main/kotlin/com/zmail/core/model/LoginErrorDiagnostics.kt`、`LoginErrorDiagnosticsTest.kt` | 识别提前断连错误并屏蔽 Okio `content=` 后的原始服务器片段。 |

---

## 3. 三个关键专项边界

### 3.1 Room v6 与迁移策略

- **现状**：`ZmailDatabase` 已在 `v6`（已发布）。`MIGRATION_2_3` 在重建 FTS4 时使用了 `runCatching` 吞异常；`MIGRATION_3_4` 会按 `MIN(id)` 删除重复 `account_aliases`；`MIGRATION_4_5` 新增 `last_full_sync_at` 强制首轮全量同步；`MIGRATION_5_6` 创建了 `trusted_image_senders`、`temp_mailboxes`、`temp_messages`、`mail_rules` 四张表。
- **风险**：
  1. 缺少 `1.json`、`2.json`，且无 `MigrationTestHelper` 测试，`v3→v4→v5→v6` 甚至未来 `v6→v7` 的 SQL 与约束一致性缺乏自动化保障。
  2. `MIGRATION_2_3` 吞掉 FTS 重建异常可能导致旧库升级后搜索静默失灵。
  3. 后续若将 `temp_mailboxes.auth_token` 迁入加密列（提案 `v7`），必须同时导出 `7.json` 并保证失败可回滚、不丢已有临时邮箱数据。
- **处置**：0.2.0 必须接入 `room-testing` 仪器测试验证 `3→4→5→6`（及新增的 `6→7`），对 `1→2→3` 至少补建手工 SQL fixture 测试或明确声明不支持直连升级的最低版本基线；禁止引入 `fallbackToDestructiveMigration()`。

### 3.2 Debug 签名无法覆盖正式签名（升级断层）

- **现状**：`v0.1.0-preview.1` 是 Debug 签名 APK；Android 系统与 `UpdatePolicy.validate`（`feature/settings/src/main/kotlin/com/zmail/feature/settings/AppUpdates.kt`）均会拒绝不同签名的覆盖安装。
- **影响**：未来 `1.0`（或任何使用正式密钥签名的版本）若仍使用 `applicationId = "com.zmail.app"`，**无法覆盖安装已有的 0.1.0 预览版**；卸载旧包会清空 Room 数据库、`filesDir/blobs` 正文/附件缓存与草稿。
- **处置方案**：
  - `0.1.1` / `0.2.0`：若面向现有预览测试者，继续保持测试签名标识并明确标注「预览测试线」；**不要中途用不同 Debug 密钥构建**。
  - `1.0`：采用独立正式签名（密钥离线保管，禁止入库），发布说明与「关于与升级」页显式提示卸载重装流程：先导出 `.zmailbak`（按需含密钥）→ 另存草稿与重要正文 → 安装 `1.0` → 恢复备份。若需支持两包共存以便对照迁移，需在 `1.0` 前决策是否引入 `.debug` `applicationIdSuffix`（仅针对后续开发包，不能改变已发 `0.1.0` 包名）。

### 3.3 草稿与备份边界

- **现状核查**：
  - `.zmailbak`（`core/backup/src/main/kotlin/com/zmail/core/backup/BackupModels.kt`、`BackupCrypto.kt`）：格式为 `ZMBK v1`（PBKDF2-HMAC-SHA256 210,000 次 + AES-256-GCM + GZIP 64 MiB 上限）。**仅包含**：分组、标签、账号配置、别名（及可选的密码与 Refresh Token）。
  - **不包含**：邮件正文与附件缓存、**本地草稿及草稿附件**、发件队列（`outbox_queue`）、回写队列（`writeback_queue`）、`mail_rules`、`temp_mailboxes`/`temp_messages`、`trusted_image_senders` 及部分 `AppPreferences`。
  - **本地保护边界**：`TieredSyncCoordinator.buildProtectedBlobKeys()` 已保护 P0 正文/附件、活跃发件队列（`QUEUED/SENDING/UNKNOWN/FAILED`）及草稿附件免受配额淘汰与「清理非主力缓存」误删；`deleteAccountsWithCleanup()` 会随账号删除其草稿、发件队列及对应 blob。
  - **非事务风险**：`OutboxCoordinator.enqueueSend()` 在插入 `outbox_queue` 后才删除草稿与草稿附件（未包在单个 `withTransaction` 中），极端进程强杀可能留下重复草稿（虽不会丢已入队邮件，但状态不一致）。
  - **系统备份边界**：`allowBackup="false"` 且 XML 排除全部域，换机完全依赖用户显式导出。
- **边界决策建议**：
  - **0.1.1（提案）**：维持「备份不含邮件正文与草稿」的契约不变，但在账号删除确认、WebDAV/本地导出界面与恢复结果提示中补充明确范围说明（列出未包含项，特别是草稿、规则、临时邮箱）。
  - **0.2.0（提案）**：评估是否将 `mail_rules`（可选含加密密钥）、`trusted_image_senders` 及**草稿纯文本元数据**纳入 `ZMBK v2`（保持向后兼容读取 `v1`）；**大附件与邮件正文继续明确排除**，避免备份膨胀与口令泄露面扩大。

---

## 4. 分版本升级计划

### 4.1 版本 0.1.1：收口工作区与明文导出风险（建议 `versionCode = 2`）

**目标**：将当前工作区改动稳妥合并为可追溯版本，并止住最急迫的明文凭据导出与剪贴板暴露风险。
**估时假设**：2.5～4 人日。

| ID | 优先级 | 状态 | 任务项 | 涉及源码路径 | 依赖 | 估时 |
| --- | --- | --- | --- | --- | --- | --- |
| 0.1.1-A | P0 | 工作区 | 完成工作区 diff 复审并按主题拆分验证（账号筛选/别名、写信/草稿、收件箱撤销删除、SAF 附件另存、断连诊断、`AccountTextExport`） | 见第 2.2 节全部 28 个工作区路径 | 无 | 0.5～1d |
| 0.1.1-B | P0 | 提案 | 收紧「完整格式（含密码/Token）」明文导出：增加二次高危确认弹窗（明示仅建议用于离线测试）、若已启用应用锁则要求先解锁校验、说明文本格式**丢失 TLS/分组/标签/备注**并引导优先使用 `.zmailbak`；导出后提示/可选 60 秒自动清空剪贴板 | `feature/accounts/src/main/kotlin/com/zmail/feature/accounts/AccountsScreen.kt`、`AccountsViewModel.kt`、`core/sync/src/main/kotlin/com/zmail/core/sync/BackupCoordinator.kt`、`core/sync/src/main/kotlin/com/zmail/core/sync/AccountTextExport.kt` | 0.1.1-A | 0.5～1d |
| 0.1.1-C | P1 | 提案 | 统一敏感剪贴板封装：为验证码复制路径补齐 `IS_SENSITIVE`（Android 13+ 生效），说明低版本局限；核查 `AccountTextExport` 不得将密码写入日志或 Snackbar | `core/sync/src/main/kotlin/com/zmail/core/sync/BackgroundWorkers.kt`、`feature/inbox/src/main/kotlin/com/zmail/feature/inbox/InboxScreen.kt`、`feature/reader/src/main/kotlin/com/zmail/feature/reader/ReaderScreen.kt`、`feature/maintenance/src/main/kotlin/com/zmail/feature/maintenance/TempMailScreen.kt` | 无 | 0.25～0.5d |
| 0.1.1-D | P1 | 提案 | 明晰备份与删除边界文案：在删除账号弹窗提示会联动删除本地草稿与待发邮件；在备份页明确标注不含草稿/发件队列/规则/临时邮箱/信任发件人 | `feature/accounts/src/main/kotlin/com/zmail/feature/accounts/AccountsScreen.kt`、`feature/settings/src/main/kotlin/com/zmail/feature/settings/DataSettings.kt` | 0.1.1-A | 0.25d |
| 0.1.1-E | P1 | 提案 | 修复 `BackupCoordinator.exportAccountsAsText` 边界：`OUTLOOK_GRAPH` 缺失 RT 时的导出说明、含特殊分隔符 `----` 的密码警示/拒绝，补齐 `AccountTextExportTest` 用例 | `core/sync/src/main/kotlin/com/zmail/core/sync/BackupCoordinator.kt`、`AccountTextExport.kt`、`core/sync/src/test/kotlin/com/zmail/core/sync/AccountTextExportTest.kt` | 0.1.1-A | 0.5d |
| 0.1.1-F | P2 | 提案 | 提升 `versionCode = 2`、`versionName = "0.1.1"`，更新 `README.md` 与 `docs/updates.md` 变更记录及未覆盖项说明 | `app/build.gradle.kts`、`README.md`、`docs/updates.md` | 0.1.1-A..E | 0.25～0.5d |

### 4.2 版本 0.2.0：数据迁移与发件同步可靠性（建议 `versionCode = 3`）

**目标**：建立可验证的 Room 迁移保护网，加密临时邮箱令牌，加固发件/回写/后台同步在弱网与进程强杀下的确定性。
**估时假设**：6～9 人日。

| ID | 优先级 | 状态 | 任务项 | 涉及源码路径 | 依赖 | 估时 |
| --- | --- | --- | --- | --- | --- | --- |
| 0.2.0-A | P0 | 提案 | 引入 `room-testing` 与 `androidTest`，编写 `ZmailDatabaseMigrationTest` 覆盖 `3→4→5→6`（及后续 `6→7`）；校验索引、唯一约束、外键及 FTS4 可查性；为 `MIGRATION_2_3` 的 FTS 重建补齐可观测错误日志或升级后自检重建 | `core/storage/build.gradle.kts`、`core/storage/src/main/kotlin/com/zmail/core/storage/ZmailDatabase.kt`、`core/storage/schemas/com.zmail.core.storage.ZmailDatabase/*.json`、`core/storage/src/androidTest/`（新建） | 0.1.1 完成 | 1.5～2d |
| 0.2.0-B | P0 | 提案 | Room `v7` 迁移：将 `temp_mailboxes.auth_token` 迁为 Tink AEAD 加密存储（参照 `AccountSecretEntity` 与 `MailRuleEntity.encryptedSecret`），导出 `7.json` 并覆盖迁移测试 | `core/storage/src/main/kotlin/com/zmail/core/storage/Entities.kt`、`ZmailDatabase.kt`、`core/sync/src/main/kotlin/com/zmail/core/sync/TempMailClient.kt` | 0.2.0-A | 1～1.5d |
| 0.2.0-C | P0 | 提案 | 发件队列可靠性加固：① `OutboxCoordinator.enqueueSend()` 将插入 `outbox_queue` 与删除草稿包入 `database.withTransaction`（blob 清理放在事务提交后）；② `retryManually()` 先校验 `mimeBlobKey` 文件存在并针对 `UNKNOWN` 态弹窗二次确认防重复投递；③ `SmtpClient` 与 `OutlookGraphClient` 增加单元/契约测试覆盖 `DATA`/超时后必须进 `UNKNOWN` 且永不自动重试 | `core/sync/src/main/kotlin/com/zmail/core/sync/OutboxCoordinator.kt`、`core/protocol-smtp/src/main/kotlin/com/zmail/core/smtp/SmtpClient.kt`、`core/protocol-graph/src/main/kotlin/com/zmail/core/graph/OutlookGraphClient.kt`、`feature/maintenance/src/main/kotlin/com/zmail/feature/maintenance/MaintenanceScreen.kt`、`MaintenanceViewModel.kt` | 0.1.1 完成 | 1.5～2d |
| 0.2.0-D | P1 | 提案 | 回写队列与后台 Worker 可靠性：① `WritebackCoordinator.drainDueWritebacks()` 在达到 `MAX_RETRIES = 5` 时不再静默丢弃，改为保留失败记录/通知维护页可见；② `P0SyncWorker.doWork()` 不再无条件吞掉 outbox/writeback 异常，改为分类记录并仅在存在可重试故障时 `Result.retry()`，评估将发件队列排空拆为独立或优先预算 | `core/sync/src/main/kotlin/com/zmail/core/sync/WritebackCoordinator.kt`、`BackgroundWorkers.kt`、`core/storage/src/main/kotlin/com/zmail/core/storage/Entities.kt`、`Daos.kt` | 0.2.0-C | 1～1.5d |
| 0.2.0-E | P1 | 提案 | 备份格式决策与实现：`BackupCoordinator` 补齐单元测试；若决定扩展备份范围，设计 `ZMBK v2` 纳入 `mail_rules`、`trusted_image_senders` 与可选纯文本草稿，**保持兼容读取 `v1`**，仍明确排除邮件正文与大附件 | `core/backup/src/main/kotlin/com/zmail/core/backup/BackupModels.kt`、`BackupCrypto.kt`、`core/sync/src/main/kotlin/com/zmail/core/sync/BackupCoordinator.kt`、`core/sync/src/test/`（新增备份协调器测试） | 0.2.0-B | 1～1.5d |
| 0.2.0-F | P2 | 提案 | 核查并清理 Lint 12 项警告，检查 `app/proguard-rules.pro` 对新实体与序列化类的 R8 keep 规则 | `app/proguard-rules.pro`、对应告警模块 | 0.2.0-A..E | 0.5d |

### 4.3 版本 1.0：正式签名发布（建议 `versionCode = 100` 或 `4`）

**目标**：具备正式签名、可验证的升级链路、真实设备/服务商兼容矩阵与可回退发布流程。
**估时假设**：4～6 人日（不含外部账号审核）。

| ID | 优先级 | 状态 | 任务项 | 涉及源码路径 | 依赖 | 估时 |
| --- | --- | --- | --- | --- | --- | --- |
| 1.0-A | P0 | 提案 | 接入正式签名：通过环境变量/本地 `keystore.properties`（写入 `.gitignore`）注入 `signingConfigs.release`，**严禁提交 keystore 与口令**；启用构建校验禁止发布 debuggable 包 | `app/build.gradle.kts`、`.gitignore` | 0.2.0 完成 | 0.5～1d |
| 1.0-B | P0 | 提案 | 正式包 R8 回归与更新闭环：在真机验证签名后 Release APK 安装、冷启动、Tink 加解密、Room 升级、SAF 保存附件、HTTPS `version.json` 检查/下载/SHA-256 校验/签名比对安装（含降级与错签拦截） | `app/proguard-rules.pro`、`feature/settings/src/main/kotlin/com/zmail/feature/settings/AppUpdates.kt`、`docs/updates.md` | 1.0-A | 1～1.5d |
| 1.0-C | P0 | 提案 | 预览版 → 1.0 迁移引导与文档：发布说明明确「Debug 预览版无法覆盖正式版」，提供 `.zmailbak` 备份 → 卸载旧包 → 安装 1.0 → 恢复的步骤与草稿人工备份清单；如决定开发包使用 `.debug` 后缀，须在 `app/build.gradle.kts` `buildTypes.debug` 明确配置 | `app/build.gradle.kts`、`README.md`、`docs/updates.md` | 1.0-A | 0.5d |
| 1.0-D | P1 | 提案 | 实机与服务商矩阵回归：覆盖 Android 8/10/13/14+ 手机与实体平板；QQ/163/Outlook OAuth+Graph/Gmail/自定义 IMAP+SMTP 独立端口及代理场景；应用锁 + 生物识别；大字体与分屏 | 全局验收 | 1.0-B | 1.5～2d |
| 1.0-E | P1 | 提案 | 正式发布产物归档：生成 Release APK、SHA-256 校验文件、R8 `mapping.txt`（私有保存用于崩溃反混淆）、`version.json` 清单及 Git tag；复核 `REQUEST_INSTALL_PACKAGES`（如上商店则评估移除或提供 `store` flavor） | `app/src/main/AndroidManifest.xml`、`docs/updates.md` | 1.0-B..D | 0.5～1d |

---

## 5. 验收用例清单

> 说明：以下为待执行验收用例，当前**均未在本轮执行**。

| 编号 | 适用版本 | 场景 | 预期结果 |
| --- | --- | --- | --- |
| AC-01 | 0.1.1 | 账号库跨分页搜索 + 全选 + 取消搜索 | `selectionCandidates` 覆盖全部匹配 ID（非仅当前页）；修改搜索词自动清空选中态；按返回键退出多选 |
| AC-02 | 0.1.1 | 导出「完整格式（含密码/Token）」 | 弹窗强警示并要求确认；启用应用锁时先验证；自定义账号保留独立 `smtpHost/smtpPort`；Android 13+ 剪贴板预览被遮罩；`Logcat` 无明文凭据 |
| AC-03 | 0.1.1 | 写信异常提示与草稿保护 | 无主题/空正文/提及附件未添加时弹出确认；收件人非法格式阻断发送；切换或删除草稿弹二次确认；模拟写库失败时旧附件 blob 未被误删 |
| AC-04 | 0.1.1 | 阅读页删除与撤销 | 从阅读页删除返回收件箱后仍显示「撤销」Snackbar；点击撤销后邮件恢复且可见，不出现 Paging 残留空白行 |
| AC-05 | 0.1.1 | SAF 附件另存与异常文件名 | 含 `/\:*?"<>|` 或超长文件名附件能正常通过 `CreateDocument` 保存，取消或空间不足给出可读提示，多附件不互相覆盖缓存 |
| AC-06 | 0.2.0 | Room `3→4→5→6→7` 迁移 | 仪器测试校验无崩溃、表结构匹配 `7.json`、别名去重正确、旧 `temp_mailboxes.auth_token` 迁入密文后可正常拉信且库中无明文令牌 |
| AC-07 | 0.2.0 | SMTP `DATA` / Graph `sendMail` 超时与杀进程 | `dataTerminatorSent=true` 后断开或强杀重启，条目进入 `UNKNOWN`，自动队列永不重发；点击重发前弹出防重复投递确认 |
| AC-08 | 0.2.0 | 弱网入队与草稿一致性 | 入队时进程中止不会出现「草稿已删但队列无记录」；`mimeBlobKey` 丢失时手动重发明确报错而非静默失败 |
| AC-09 | 0.2.0 | 回写重试耗尽与后台同步 | `writeback_queue` 达重试上限后在维护页可见失败提示，不再静默消失；`P0SyncWorker` 超时或异常可按预期触发有限重试 |
| AC-10 | 0.2.0 | 备份兼容与边界 | `ZMBK v1` 旧备份可正常恢复（含密码/RT 时正确解密）；若上线 `v2`，规则/信任发件人/草稿边界与界面文案一致；删除账号确认清楚提示联动删除草稿 |
| AC-11 | 1.0 | Release 签名升级与防篡改 | 同签名更高 `versionCode` 平滑升级并保留数据；同版本、降级、错签、包名不符、SHA-256 不符均被 `UpdatePolicy` 拦截 |
| AC-12 | 1.0 | 预览版迁移演练 | 0.1.0 Debug → 导出 `.zmailbak` → 卸载 → 安装 1.0 Release → 恢复后分组/标签/账号/别名/代理完整，手动保留的草稿无遗失 |

---

## 6. Gradle 验证命令

Windows PowerShell 在仓库根目录执行（Linux/macOS 将 `.\gradlew.bat` 替换为 `./gradlew`）：

```powershell
# 1. Android 模块单元测试与 Lint（含 app/core:storage/core:sync/feature:*）
.\gradlew.bat testDebugUnitTest :app:lintDebug

# 2. 纯 Kotlin/JVM 模块单元测试（与 settings.gradle.kts 一致）
.\gradlew.bat :core:backup:test :core:model:test :core:network:test :core:otp:test :core:protocol-graph:test :core:protocol-imap:test :core:protocol-smtp:test

# 3. 定向验证工作区新增/改动测试（0.1.1 收口快速回归）
.\gradlew.bat :core:model:test :core:sync:testDebugUnitTest :feature:accounts:testDebugUnitTest :feature:composer:testDebugUnitTest :feature:reader:testDebugUnitTest

# 4. Debug 包构建
.\gradlew.bat :app:assembleDebug

# 5. Room 迁移仪器测试（需在 0.2.0 引入 room-testing 与 androidTest 并连接模拟器/真机后执行）
.\gradlew.bat :core:storage:connectedDebugAndroidTest

# 6. Release R8 构建（1.0 配置正式 signingConfigs 后产物即为已签名 APK）
.\gradlew.bat :app:assembleRelease
```

---

## 7. 发布阻断项与回退策略

### 7.1 发布阻断项（命中任一即禁止发布）

- **0.1.1 阻断**：单元测试或 `:app:lintDebug` 新增 Error；完整明文导出仍无高危确认或仍出现日志明文泄露；草稿写库失败导致附件提前丢失；工作区遗留未评审调试代码或密钥。
- **0.2.0 阻断**：`ZmailDatabase` 迁移测试失败或缺失对应 schema JSON（如 `7.json`）；`temp_mailboxes.auth_token` 仍明文落盘；`UNKNOWN` 发件态出现任何自动重发路径；入队事务中断导致草稿与发件记录双失。
- **1.0 阻断**：APK 仍为 Debug 签名或 `debuggable=true`；keystore/口令误入 Git；R8 混淆导致 Tink/Room/Serialization/Mime4j 运行时崩溃；`version.json` 或 SHA-256 校验失败；未明确告知预览版无法覆盖安装。

### 7.2 回退策略

- **0.1.1 回退**：未变更数据库 schema（仍为 Room v6），若发现严重回归，可紧急修复并发布 `0.1.2`（`versionCode = 3`）覆盖升级；**禁止**引导同签名降级安装 `0.1.0`（`UpdatePolicy` 拦截且 Android 默认禁止降级）。发布前保留工作区拆分提交标签以便快速 `git revert`。
- **0.2.0 回退**：因涉及 Room `v6→v7`（及可能的 `ZMBK v2`），数据库**不可逆降级**。回退原则为：
  1. 停止推送 `version.json`（保留上一个稳定清单或撤下新版），阻止未升级用户继续拉取；
  2. 针对已升级用户仅通过更高 `versionCode` 的热修包（保持 `v7` schema 兼容）修复；
  3. 备份工具保证新版可读取 `v1`，并在重大变更前提示用户导出 `.zmailbak`。
- **1.0 回退**：立即下线/冻结在线 `version.json` 更新源，保留旧版 `1.0` 归档与 `mapping.txt`；定位问题后以更高 `versionCode`（使用同一正式签名密钥）发布 `1.0.1` 覆盖修复。严禁更换签名密钥发布补丁。
