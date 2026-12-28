package com.zmail.feature.settings

import com.zmail.core.model.ProxyConfig
import com.zmail.core.model.ProxyType
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

data class ProxyFormState(
    val protocol: ProxyType = ProxyType.SOCKS5H,
    val host: String = "",
    val port: String = "1080",
    val username: String = "",
    val password: String = ""
)

object ProxyFormCodec {
    private const val MAIL_TOKEN_SENTINEL = "zmailmailtoken"

    fun parseToForm(rawUrl: String): Result<ProxyFormState> = runCatching {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return@runCatching ProxyFormState()

        val tokenized = trimmed.replace("{mail}", MAIL_TOKEN_SENTINEL)
        val cfg = ProxyConfig.parse(tokenized)
        if (cfg.type == ProxyType.DIRECT) return@runCatching ProxyFormState()

        ProxyFormState(
            protocol = cfg.type,
            host = cfg.host,
            port = cfg.port.toString(),
            username = cfg.username.orEmpty().replace(MAIL_TOKEN_SENTINEL, "{mail}"),
            password = cfg.password.orEmpty().replace(MAIL_TOKEN_SENTINEL, "{mail}")
        )
    }

    fun formatToUrl(form: ProxyFormState): Result<String> = runCatching {
        require(form.protocol != ProxyType.DIRECT) { "请选择代理协议" }
        val hostTrimmed = form.host.trim()
        require(hostTrimmed.isNotEmpty()) { "请输入代理主机地址" }
        require(hostTrimmed.none { it.isWhitespace() }) { "主机地址不能包含空格" }

        val portNum = form.port.trim().toIntOrNull()
        require(portNum != null && portNum in 1..65535) { "端口需为 1–65535 的整数" }

        val scheme = when (form.protocol) {
            ProxyType.SOCKS5H -> "socks5h"
            ProxyType.SOCKS5 -> "socks5"
            ProxyType.HTTP -> "http"
            ProxyType.HTTPS -> "https"
            ProxyType.DIRECT -> error("unreachable")
        }

        val formattedHost = if (':' in hostTrimmed && !hostTrimmed.startsWith('[')) {
            "[$hostTrimmed]"
        } else {
            hostTrimmed
        }

        val user = form.username
        val pass = form.password
        val authPart = if (user.isNotEmpty() || pass.isNotEmpty()) {
            val encUser = encodePreservingMailPlaceholder(user)
            val encPass = encodePreservingMailPlaceholder(pass)
            if (pass.isNotEmpty()) "$encUser:$encPass@" else "$encUser@"
        } else {
            ""
        }

        val url = "$scheme://$authPart$formattedHost:$portNum"
        // Validate round-trip with ProxyConfig.parse
        ProxyConfig.parse(url.replace("{mail}", "test"))
        url
    }

    fun maskedSummary(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return "默认直连"
        return parseToForm(trimmed).map { form ->
            if (form.host.isBlank()) {
                "默认直连"
            } else {
                val base = "${form.protocol.name} · ${form.host}:${form.port}"
                if (form.username.isNotBlank()) "$base · 已含认证" else base
            }
        }.getOrDefault("代理配置格式无效")
    }

    private fun encodePreservingMailPlaceholder(value: String): String {
        if (value.isEmpty()) return ""
        return value.split("{mail}").joinToString("{mail}") { segment ->
            URLEncoder.encode(segment, StandardCharsets.UTF_8.name()).replace("+", "%20")
        }
    }
}
