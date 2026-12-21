package com.zmail.core.model

enum class ProviderCategory(val displayName: String) {
    CN_PERSONAL("国内个人"),
    INTERNATIONAL("国际主流"),
    ENTERPRISE_CUSTOM("企业与自建")
}

enum class ProviderPreset(
    val id: String,
    val displayName: String,
    val category: ProviderCategory,
    val domains: Set<String>,
    val imapHost: String,
    val imapPort: Int,
    val imapUseTls: Boolean,
    val smtpHost: String,
    val smtpPort: Int,
    val smtpUseTls: Boolean,
    val requiresImapId: Boolean = false,
    val supportsOAuth2: Boolean = false,
    val ignoresPartialBodyRange: Boolean = false,
    val omitsEmptySearchLine: Boolean = false,
    val credentialLabel: String = "密码 / 授权码",
    val stripCredentialSpaces: Boolean = false,
    val setupHint: String = "",
    val setupSteps: List<String> = emptyList()
) {
    // ── 国内个人 ──────────────────────────────────────────────────────────────
    QQ(
        id = "qq",
        displayName = "QQ 邮箱",
        category = ProviderCategory.CN_PERSONAL,
        domains = setOf("qq.com"),
        imapHost = "imap.qq.com",
        imapPort = 993,
        imapUseTls = true,
        smtpHost = "smtp.qq.com",
        smtpPort = 465,
        smtpUseTls = true,
        ignoresPartialBodyRange = true,
        credentialLabel = "16 位客户端授权码",
        stripCredentialSpaces = true,
        setupHint = "请使用 QQ 邮箱 16 位授权码登录（非 QQ 密码）",
        setupSteps = listOf(
            "网页登录 QQ 邮箱 → 设置 → 账号 → POP3/IMAP/SMTP/Exchange 服务",
            "开启「IMAP/SMTP 服务」并按提示发送短信验证",
            "复制生成的 16 位授权码填入下方（自动忽略空格）"
        )
    ),
    FOXMAIL(
        id = "foxmail",
        displayName = "Foxmail",
        category = ProviderCategory.CN_PERSONAL,
        domains = setOf("foxmail.com"),
        imapHost = "imap.qq.com",
        imapPort = 993,
        imapUseTls = true,
        smtpHost = "smtp.qq.com",
        smtpPort = 465,
        smtpUseTls = true,
        ignoresPartialBodyRange = true,
        credentialLabel = "16 位客户端授权码",
        stripCredentialSpaces = true,
        setupHint = "请使用 QQ/Foxmail 16 位授权码登录",
        setupSteps = listOf(
            "Foxmail 邮箱与 QQ 邮箱共用腾讯服务器，登录网页版 QQ 邮箱",
            "在 设置 → 账号 中开启「IMAP/SMTP 服务」",
            "将生成的 16 位授权码粘贴到下方"
        )
    ),
    NETEASE_163(
        id = "163",
        displayName = "网易 163",
        category = ProviderCategory.CN_PERSONAL,
        domains = setOf("163.com"),
        imapHost = "imap.163.com",
        imapPort = 993,
        imapUseTls = true,
        smtpHost = "smtp.163.com",
        smtpPort = 465,
        smtpUseTls = true,
        requiresImapId = true,
        credentialLabel = "网易客户端授权码",
        stripCredentialSpaces = true,
        setupHint = "请使用网易邮箱客户端授权码，Mailtavi lite 会自动发送 IMAP ID",
        setupSteps = listOf(
            "登录网页版 163 邮箱 → 设置 → POP3/SMTP/IMAP",
            "开启「IMAP/SMTP 服务」并新增客户端授权密码",
            "填入授权密码即可，Mailtavi lite 登录时会自动完成 IMAP ID 声明"
        )
    ),
    NETEASE_126(
        id = "126",
        displayName = "网易 126",
        category = ProviderCategory.CN_PERSONAL,
        domains = setOf("126.com"),
        imapHost = "imap.126.com",
        imapPort = 993,
        imapUseTls = true,
        smtpHost = "smtp.126.com",
        smtpPort = 465,
        smtpUseTls = true,
        requiresImapId = true,
        credentialLabel = "网易客户端授权码",
        stripCredentialSpaces = true,
        setupHint = "请使用网易邮箱客户端授权码，Mailtavi lite 会自动发送 IMAP ID",
        setupSteps = listOf(
            "登录网页版 126 邮箱 → 设置 → POP3/SMTP/IMAP",
            "开启「IMAP/SMTP 服务」并生成客户端授权密码",
            "将授权密码填入下方即可连接"
        )
    ),
    NETEASE_YEAH(
        id = "yeah",
        displayName = "Yeah.net",
        category = ProviderCategory.CN_PERSONAL,
        domains = setOf("yeah.net"),
        imapHost = "imap.yeah.net",
        imapPort = 993,
        imapUseTls = true,
        smtpHost = "smtp.yeah.net",
        smtpPort = 465,
        smtpUseTls = true,
        requiresImapId = true,
        credentialLabel = "网易客户端授权码",
        stripCredentialSpaces = true,
        setupHint = "请使用网易邮箱客户端授权码，Mailtavi lite 会自动发送 IMAP ID",
        setupSteps = listOf(
            "登录网页版 Yeah.net 邮箱 → 设置 → POP3/SMTP/IMAP",
            "开启「IMAP/SMTP 服务」并新增客户端授权密码",
            "粘贴授权密码后点击测试连接确认"
        )
    ),
    MAIL_139(
        id = "139",
        displayName = "139 邮箱",
        category = ProviderCategory.CN_PERSONAL,
        domains = setOf("139.com"),
        imapHost = "imap.139.com",
        imapPort = 993,
        imapUseTls = true,
        smtpHost = "smtp.139.com",
        smtpPort = 465,
        smtpUseTls = true,
        credentialLabel = "139 客户端授权码",
        stripCredentialSpaces = true,
        setupHint = "请使用 139 邮箱客户端授权码登录",
        setupSteps = listOf(
            "登录网页版 139 邮箱 → 设置 → 客户端设置 / POP3/IMAP",
            "开启「IMAP/SMTP」并完成短信验证生成授权码",
            "使用完整邮箱地址（含 @139.com）和授权码登录"
        )
    ),
    MAIL_189(
        id = "189",
        displayName = "189 天翼邮箱",
        category = ProviderCategory.CN_PERSONAL,
        domains = setOf("189.cn"),
        imapHost = "imap.189.cn",
        imapPort = 993,
        imapUseTls = true,
        smtpHost = "smtp.189.cn",
        smtpPort = 465,
        smtpUseTls = true,
        credentialLabel = "189 客户端授权码",
        stripCredentialSpaces = true,
        setupHint = "请使用天翼 189 邮箱客户端授权码登录",
        setupSteps = listOf(
            "登录网页版 189 邮箱 → 设置 → 安全设置 → 客户端授权码",
            "开启「POP3/IMAP/SMTP」服务并生成授权码",
            "将授权码填入下方（自动忽略多余空格）"
        )
    ),
    SINA(
        id = "sina",
        displayName = "新浪邮箱",
        category = ProviderCategory.CN_PERSONAL,
        domains = setOf("sina.com", "sina.cn"),
        imapHost = "imap.sina.com",
        imapPort = 993,
        imapUseTls = true,
        smtpHost = "smtp.sina.com",
        smtpPort = 465,
        smtpUseTls = true,
        credentialLabel = "新浪客户端授权码",
        stripCredentialSpaces = true,
        setupHint = "请使用新浪邮箱客户端授权码登录（非网页登录密码）",
        setupSteps = listOf(
            "登录网页版新浪邮箱 → 设置 → 帐户 → POP/IMAP/SMTP",
            "开启「IMAP/SMTP 服务」并生成客户端授权码",
            "将授权码粘贴到下方即可"
        )
    ),
    ALIMAIL(
        id = "alimail",
        displayName = "阿里邮箱",
        category = ProviderCategory.CN_PERSONAL,
        domains = setOf("aliyun.com"),
        imapHost = "imap.aliyun.com",
        imapPort = 993,
        imapUseTls = true,
        smtpHost = "smtp.aliyun.com",
        smtpPort = 465,
        smtpUseTls = true,
        credentialLabel = "登录密码 / 三方客户端密码",
        setupHint = "个人阿里云邮箱可使用登录密码或三方客户端密码",
        setupSteps = listOf(
            "登录网页版阿里云邮箱 → 设置 → 账户与安全",
            "如已开启二次验证，请生成「三方客户端安全密码」",
            "填入邮箱地址与密码（或安全密码）后测试连接"
        )
    ),
    SOHU(
        id = "sohu",
        displayName = "搜狐邮箱",
        category = ProviderCategory.CN_PERSONAL,
        domains = setOf("sohu.com"),
        imapHost = "imap.sohu.com",
        imapPort = 993,
        imapUseTls = true,
        smtpHost = "smtp.sohu.com",
        smtpPort = 465,
        smtpUseTls = true,
        credentialLabel = "搜狐客户端独立密码",
        stripCredentialSpaces = true,
        setupHint = "请在搜狐邮箱设置中开启 IMAP/SMTP 并生成独立密码",
        setupSteps = listOf(
            "登录网页版搜狐邮箱 → 设置 → POP3/IMAP/SMTP",
            "开启「IMAP/SMTP 服务」并按提示生成客户端独立密码",
            "将独立密码粘贴到下方后点击测试连接"
        )
    ),

    // ── 国际主流 ──────────────────────────────────────────────────────────────
    OUTLOOK(
        id = "outlook",
        displayName = "Outlook / Hotmail",
        category = ProviderCategory.INTERNATIONAL,
        domains = setOf(
            "outlook.com", "hotmail.com", "live.com", "msn.com",
            "outlook.jp", "outlook.cn", "hotmail.co.uk", "hotmail.fr", "live.cn"
        ),
        imapHost = "outlook.office365.com",
        imapPort = 993,
        imapUseTls = true,
        smtpHost = "smtp.office365.com",
        smtpPort = 587,
        smtpUseTls = false,
        supportsOAuth2 = true,
        credentialLabel = "OAuth2 Refresh Token",
        setupHint = "微软个人邮箱已停用基础密码，请使用 Refresh Token 或浏览器 OAuth 授权",
        setupSteps = listOf(
            "方式一：直接粘贴 Refresh Token 与 Client ID（支持整行粘贴 email----pw----uuid----rt 自动拆解）",
            "方式二：切换「浏览器 OAuth 授权」通过系统 Chrome Custom Tabs + PKCE 安全登录",
            "Mailtavi lite 默认优先 Graph API，失败时自动回退 IMAP XOAUTH2"
        )
    ),
    GMAIL(
        id = "gmail",
        displayName = "Gmail",
        category = ProviderCategory.INTERNATIONAL,
        domains = setOf("gmail.com", "googlemail.com"),
        imapHost = "imap.gmail.com",
        imapPort = 993,
        imapUseTls = true,
        smtpHost = "smtp.gmail.com",
        smtpPort = 465,
        smtpUseTls = true,
        supportsOAuth2 = true,
        credentialLabel = "16 位应用专用密码",
        stripCredentialSpaces = true,
        setupHint = "请开启两步验证并使用 Google 16 位应用专用密码（需代理直连）",
        setupSteps = listOf(
            "打开 Google 账号 → 安全性 → 开启「两步验证」",
            "在两步验证页面底部创建「应用专用密码」并复制 16 位字符",
            "如所在网络无法直连 Google，请在高级设置中配置 SOCKS5/HTTP 代理"
        )
    ),
    ICLOUD(
        id = "icloud",
        displayName = "iCloud Mail",
        category = ProviderCategory.INTERNATIONAL,
        domains = setOf("icloud.com", "me.com", "mac.com"),
        imapHost = "imap.mail.me.com",
        imapPort = 993,
        imapUseTls = true,
        smtpHost = "smtp.mail.me.com",
        smtpPort = 587,
        smtpUseTls = false,
        omitsEmptySearchLine = true,
        credentialLabel = "Apple App 专用密码",
        setupHint = "请在 Apple ID 安全设置中生成 App 专用密码",
        setupSteps = listOf(
            "访问 account.apple.com 并开启双重认证",
            "进入「登录和安全」→「App 专用密码」生成专属密码",
            "使用完整 iCloud 邮箱与 App 专用密码（SMTP 走 587 STARTTLS）"
        )
    ),
    YAHOO(
        id = "yahoo",
        displayName = "Yahoo Mail",
        category = ProviderCategory.INTERNATIONAL,
        domains = setOf("yahoo.com", "ymail.com", "yahoo.co.jp", "yahoo.co.uk"),
        imapHost = "imap.mail.yahoo.com",
        imapPort = 993,
        imapUseTls = true,
        smtpHost = "smtp.mail.yahoo.com",
        smtpPort = 465,
        smtpUseTls = true,
        credentialLabel = "Yahoo 应用密码",
        stripCredentialSpaces = true,
        setupHint = "请在 Yahoo 账号安全设置中生成应用密码（通常需代理）",
        setupSteps = listOf(
            "登录 Yahoo 账号安全设置 → 生成应用密码（App password）",
            "粘贴生成的应用密码（自动去除空格）",
            "若网络受限，可在高级设置中配置独立代理或继承全局代理"
        )
    ),
    ZOHO(
        id = "zoho",
        displayName = "Zoho Mail",
        category = ProviderCategory.INTERNATIONAL,
        domains = setOf("zoho.com", "zohomail.com", "zoho.com.cn"),
        imapHost = "imap.zoho.com",
        imapPort = 993,
        imapUseTls = true,
        smtpHost = "smtp.zoho.com",
        smtpPort = 465,
        smtpUseTls = true,
        credentialLabel = "应用专用密码 / 登录密码",
        setupHint = "支持国际版 zoho.com 与中国版 zoho.com.cn（自动匹配服务器）",
        setupSteps = listOf(
            "登录 Zoho Mail 网页版 → 设置 → 邮件账户 → 开启 IMAP 访问",
            "若开启两步验证，请在账户安全中生成「应用专用密码」",
            "zoho.com.cn 域名会自动切换至 imap.zoho.com.cn"
        )
    ),
    FASTMAIL(
        id = "fastmail",
        displayName = "Fastmail",
        category = ProviderCategory.INTERNATIONAL,
        domains = setOf("fastmail.com", "fastmail.fm"),
        imapHost = "imap.fastmail.com",
        imapPort = 993,
        imapUseTls = true,
        smtpHost = "smtp.fastmail.com",
        smtpPort = 465,
        smtpUseTls = true,
        credentialLabel = "Fastmail 应用密码",
        stripCredentialSpaces = true,
        setupHint = "请在 Fastmail 安全设置中生成包含 IMAP/SMTP 权限的应用密码",
        setupSteps = listOf(
            "登录 Fastmail → Settings → Privacy & Security → App passwords",
            "新建应用密码并勾选 Mail (IMAP/SMTP) 权限",
            "将生成的应用密码填入下方"
        )
    ),
    YANDEX(
        id = "yandex",
        displayName = "Yandex Mail",
        category = ProviderCategory.INTERNATIONAL,
        domains = setOf("yandex.com", "yandex.ru"),
        imapHost = "imap.yandex.com",
        imapPort = 993,
        imapUseTls = true,
        smtpHost = "smtp.yandex.com",
        smtpPort = 465,
        smtpUseTls = true,
        credentialLabel = "Yandex 应用密码",
        stripCredentialSpaces = true,
        setupHint = "请先开启 Yandex IMAP 协议并使用应用专用密码",
        setupSteps = listOf(
            "登录 Yandex Mail → 设置 → 邮件客户端，开启 IMAP 协议",
            "前往 Yandex ID 安全设置 → App passwords 创建 Mail 应用密码",
            "粘贴应用密码后点击测试连接"
        )
    ),
    GMX(
        id = "gmx",
        displayName = "GMX Mail",
        category = ProviderCategory.INTERNATIONAL,
        domains = setOf("gmx.com", "gmx.net", "gmx.de"),
        imapHost = "imap.gmx.com",
        imapPort = 993,
        imapUseTls = true,
        smtpHost = "smtp.gmx.com",
        smtpPort = 587,
        smtpUseTls = false,
        credentialLabel = "登录密码 / 应用密码",
        setupHint = "请先在 GMX 网页版开启 POP3/IMAP 访问（SMTP 走 587 STARTTLS）",
        setupSteps = listOf(
            "登录 GMX Mail → Settings → Email → POP3 & IMAP",
            "勾选允许通过外部邮件客户端（POP3/IMAP）收发",
            "如开启两步验证，请在安全设置中生成应用专用密码"
        )
    ),
    MAIL_RU(
        id = "mail_ru",
        displayName = "Mail.ru",
        category = ProviderCategory.INTERNATIONAL,
        domains = setOf("mail.ru", "bk.ru", "inbox.ru", "list.ru"),
        imapHost = "imap.mail.ru",
        imapPort = 993,
        imapUseTls = true,
        smtpHost = "smtp.mail.ru",
        smtpPort = 465,
        smtpUseTls = true,
        credentialLabel = "Mail.ru 外部应用密码",
        stripCredentialSpaces = true,
        setupHint = "Mail.ru 强制使用外部应用专用密码登录 IMAP/SMTP",
        setupSteps = listOf(
            "登录 Mail.ru 账号安全 → Security → Passwords for external apps",
            "创建包含 Full access to Mail 权限的应用密码",
            "填入完整邮箱地址与生成的外部应用密码"
        )
    ),

    // ── 企业与自建 ────────────────────────────────────────────────────────────
    QQ_EXMAIL(
        id = "qq_exmail",
        displayName = "腾讯企业邮",
        category = ProviderCategory.ENTERPRISE_CUSTOM,
        domains = emptySet(),
        imapHost = "imap.exmail.qq.com",
        imapPort = 993,
        imapUseTls = true,
        smtpHost = "smtp.exmail.qq.com",
        smtpPort = 465,
        smtpUseTls = true,
        ignoresPartialBodyRange = true,
        credentialLabel = "客户端专用密码 / 授权码",
        stripCredentialSpaces = true,
        setupHint = "适用于企业微信邮箱 / 腾讯企业邮（使用自定义企业域名）",
        setupSteps = listOf(
            "登录企业邮箱网页版 → 设置 → 邮箱绑定 / 收发信设置",
            "开启 IMAP/SMTP 服务，如开启安全登录请生成「客户端专用密码」",
            "填入完整企业邮箱地址与专用密码即可"
        )
    ),
    ALI_EXMAIL(
        id = "ali_exmail",
        displayName = "阿里企业邮",
        category = ProviderCategory.ENTERPRISE_CUSTOM,
        domains = emptySet(),
        imapHost = "imap.qiye.aliyun.com",
        imapPort = 993,
        imapUseTls = true,
        smtpHost = "smtp.qiye.aliyun.com",
        smtpPort = 465,
        smtpUseTls = true,
        credentialLabel = "三方客户端安全密码",
        setupHint = "适用于阿里云企业邮箱（自定义企业域名）",
        setupSteps = listOf(
            "登录阿里企业邮 → 设置 → 账户与安全 → 账户安全",
            "如开启「三方客户端安全密码」，请先生成专属密码",
            "若企业使用独立服务器域名，可在下方直接修改主机地址"
        )
    ),
    NETEASE_EXMAIL(
        id = "netease_exmail",
        displayName = "网易企业邮",
        category = ProviderCategory.ENTERPRISE_CUSTOM,
        domains = emptySet(),
        imapHost = "imaphz.qiye.163.com",
        imapPort = 993,
        imapUseTls = true,
        smtpHost = "smtphz.qiye.163.com",
        smtpPort = 465,
        smtpUseTls = true,
        requiresImapId = true,
        credentialLabel = "客户端授权密码",
        stripCredentialSpaces = true,
        setupHint = "默认使用杭州节点 imaphz.qiye.163.com（华北节点可手动改）",
        setupSteps = listOf(
            "登录网易企业邮 → 设置 → 邮箱安全设置 → 客户端授权密码",
            "生成授权密码并粘贴到下方",
            "如贵司为北京/海外节点，请按管理员说明修改 IMAP/SMTP 主机"
        )
    ),
    FEISHU_MAIL(
        id = "feishu",
        displayName = "飞书邮箱",
        category = ProviderCategory.ENTERPRISE_CUSTOM,
        domains = emptySet(),
        imapHost = "imap.feishu.cn",
        imapPort = 993,
        imapUseTls = true,
        smtpHost = "smtp.feishu.cn",
        smtpPort = 465,
        smtpUseTls = true,
        credentialLabel = "飞书邮箱专用密码",
        stripCredentialSpaces = true,
        setupHint = "请先在飞书邮箱设置中生成三方客户端专用密码",
        setupSteps = listOf(
            "打开飞书邮箱 → 设置 → 第三方邮件客户端登录",
            "点击生成专用密码并复制",
            "使用完整企业邮箱地址与专用密码登录"
        )
    ),
    EXMAIL_263(
        id = "exmail_263",
        displayName = "263 企业邮",
        category = ProviderCategory.ENTERPRISE_CUSTOM,
        domains = emptySet(),
        imapHost = "imap.263.net",
        imapPort = 993,
        imapUseTls = true,
        smtpHost = "smtp.263.net",
        smtpPort = 465,
        smtpUseTls = true,
        credentialLabel = "客户端授权密码",
        stripCredentialSpaces = true,
        setupHint = "适用于 263 企业邮箱（默认 imap.263.net / smtp.263.net）",
        setupSteps = listOf(
            "登录 263 企业邮 → 设置 → 客户端设置 / 账户安全",
            "开启 IMAP/SMTP 并生成「客户端授权密码」",
            "若企业使用独立服务器域名，可在高级设置中修改主机或点击自动探测"
        )
    ),
    CUSTOM_IMAP(
        id = "custom",
        displayName = "自定义 IMAP",
        category = ProviderCategory.ENTERPRISE_CUSTOM,
        domains = emptySet(),
        imapHost = "",
        imapPort = 993,
        imapUseTls = true,
        smtpHost = "",
        smtpPort = 465,
        smtpUseTls = true,
        credentialLabel = "密码 / 授权码",
        setupHint = "手动填写 IMAP/SMTP 服务器地址、端口与加密方式（SSL/TLS 或 STARTTLS）",
        setupSteps = listOf(
            "输入邮箱地址后，系统会先自动推测 imap.<域名> 与 smtp.<域名>",
            "确认或修改 IMAP/SMTP 主机地址与端口（常用 SSL: 993/465，STARTTLS: 143/587）",
            "建议先点击「测试连接」验证连通性后再保存"
        )
    );

    fun normalizeCredential(raw: String): String {
        val trimmed = raw.trim()
        return if (stripCredentialSpaces) trimmed.replace(Regex("\\s+"), "") else trimmed
    }

    fun suggestedHostsForEmail(email: String): Pair<String, String> {
        val domain = email.substringAfter('@', "").trim().lowercase()
        return when {
            this == ZOHO && domain == "zoho.com.cn" -> "imap.zoho.com.cn" to "smtp.zoho.com.cn"
            this == CUSTOM_IMAP && domain.isNotBlank() && '.' in domain -> "imap.$domain" to "smtp.$domain"
            else -> imapHost to smtpHost
        }
    }

    companion object {
        fun byCategory(category: ProviderCategory): List<ProviderPreset> =
            entries.filter { it.category == category }

        fun fromId(id: String?): ProviderPreset =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: CUSTOM_IMAP

        fun detectByEmail(email: String): ProviderPreset {
            val domain = email.substringAfter('@', "").trim().lowercase()
            if (domain.isEmpty()) return CUSTOM_IMAP
            entries.firstOrNull { domain in it.domains }?.let { return it }
            return when {
                domain.startsWith("outlook.") || domain.startsWith("hotmail.") || domain.startsWith("live.") -> OUTLOOK
                domain.startsWith("yahoo.") -> YAHOO
                else -> CUSTOM_IMAP
            }
        }
    }
}
