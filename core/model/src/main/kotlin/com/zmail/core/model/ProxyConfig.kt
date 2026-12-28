package com.zmail.core.model

import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

data class ProxyConfig(
    val type: ProxyType,
    val host: String,
    val port: Int,
    val username: String? = null,
    val password: String? = null
) {
    val bucketIdentity: String
        get() = if (type == ProxyType.DIRECT) {
            "direct"
        } else {
            "${type.name.lowercase()}://$host:$port"
        }

    override fun toString(): String = "ProxyConfig($bucketIdentity)"

    companion object {
        val DIRECT = ProxyConfig(type = ProxyType.DIRECT, host = "", port = 0)

        fun parse(raw: String?): ProxyConfig {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty()) return DIRECT

            val normalized = if ("://" in trimmed) trimmed else "http://$trimmed"
            val uri = try {
                URI(normalized)
            } catch (_: java.net.URISyntaxException) {
                // URI parser errors can echo the entire credential-bearing input.
                throw IllegalArgumentException("无效代理地址，请检查主机和认证信息的编码")
            }

            val scheme = uri.scheme?.lowercase()
                ?: throw IllegalArgumentException("代理缺少协议头")
            val type = when (scheme) {
                "socks5h" -> ProxyType.SOCKS5H
                "socks5", "socks" -> ProxyType.SOCKS5
                "http" -> ProxyType.HTTP
                "https" -> ProxyType.HTTPS
                else -> throw IllegalArgumentException("不支持的代理协议: $scheme")
            }

            val host = uri.host?.takeIf { it.isNotBlank() }
                ?: throw IllegalArgumentException("代理缺少主机地址")
            if (uri.port != -1 && uri.port !in 1..65535) {
                throw IllegalArgumentException("代理端口无效 (1-65535): ${uri.port}")
            }
            val port = if (uri.port == -1) type.defaultPort else uri.port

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
                password = password
            )
        }

        private fun decode(value: String): String =
            URLDecoder.decode(value.replace("+", "%2B"), StandardCharsets.UTF_8.name())
    }
}
