package com.zmail.core.model

enum class ProviderPreset(
    val id: String,
    val displayName: String,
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
    val setupHint: String = ""
) {
    QQ(
        id = "qq",
        displayName = "QQ 邮箱",
        domains = setOf("qq.com"),
        imapHost = "imap.qq.com",
        imapPort = 993,
        imapUseTls = true,
        smtpHost = "smtp.qq.com",
        smtpPort = 465,
        smtpUseTls = true,
        ignoresPartialBodyRange = true,
        setupHint = "请使用 QQ 邮箱 16 位授权码登录（非 QQ 密码）"
    ),
    FOXMAIL(
        id = "foxmail",
        displayName = "Foxmail",
        domains = setOf("foxmail.com"),
        imapHost = "imap.qq.com",
        imapPort = 993,
        imapUseTls = true,
        smtpHost = "smtp.qq.com",
        smtpPort = 465,
        smtpUseTls = true,
        ignoresPartialBodyRange = true,
        setupHint = "请使用 QQ/Foxmail 16 位授权码登录"
    ),
    NETEASE_163(
        id = "163",
        displayName = "网易 163 邮箱",
        domains = setOf("163.com"),
        imapHost = "imap.163.com",
        imapPort = 993,
        imapUseTls = true,
        smtpHost = "smtp.163.com",
        smtpPort = 465,
        smtpUseTls = true,
        requiresImapId = true,
        setupHint = "请使用网易邮箱客户端授权码，zmail 会自动发送 IMAP ID"
    ),
    NETEASE_126(
        id = "126",
        displayName = "网易 126 邮箱",
        domains = setOf("126.com"),
        imapHost = "imap.126.com",
        imapPort = 993,
        imapUseTls = true,
        smtpHost = "smtp.126.com",
        smtpPort = 465,
        smtpUseTls = true,
        requiresImapId = true,
        setupHint = "请使用网易邮箱客户端授权码"
    ),
    NETEASE_YEAH(
        id = "yeah",
        displayName = "Yeah.net 邮箱",
        domains = setOf("yeah.net"),
        imapHost = "imap.yeah.net",
        imapPort = 993,
        imapUseTls = true,
        smtpHost = "smtp.yeah.net",
        smtpPort = 465,
        smtpUseTls = true,
        requiresImapId = true,
        setupHint = "请使用网易邮箱客户端授权码"
    ),
    MAIL_139(
        id = "139",
        displayName = "139 邮箱",
        domains = setOf("139.com"),
        imapHost = "imap.139.com",
        imapPort = 993,
        imapUseTls = true,
        smtpHost = "smtp.139.com",
        smtpPort = 465,
        smtpUseTls = true,
        setupHint = "请使用 139 邮箱客户端授权码"
    ),
    GMAIL(
        id = "gmail",
        displayName = "Gmail",
        domains = setOf("gmail.com", "googlemail.com"),
        imapHost = "imap.gmail.com",
        imapPort = 993,
        imapUseTls = true,
        smtpHost = "smtp.gmail.com",
        smtpPort = 465,
        smtpUseTls = true,
        supportsOAuth2 = true,
        setupHint = "请开启两步验证并使用 Google 应用专用密码"
    ),
    OUTLOOK(
        id = "outlook",
        displayName = "Outlook / Hotmail",
        domains = setOf("outlook.com", "hotmail.com", "live.com", "msn.com"),
        imapHost = "outlook.office365.com",
        imapPort = 993,
        imapUseTls = true,
        smtpHost = "smtp.office365.com",
        smtpPort = 587,
        smtpUseTls = false,
        supportsOAuth2 = true,
        setupHint = "微软个人邮箱需使用 OAuth2 Refresh Token 或网页授权"
    ),
    ICLOUD(
        id = "icloud",
        displayName = "iCloud Mail",
        domains = setOf("icloud.com", "me.com", "mac.com"),
        imapHost = "imap.mail.me.com",
        imapPort = 993,
        imapUseTls = true,
        smtpHost = "smtp.mail.me.com",
        smtpPort = 587,
        smtpUseTls = false,
        omitsEmptySearchLine = true,
        setupHint = "请在 Apple ID 安全设置中生成 App 专用密码"
    ),
    ALIMAIL(
        id = "alimail",
        displayName = "阿里邮箱",
        domains = setOf("aliyun.com"),
        imapHost = "imap.aliyun.com",
        imapPort = 993,
        imapUseTls = true,
        smtpHost = "smtp.aliyun.com",
        smtpPort = 465,
        smtpUseTls = true,
        setupHint = "个人阿里云邮箱可使用登录密码或三方客户端密码"
    ),
    YAHOO(
        id = "yahoo",
        displayName = "Yahoo Mail",
        domains = setOf("yahoo.com", "ymail.com"),
        imapHost = "imap.mail.yahoo.com",
        imapPort = 993,
        imapUseTls = true,
        smtpHost = "smtp.mail.yahoo.com",
        smtpPort = 465,
        smtpUseTls = true,
        setupHint = "请在 Yahoo 账号安全设置中生成应用密码"
    ),
    CUSTOM_IMAP(
        id = "custom",
        displayName = "自定义 IMAP",
        domains = emptySet(),
        imapHost = "",
        imapPort = 993,
        imapUseTls = true,
        smtpHost = "",
        smtpPort = 465,
        smtpUseTls = true,
        setupHint = "手动填写 IMAP/SMTP 服务器地址与端口"
    );

    companion object {
        fun fromId(id: String?): ProviderPreset =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: CUSTOM_IMAP

        fun detectByEmail(email: String): ProviderPreset {
            val domain = email.substringAfter('@', "").trim().lowercase()
            if (domain.isEmpty()) return CUSTOM_IMAP
            return entries.firstOrNull { domain in it.domains } ?: CUSTOM_IMAP
        }
    }
}
