<div align="center">

# Mailtavi lite

**把主要邮箱放进一个收件箱，让所有备用账号井井有条。**

面向 Android 手机和平板的纯端侧多邮箱客户端 ·  本地加密存储 · 无中转服务器

<p>
  <a href="https://github.com/zzz281-cn/Mailtavi-lite/releases/tag/v0.5.7"><img alt="Release 0.5.7" src="https://img.shields.io/badge/release-0.5.7-237A57?style=flat-square"></a>
  <img alt="Android 8.0+" src="https://img.shields.io/badge/Android-8.0%2B-2563EB?style=flat-square">
  <img alt="Kotlin 2.1.21" src="https://img.shields.io/badge/Kotlin-2.1.21-7541CB?style=flat-square">
  <img alt="Jetpack Compose" src="https://img.shields.io/badge/UI-Jetpack%20Compose-1D4ED8?style=flat-square">
  <a href="https://github.com/zzz281-cn/Mailtavi-lite/releases/tag/v0.1.0-preview.1"><img alt="Legacy Preview" src="https://img.shields.io/badge/legacy%20preview-0.1.0--preview.1-64748B?style=flat-square"></a>
</p>

<p>
  <a href="#快速上手">快速上手</a> ·
  <a href="#057-新变化">0.5.7 新变化</a> ·
  <a href="#056-新变化">0.5.6 新变化</a> ·
  <a href="#界面预览">界面预览</a> ·
  <a href="#功能清单">功能清单</a> ·
  <a href="#隐私与备份">隐私与备份</a> ·
  <a href="#从源码构建">从源码构建</a> ·
  <a href="docs/updates.md">版本升级</a>
</p>

<br>

<img src="docs/images/hero-showcase.png" alt="Mailtavi lite 0.5.0 平板横屏三栏与手机验证码阅读预览" width="100%">

</div>

<br>

工作邮箱、个人邮箱、项目通知、订阅与备用号往往分散在好几个地方。**Mailtavi lite** 把常用邮箱设为 **P0 主要**，汇入同一条收件箱时间线。其余账号按 **P1 活跃 / P2 冷备** 分层归档，再用三级分组、彩色标签、搜索和独立代理管理。需要时随时能查到，平时也不会互相打扰。

手机上单手点开邮件、秒复制验证码；平板横屏与折叠屏自动切换多栏布局，一边浏览列表，一边沉浸阅读正文与附件。

## 为什么选择 Mailtavi lite

| | 特性 | 说明 |
| :---: | --- | --- |
| **📥** | **主要邮箱聚合，分层管理** | 收件箱可在「全部」「主要邮箱」「活跃邮箱」间切换。全部包含 P0 和 P1，后台周期同步仅拉取 P0。P2 冷备邮箱可从邮箱库单独打开。 |
| **📱** | **手机与平板自适应** | 依据当前窗口宽高与系统字体动态调整栏数，手机单栏轻量高效，平板横屏三栏并行浏览列表与正文。 |
| **🛡️** | **可靠发送，安全隔离** | 可配置发送前撤销窗口（关闭 / 5 / 10 / 30 秒，默认 5 秒）、退避重试与 `UNKNOWN` 重复投递保护；HTML 邮件禁脚本隔离渲染。 |
| **🔐** | **端侧优先，按需混合翻译** | 无中转服务器；Tink + Keystore 保护本地凭据，三级代理遵循 Fail-Closed 策略。`0.5.5` 新增本机离线 ML Kit 翻译（默认）与可选用户显式确认的 OpenAI 兼容 HTTPS AI 翻译（绝不自动上传）。 |
| **⬆️** | **应用内安全升级** | 默认从 GitHub Releases 检查新版，下载后校验 SHA-256、包名、签名证书和版本号，全部一致才会安装。 |

## 快速上手

