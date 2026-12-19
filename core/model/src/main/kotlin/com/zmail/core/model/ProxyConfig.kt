package com.zmail.core.model

import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

data class ProxyConfig(
    val type: ProxyType,
    val host: String,
    val port: Int,
    val username: String? = null,
    val password: String? = null,
    val rawUrl: String = ""
) {
    val bucketIdentity: String
        get() = if (type == ProxyType.DIRECT) {
            "direct"
        } else {
            "${type.name.lowercase()}://$host:$port"
        }

    companion object {
        val DIRECT = ProxyConfig(type = ProxyType.DIRECT, host = "", port = 0, rawUrl = "")

        fun parse(raw: String?): ProxyConfig {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty()) return DIRECT

            val normalized = if ("://" in trimmed) trimmed else "http://$trimmed"
            val uri = try {
                URI(normalized)
            } catch (e: Exception) {
                throw IllegalArgumentException("无效代理地址: $trimmed", e)
            }

            val scheme = uri.scheme?.lowercase()
                ?: throw IllegalArgumentException("代理缺少协议头: $trimmed")
            val type = when (scheme) {
                "socks5h" -> ProxyType.SOCKS5H
                "socks5", "socks" -> ProxyType.SOCKS5
                "http", "https" -> ProxyType.HTTP
                else -> throw IllegalArgumentException("不支持的代理协议: $scheme")
            }

            val host = uri.host?.takeIf { it.isNotBlank() }
                ?: throw IllegalArgumentException("代理缺少主机地址: $trimmed")
            if (uri.port != -1 && uri.port !in 1..65535) {
                throw IllegalArgumentException("代理端口无效 (1-65535): ${uri.port}")
            }
            val port = if (uri.port in 1..65535) uri.port else when (type) {
                ProxyType.SOCKS5, ProxyType.SOCKS5H -> 1080
                ProxyType.HTTP -> 8080
                ProxyType.DIRECT -> 0
            }

            val userInfo = uri.rawUserInfo
            var username: String? = null
            var password: String? = null
            if (!userInfo.isNullOrEmpty()) {
                val colonIdx = userInfo.indexOf(':')
                if (colonIdx >= 0) {
                    username = decode(userInfo.substring(0, colonIdx))
                    password = decode(userInfo.substring(colonIdx + 1)).ifEmpty { null }
                } else {
                    username = decode(userInfo)
                }
            }

            return ProxyConfig(
                type = type,
                host = host,
                port = port,
                username = username?.ifEmpty { null },
                password = password,
                rawUrl = trimmed
            )
        }

        private fun decode(value: String): String =
            URLDecoder.decode(value, StandardCharsets.UTF_8.name())
    }
}
