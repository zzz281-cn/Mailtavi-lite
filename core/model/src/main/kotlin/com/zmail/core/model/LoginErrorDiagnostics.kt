package com.zmail.core.model

import java.util.Locale

object LoginErrorDiagnostics {

    fun diagnose(
        rawError: String?,
        preset: ProviderPreset,
        isSmtp: Boolean = false
    ): String {
        val raw = rawError?.trim().orEmpty()
        val lower = raw.lowercase(Locale.ROOT)
        val stage = if (isSmtp) "SMTP 发信" else "IMAP 收信"

        if (raw.isEmpty()) {
            return "${stage}连接失败，请检查网络、服务器地址与凭证"
        }

        // Okio may include a fragment of the server response after "content=".
        if (containsAny(lower, "\\n not found: limit=", "unexpected end of stream", "unexpected eof")) {
            return "${stage}连接提前断开，请检查服务器地址、端口和加密方式后重试"
        }

        if (containsAny(
                lower,
                "wrong version number",
                "unrecognized ssl",
                "sslhandshakeexception",
                "sslexception",
                "plaintext",
                "record overflow",
                "tls handshake"
            )
        ) {
            return "SSL/TLS 加密模式与端口不匹配（常规 SSL 用 IMAP 993 / SMTP 465，STARTTLS 用 143 / 587）"
        }

        if ("starttls" in lower) {
            return "服务器拒绝 STARTTLS，请尝试切换为 SSL/TLS（IMAP 993 / SMTP 465）"
        }

        if (containsAny(lower, "proxy", "socks", "407", "代理")) {
            return "代理连接失败，请核对代理地址、账密和连通性（Fail-Closed 绝不回退直连）"
        }

        if (containsAny(
                lower,
                "unknownhost",
                "nodename",
                "eai_nodata",
                "timed out",
                "timeout",
                "connectexception",
                "connection refused",
                "network is unreachable",
                "ehostunreach",
                "connection reset"
            )
        ) {
            return "无法连接服务器，请检查主机名、端口及网络/代理（海外邮箱通常需配置代理）"
        }

        if (containsAny(
                lower,
                "invalid_grant",
                "aadsts",
                "interaction_required",
                "consent_required",
                "unauthorized_client"
            )
        ) {
            return "Outlook 授权已过期或被撤销，请点击「浏览器 OAuth 授权」重新登录"
        }

        if (containsAny(
                lower,
                "auth",
                "login",
                "535",
                "534",
                "530",
                "unsafe",
                "credential",
                "password",
                "invalid",
                "denied",
                "登录失败",
                "认证失败"
            )
        ) {
            return when (preset) {
                ProviderPreset.QQ, ProviderPreset.FOXMAIL ->
                    "认证失败：请使用网页版 QQ 邮箱生成的 16 位客户端授权码（非 QQ 登录密码），并确认已开启 IMAP/SMTP"
                ProviderPreset.NETEASE_163,
                ProviderPreset.NETEASE_126,
                ProviderPreset.NETEASE_YEAH,
                ProviderPreset.NETEASE_EXMAIL ->
                    "认证失败：请使用网易客户端授权密码并确认已在网页端开启 IMAP/SMTP 服务"
                ProviderPreset.GMAIL ->
                    "认证失败：Gmail 需开启两步验证并使用 16 位应用专用密码（非 Google 登录密码）"
                ProviderPreset.ICLOUD ->
                    "认证失败：请使用 Apple ID 生成的 App 专用密码（SMTP 需走 587 STARTTLS）"
                ProviderPreset.YAHOO,
                ProviderPreset.FASTMAIL,
                ProviderPreset.YANDEX,
                ProviderPreset.MAIL_RU ->
                    "认证失败：请确认已开启 IMAP 权限并使用对应服务商的「应用专用密码」"
                ProviderPreset.OUTLOOK ->
                    "认证失败：微软个人邮箱需使用有效的 OAuth Refresh Token 或浏览器 OAuth 授权"
                ProviderPreset.QQ_EXMAIL,
                ProviderPreset.ALI_EXMAIL,
                ProviderPreset.FEISHU_MAIL,
                ProviderPreset.EXMAIL_263 ->
                    "认证失败：请确认使用完整企业邮箱地址与管理员/安全设置生成的「客户端专用密码」"
                else ->
                    "${stage}认证失败：请检查邮箱地址、密码/授权码是否正确，并确认已开启对应服务"
            }
        }

        return raw.take(180)
    }

    private fun containsAny(text: String, vararg keywords: String): Boolean =
        keywords.any { it in text }
}