**[下载 Mailtavi lite 0.5.7 正式版 APK](https://github.com/zzz281-cn/Mailtavi-lite/releases/download/v0.5.7/Mailtavi-lite-0.5.7.apk)** · [v0.5.7 发布说明](https://github.com/zzz281-cn/Mailtavi-lite/releases/tag/v0.5.7) · [SHA-256 校验文件](https://github.com/zzz281-cn/Mailtavi-lite/releases/download/v0.5.7/Mailtavi-lite-0.5.7.apk.sha256) · [全部版本](https://github.com/zzz281-cn/Mailtavi-lite/releases) · [自行构建](#从源码构建)

> [!IMPORTANT]
> **`0.5.7`（`versionCode = 12`）与 `0.5.0`–`0.5.6` 使用同一个正式签名证书，可以直接覆盖升级，本地数据会保留。** 本版本包含 Room `v10 → v11` 非破坏迁移（新增 Token 续期状态、脱敏刷新历史表与批量任务表，保留既有账号、邮件、加密凭据及自动续期选择；不支持降级，升级前建议导出 `.zmailbak` 备份）。旧预览版 [`v0.1.0-preview.1`](https://github.com/zzz281-cn/Mailtavi-lite/releases/tag/v0.1.0-preview.1) 使用 Android Debug 签名，无法直接覆盖安装；升级前请先导出 `.zmailbak` 并妥善保存正文、附件和草稿，再卸载旧版、安装 `0.5.7` 并恢复配置。因内置 ML Kit 多架构离线推理库，通用正式包体积约 **71.6 MB**。完整步骤见[版本升级与迁移指南](docs/updates.md)。

1. **添加邮箱**：打开「邮箱库」，点击右下角 `+` →「添加单个账号」，选择服务商并填入授权信息，测试连接通过后保存。
2. **设置主要账号**：把常用邮箱设为 **P0 主要**，回到「收件箱」下拉刷新即可统一收信。其他账号随时可以从邮箱库打开。
3. **试发一封邮件**：点击写信图标，确认发件账号与附件，点击发送后会进入撤销倒计时；发送状态与待回写任务可在「维护」中查看。
4. **按需配置隐私与同步**：在「设置」中调整外观主题、后台同步、通知权限、应用锁和外部图片加载策略。
5. **以后的升级**：在「设置 → 关于与升级 → 检查更新」中直接获取 GitHub 上的最新正式版，不需要再手动下载 APK。

## 0.5.7 新变化

- **收件箱与读信交互优化**：收件箱验证码胶囊新增复制成功/失败内联反馈与无障碍播报；筛选胶囊增强边框与选中语义并适配大字号；后台同步其他视图不再误触发当前列表刷新状态，新增可关闭的同步失败内联提示与重试入口。读信页优化紧凑竖屏布局预算与横屏/矮窗口工具收纳（`toolsInDetailsSlot`），重构翻译栏（原文/双语/译文分段切换、可展开设置面板、状态提示与翻译进度浮层）。
- **本地 Outlook OAuth 续期与 Room v10→v11 非破坏迁移**：保留既有账号、邮件、加密凭据、自动续期选择与历史锚点，新增最近尝试/成功/下次计划/连续失败/退避重试/需重授权字段（未知不伪造，90 天到期日为本地估算值），以及脱敏刷新历史表（180 天自动清理）与持久化批量任务表。
- **统一安全写回与可靠调度**：Graph/IMAP 同步、手动与后台续期共用 `OutlookSessionStore` 事务写回与同账号锁；未轮换成功不顺延 90 天估算到期日，失败不覆盖最近成功时间，429 遵守 `Retry-After` 冷却（手动重试亦遵守），明确失效停止自动重试。支持智能每日（默认提前 7 天，未知默认纳入可关）/固定周期/仅手动、时间段与严格 Wi-Fi/充电约束；**WorkManager 在系统 Doze / 省电限制下为最佳努力调度而非精确定时**。
- **持久化批量任务与 Token 管理独立页**：不增加底栏 Tab，从「维护 → Token 管理」进入，支持临期/全量/选中/单个/仅重试失败，分批限并发、`active_key` 原子去重、`run_epoch` 防旧任务覆盖、暂停/继续/取消与进程中断续跑（不通过 Intent/WorkData 传递大账号数组）；提供 7/30/90/180 天脱敏历史统计趋势、策略设置及平板横屏双栏布局。邮箱库新增多选续期、开关自动续期、授权状态徽章、临期/需重授权/未知到期筛选与失败重试。详见 [0.5.7 回归报告](docs/0.5.7-regression.md)。
- **验证范围说明**：相关验证均基于合成数据与本机模拟 OAuth 服务，**未做真实微软账号长时在线验证，也不涉及 Android 17 闪退修复声明**。

## 0.5.6 新变化

- **多语言本地验证码识别与评分内核（零 AI、不上传正文）**：覆盖 **32 种语言**（简体与繁体中文合算一种）虚构样例词库，强化韩文（如数字在前的登录主题、`인증 코드`/`인증번호`）及其他语种验证码识别；保留前导零，支持 4–8 位数、常见字母数字混合、严格纯大写字母、`G-` 前缀、空格/连字符分组、零宽字符、全角及 Unicode 十进制数字、长邮件尾部扫描；降低引用历史、转发与过期旧码权重，并抑制优惠/订单/物流/电话/链接参数/金额/日期/账户尾号及子串误判（如 `Hotpot` 误含 `otp`）。
- **HTML 隐藏节点防诱饵泄漏**：剥离 `display:none`/`visibility:hidden`/`opacity:0`/`font-size:0`/隐藏 CSS 选择器/闭合 `<details>`/注释/脚本等非可见节点；仅含隐藏内容的 HTML **不再**回退到派生纯文本或预览重新引入诱饵，并避免无关联标签间数字误拼；`HtmlSanitizer` 派生 `plainText` 同步仅提取可见文本。
- **全链路统一取值与可恢复本地历史补识别**：贯通收件箱（含单邮箱）、详情、通知、验证码筛选、规则与临时邮箱统一读取存储值，避免每次滚动重复高成本解析；正文加载与旧缓存修正时更新存储值，预览不覆盖已有正文；升级后在后台分批本地补识别历史邮件（含旧误报、有正文与无正文主题/预览），支持版本检查点断点续跑与并发条件更新保护，**零额外联网、零新增通知、零自动转发或规则重复触发**。
- **同步回顶体验修复**：点击刷新/下拉刷新与同步完成后立即回到列表顶部，并跟随延迟插入的新邮件头部（用户开始滑动即让出控制权）。
- **验证范围说明**：全部新增测试与模拟器验证均基于虚构/合成邮件与本机回环模拟服务，**不代表真实邮箱服务商线上全覆盖或真实命中率**。详见 [0.5.6 回归报告](docs/0.5.6-regression.md)。

## 0.5.5 新变化

- **阅读页双引擎混合翻译栏（不改写信/发件流程）**：标题与正文附近新增紧凑翻译栏，自动本机识别源语言并支持手动切换源/目标语言（默认简体中文）与引擎；支持「原文 / 译文 / 逐段双语对照」（宽屏双语左右分栏）及主题翻译，译文以安全纯文本展示，保留隔离原文 WebView、附件、链接和远图策略。
- **默认本机离线 ML Kit 翻译**：内置 `com.google.mlkit:translate:17.0.3` 与 `com.google.mlkit:language-id:17.0.6`，语言包需用户手动下载/删除（29 种语言）并支持离线断网复用，缺包或离线失败绝不自动下载或转云端。通过分段保护机制确保链接、邮箱、验证码和订单号原样保留。相关界面已标注「由 Google 翻译提供支持 · ML Kit 本机离线模型」。
- **可选 OpenAI 兼容 HTTPS AI 翻译**：支持自定义 HTTPS Base URL、模型、固定文本「Hello」连接测试；遵循全局代理并禁用明文 HTTP 与重定向。API Key 使用 Tink AEAD **按规范化接口地址 AAD 绑定加密**，更改域名、端口或路径时自动拒绝复用并清空未保存草稿密钥。首次发送前弹出明确授权确认（「取消 / 仅本次 / 记住并翻译」），自动触发严格禁止走 AI，支持单账号禁云开关与分块间实时复核。
- **设置 → 语言与翻译**：集中管理目标语言、显示模式、翻译主题、翻译栏开关、离线自动翻译（默认关闭）、忽略语言、离线语言包、AI 配置、账号云端权限与限量内存 LRU 缓存（48 条 / 400k 字符）清理。
- **侧栏精简**：移除侧边栏中逐个展开的邮箱地址列表，保留「收件箱」与「账号分组」，切换视角更清爽。

完整测试与安全复核记录见 [0.5.5 回归报告](docs/0.5.5-regression.md)。

## 0.5.4 新变化

- **下载与重试**　下载按钮移到更新说明上方，长说明可以展开。下载时可查看进度和文件大小，取消或中断后可以重新下载。
- **更新源**　默认 GitHub API 明确限流时自动查询本仓库的正式发布页。此功能从安装 0.5.4 后生效。
- **安装包校验**　在线更新必须取得有效的 SHA-256 校验值。文件不完整、包名或签名不匹配、版本号未提高时会停止安装。

## 0.5.3 新变化

- **同步、写回与发件内核重构**：新增 `RefreshScheduler`、`FolderHeaderStore`、`WritebackStore`、`OutboxDelivery` 与 `OutlookSessionStore`；支持 IMAP `STATUS` 快速跳过、`UIDVALIDITY` 校验、单封与批量删除 5 秒按队列行撤销、SMTP 流式发件、Graph `429` 冷却退避与 `502/504` 防重发保护；编辑其他字段不再覆盖后台已轮换凭据。详情见[同步与发件设计](docs/mail-sync.md)。
- **大邮件量分页、中文搜索与 Room v10**：新增 `index_messages_unread_mailbox` 复合索引与单次概览统计 `observeInboxOverview`；`MessagePageSource` 支持 2 万封级列表分页与删除重载；修复中文单字在双字词末尾的检索漏召回，邮箱库搜索增加 250ms 防抖。
- **手机阅读、大字号与切页体验**：重构 `ReaderLayout`、`MailBodyView` 与 `MailTypography`，兼容 Android 14+ 非线性大字号缩放、WebView 慢载提示与失效重载；`HomeTabs` 仅测量渲染当前页并保留 5 秒最近访问状态，切页更流畅。
- **HTTPS 代理安全、应用锁与缓存治理**：新增独立 `HTTPS` 代理协议（先校验证书和主机名再建连，绝不降级）；应用锁支持后台单调时钟超时与解锁后延后处理通知/OAuth 回调；`BlobEviction` 调低配额立即回收并保护主要邮箱/草稿/发件队列，`MailAttachmentProvider` 仅授予单附件临时只读权限。

完整说明见 [v0.5.3 发布页](https://github.com/zzz281-cn/Mailtavi-lite/releases/tag/v0.5.3)。

### 支持的邮箱接入

| 账号类型 | 接入方式 | 准备工作 |
| --- | --- | --- |
| QQ、Foxmail、网易 163 / 126 / Yeah 等 | 内置 IMAP / SMTP 参数 | 在服务商端开启所需协议，按提示使用客户端授权码 |
| Outlook / Hotmail | Microsoft OAuth、Graph、IMAP XOAUTH2 | 支持浏览器授权；组织账号还需满足租户访问策略 |
| Gmail、iCloud、Yahoo、Zoho、Fastmail 等 | 服务商预设 | 按服务商要求准备应用专用密码或其他受支持的凭据 |
| 企业邮箱、自建服务器 | 企业预设、自定义 IMAP / SMTP | 向管理员确认主机名、端口、加密方式及发信权限 |

<details>
<summary>批量导入格式与示例</summary>

在「邮箱库 → 批量导入账号」中每行填写一个账号，字段之间用四个半角连字符 `----` 分隔（也支持常见分隔符）。以下均为虚构示例：

```text
alice@example.invalid----APP_PASSWORD
bob@example.invalid----APP_PASSWORD----imap.example.invalid----993
team@example.invalid----APP_PASSWORD----imap.example.invalid----993----smtp.example.invalid----465
```

Outlook 导入还支持 `邮箱----密码----client_id----refresh_token` 及最后两个字段互换的格式。建议先导入一条测试；导入文本包含登录凭据，切勿粘贴到公开 Issue 或提交到 Git。

</details>

## 界面预览

以下画面采集自 Android 14 模拟器上的 `0.5.0` 版本，后续版本的分组管理和弹窗样式有所调整（演示账号与邮件均为虚构 `.demo` 数据），经去底栏与设备框编排展示：

<p align="center">
  <img src="docs/images/mobile-showcase.png" alt="手机端主要收件箱、验证码识别阅读与发送前撤销预览" width="100%">
</p>

<p align="center">
  <img src="docs/images/tablet-accounts-dark.png" alt="平板横屏深色模式多账号分层管理" width="100%">
</p>

<p align="center">
  <img src="docs/images/settings-showcase.png" alt="本地加密、三级代理、加密备份与设置首页预览" width="100%">
</p>

### 交互演示（0.5.3）

| 邮箱库：标签、分组、菜单与资料编辑 | 设置：三级代理（含 HTTPS）与并发限流 |
| :---: | :---: |
| <img src="docs/images/demo-accounts.gif" alt="Mailtavi lite 0.5.3 邮箱库标签与分组管理演示" width="290"> | <img src="docs/images/demo-network.gif" alt="Mailtavi lite 0.5.3 网络与代理设置演示" width="290"> |

## 功能清单

| 模块 | 核心能力 |
| --- | --- |
| **收件箱** | 聚合 P0 和 P1 邮件，可切换层级、单个邮箱或分组。支持搜索主题、发件人与正文关键词（含中文单字召回），快速筛选未读、验证码与星标，支持 5 秒撤销删除 |
| **阅读** | 同会话切换、发件详情与附件预览；自动识别验证码一键复制；安全隔离 HTML 正文，支持可信图片发件人/域名白名单；`0.5.5` 新增混合翻译栏（离线 ML Kit / 可选 HTTPS AI）与双语对照 |
| **写信** | 切换发件账号，收件人建议，抄送与附件管理，本地自动保存草稿；可配置发送前撤销窗口（关闭 / 5 / 10 / 30 秒，默认 5 秒） |
| **邮箱库** | P0 主要 / P1 活跃 / P2 冷备分层管理；三级父子分组和代理继承，彩色标签，别名、标签和备注在同一面板编辑；批量同步、改分层、移分组、打标签和配置代理 |
| **维护** | 巡检授权状态、刷新 Outlook Token、查看发件队列退避重试与待回写任务 |
| **规则引擎** | 纯本地规则（零 AI），按账号、发件人、主题或验证码触发 Telegram、Webhook 或防循环自动转发 |
| **临时邮箱** | 内置接入 GPTMail、DuckMail 或自建 Cloudflare Temp Email Worker，一键生成地址并自动提取验证码 |
| **外观与偏好** | 浅色（Porcelain）、深色（Obsidian）与跟随系统主题；多档正文字号与远程图片策略 |
| **网络与备份** | 账号 / 分组 / 全局三级 Fail-Closed 代理（含独立 `HTTPS` 代理证书校验），缓存配额管理；本地 `.zmailbak` 与 WebDAV 加密备份恢复 |
| **应用锁与更新** | 生物识别 + PBKDF2-SHA256 PIN 码锁定与防截屏保护；默认从 GitHub Releases 应用内升级（校验 SHA-256、包名、签名和版本），也支持自定义 HTTPS 清单和本地 APK 安装 |

### 常见问题

<details>
<summary><b>为什么添加了邮箱，收件箱还是空的？</b></summary>

先切换到「全部」并检查未读、星标等筛选条件。P2 冷备邮箱请从邮箱库单独打开。若刷新仍为空，请检查邮箱是否已停用，或到维护页查看授权和连接错误。

</details>

<details>
<summary><b>应用内「检查更新」连接的是哪里？</b></summary>

更新源留空时，应用只会在你点击「检查更新」时访问 GitHub Releases 的 `releases/latest` 接口，不会在后台自动联网。下载的安装包会校验 SHA-256、包名、签名证书和版本号，全部一致才会交给系统安装。请求遵循全局代理设置。如需自建更新源，参见[版本发布与升级指南](docs/updates.md)。

</details>

<details>
<summary><b>发送结果不确定（<code>UNKNOWN</code>），应该立刻重发吗？</b></summary>

请先核对「维护」中的发件队列、服务商的「已发送」文件夹以及收件端。服务器接收邮件后若网络中断，客户端可能无法确认最终状态，盲目重发会导致重复投递。

</details>

<details>
<summary><b>后台新邮件为什么没有即时推送？</b></summary>

请检查后台同步开关、系统通知权限以及电池优化限制。周期同步受 Android 调度、网络与省电策略影响，不保证毫秒级即时送达。

</details>

## 隐私与备份

- **本地数据保护**：使用 Room v10（`0.5.3` 起）存储结构化数据，使用 Android Keystore + Tink 保护账号凭据、邮件规则密钥和临时邮箱令牌。正文和附件缓存在应用私有目录，支持生物识别和 PIN 应用锁。
- **远程内容防护**：默认拦截外部追踪图片，仅对用户允许或加入白名单的发件人/域名经代理加载。
- **外发边界提示**：启用 Telegram / Webhook 规则推送、自动转发或第三方临时邮箱时，相关内容会按配置发往目标服务，请先用非敏感邮件测试。
- **备份范围边界**：`.zmailbak`（`0.3.0` 起使用 `ZMBK v2`，向下兼容读取 `v1`）包含分组、标签、账号配置与别名（可选含密码及 Refresh Token）、可信图片发件人、规则（可选含密钥）与**纯文本草稿**；**不含邮件正文、附件（含草稿附件）、发件/回写队列及临时邮箱**。
- **备份加密强度**：采用 PBKDF2-HMAC-SHA256 密钥派生 + AES-256-GCM 认证加密；建议使用独立长口令并妥善保存，WebDAV 优先使用 HTTPS。

## 从源码构建

环境要求：**JDK 17**、**Android SDK Platform 35**、**Build Tools 35.0.0**。最低支持 **Android 8.0（API 26）**，应用标识保持为 `com.zmail.app` 以兼容原有安装。

```bash
git clone https://github.com/zzz281-cn/Mailtavi-lite.git
cd Mailtavi-lite
./gradlew :app:assembleDebug
```

- Windows PowerShell 下运行 `.\gradlew.bat :app:assembleDebug`（如未检测到 SDK，请设置 `ANDROID_HOME` 或在 `local.properties` 填写 `sdk.dir`）。
- 调试包路径：`app/build/outputs/apk/debug/app-debug.apk`；连接测试设备后可执行 `adb install -r app/build/outputs/apk/debug/app-debug.apk`。
- 执行 `./gradlew :app:assembleRelease` 可生成默认未签名的 R8 Release APK；正式分发请通过外置配置签名，切勿将密钥提交至仓库。

### 验证与测试

0.5.3 的刷新调度、收件箱分页、中文搜索、手机阅读、缓存回收和队列恢复见[同步与发件设计](docs/mail-sync.md)。配置 HTTPS 代理时请使用与证书匹配的主机名，应用会在发送代理认证信息前校验证书。

```bash
./gradlew testDebugUnitTest :app:lintDebug
./gradlew :core:backup:test :core:model:test :core:network:test :core:otp:test :core:protocol-graph:test :core:protocol-imap:test :core:protocol-smtp:test
```

设备测试使用独立测试包和虚构数据。连接带系统 WebView 的 Android 模拟器后，可以验证数据库升级、侧栏返回、2 万封邮件的分页与删除、附件只读授权、弱网重试、SMTP 与 IMAP 回环收发，以及阅读页面失效后的重新加载。

本地数据库从 v9 升级到 v10 时会为未读统计增加索引，首次打开耗时取决于本地邮件量。旧版无法直接打开升级后的数据库，测试前请先备份。

```bash
./gradlew :core:storage:connectedDebugAndroidTest :core:sync:connectedDebugAndroidTest :feature:inbox:connectedDebugAndroidTest :feature:reader:connectedDebugAndroidTest
```

- **`0.5.7`（`versionCode = 12`）**：涉及模块的 **196 项单元测试**（46 套件，0 失败 / 0 错误 / 0 跳过）、`:app:lintDebug` 与 `:app:lintVitalRelease`、以及 API 34 只读模拟器仪器测试（含 Room `v10→v11` 迁移、并发去重、`run_epoch` 守卫、429 冷却、进程恢复与 UI 取消、本地回环假 OAuth 复验）通过；开启 R8 的正式签名 Release APK（v2/v3）与 `0.5.6` 同证书签名比对、`apksigner` / `zipalign` / `aapt2` 校验通过。详见[0.5.7 回归报告](docs/0.5.7-regression.md)（未做真实微软账号长时在线验证）。
- **`0.5.6`（`versionCode = 11`）**：**298 项单元测试**（68 套件，含 91/91 基线样例与 32 语种合成正反例）、**57 项 API 34 只读模拟器仪器测试**（含真实 `ServerSocket` 回环规则监听零外发与 `MailboxDrawerTest` 回顶延迟插入）全部通过；`:app:lintDebug` **0 错误、0 致命、0 非依赖版本类警告**；端到端合成验收完成（保留初始、最终与筛选收尾三份独立 JSON 及截图）；开启 R8 的正式签名 Release APK（v2/v3）构建及 `apksigner` / `zipalign` / `aapt2` 校验通过。详见[0.5.6 回归报告](docs/0.5.6-regression.md)（验证均基于合成邮件，不代表真实服务商全覆盖）。
- **`0.5.5`（`versionCode = 10`）**：**283 项单元测试**（65 套件，0 失败 / 0 错误 / 0 跳过）、**53 项 API 34 只读模拟器仪器测试**（含真实 Tink Keystore 端点绑定加密与真实 ML Kit 端侧冒烟测试）全部通过；`:app:lintDebug` **0 错误、0 非依赖版本类警告**；端到端三轮独立复测通过（含离线断网翻译与端点变更密钥防复用 9/9）；开启 R8 的正式签名 Release APK 构建及 `apksigner` / `zipalign` / `aapt2` 校验通过。详见[0.5.5 回归报告](docs/0.5.5-regression.md)。
- **`0.5.3`（`versionCode = 8`）**：**261 项单元测试**（62 套件）全部通过（0 失败 / 0 错误 / 0 跳过）；`:app:lintDebug` **`No issues found.`（0 错误 / 0 警告）**；Debug 与开启 R8 的正式签名 Release APK 构建及 `apksigner` / `zipalign` / `aapt2` 校验均通过。
- **`0.5.2`（`versionCode = 7`）**：**176 项单元测试**（37 套件，含 GitHub Releases 解析、重定向校验与 `.sha256` 回退测试）全部通过；`:app:lintDebug` **0 错误 / 0 警告**；Debug 与 R8 Release 构建及正式签名校验通过。
- **`0.5.0`（`versionCode = 5`）**：**153 项单元测试**（32 套件，含 `UndoSendGuardTest` 确定性竞态测试）、**13 项 API 34 只读模拟器仪器测试**（覆盖 Room `v7→8` / `1→8` 迁移与 FTS4、`OutboxDaoBackoffTest`、`OutboxStartupRecoveryTest`、`BackupCoordinator` 往返与 `v1` 兼容、真实 `TinkCredentialVault` + Keystore）全部通过；`:app:lintDebug` **0 错误 / 0 警告**；Debug 与 R8 Release 构建通过。详见[0.5.0 回归报告](docs/0.5.0-regression.md)。
- **历史验证记录**：[0.4.0 回归报告](docs/0.4.0-regression.md)（152 单测 / 11 仪器测试）· [0.3.0 回归报告](docs/0.3.0-regression.md)（145 单测 / 8 仪器测试）· `0.1.0`（111 单测）。实体平板、真实邮箱服务商账号与深度休眠后台唤醒仍待更多实机反馈。

### 工程结构

| 路径 | 职责 |
| --- | --- |
| [`app`](app) | 应用入口、导航、应用锁与自适应窗口布局 |
| [`feature`](feature) | 收件箱、阅读、写信、邮箱库、维护、设置六个功能模块 |
| [`core/designsystem`](core/designsystem) | Compose 主题（Porcelain & Obsidian）、通用组件与分栏规则 |
| [`core/model`](core/model) · [`core/otp`](core/otp) | 邮箱预设、批量导入解析、登录诊断与验证码识别 |
| [`IMAP`](core/protocol-imap) · [`SMTP`](core/protocol-smtp) · [`Graph`](core/protocol-graph) | 收发协议实现、邮件解析与 Microsoft OAuth 授权 |
| [`core/sync`](core/sync) · [`core/network`](core/network) | 同步调度、发件队列与退避恢复、规则引擎、三级代理 |
| [`core/storage`](core/storage) · [`core/security`](core/security) · [`core/backup`](core/backup) | Room 数据库、偏好设置、Tink 加密与备份恢复 |

## 更新与反馈

从 `0.5.2` 起，应用默认从本仓库的 GitHub Releases 检查更新。只有你点击「检查更新」时才会联网，安装前会校验 SHA-256、包名、签名证书和版本号。也可以按[版本发布与升级指南](docs/updates.md)填写自建的 HTTPS 清单，或者在设置中选择本地 APK 手动升级。

欢迎通过 [Issues](https://github.com/zzz281-cn/Mailtavi-lite/issues) 反馈问题或建议。提交时请附带应用版本、Android 版本、设备/窗口尺寸、复现步骤以及预期与实际结果；涉及连接排查时只需说明服务商与协议类型，**请务必遮盖邮箱地址、正文、验证码、Token 与代理信息**。
