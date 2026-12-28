package com.zmail.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class SyncTier(
    val displayName: String,
    val defaultHeaderRetention: Int,
    val allowsIdle: Boolean,
    val backgroundSyncEligible: Boolean
) {
    P0_PINNED(
        displayName = "P0 主要",
        defaultHeaderRetention = 500,
        allowsIdle = true,
        backgroundSyncEligible = true
    ),
    P1_ACTIVE(
        displayName = "P1 活跃",
        defaultHeaderRetention = 50,
        allowsIdle = false,
        backgroundSyncEligible = false
    ),
    P2_DORMANT(
        displayName = "P2 冷备",
        defaultHeaderRetention = 20,
        allowsIdle = false,
        backgroundSyncEligible = false
    )
}

@Serializable
enum class MailProtocol {
    IMAP_SMTP,
    OUTLOOK_GRAPH
}

@Serializable
enum class AccountStatus(val displayName: String) {
    ACTIVE("正常"),
    DISABLED("已停用"),
    AUTH_EXPIRED("授权失效"),
    ERROR("异常")
}

@Serializable
enum class FolderRole(val displayName: String) {
    INBOX("收件箱"),
    SENT("已发送"),
    DRAFTS("草稿箱"),
    JUNK("垃圾邮件"),
    TRASH("已删除"),
    ARCHIVE("已归档"),
    CUSTOM("自定义")
}

@Serializable
enum class BodyState {
    // NONE is also the legacy value for unverified caches, which can still have body terms.
    NONE,
    PARTIAL,
    READY,
    FAILED,
    // Only headers and preview are indexed. Set in the same transaction as the FTS write.
    HEADER_ONLY
}

@Serializable
enum class ProxyType(val defaultPort: Int) {
    DIRECT(0),
    SOCKS5(1080),
    SOCKS5H(1080),
    HTTP(8080),
    HTTPS(443)
}

@Serializable
enum class RemoteImagePolicy(val displayName: String) {
    BLOCK("始终阻止"),
    ASK("每次询问"),
    ALLOW("自动加载")
}

@Serializable
enum class ThemeMode(val displayName: String) {
    SYSTEM("跟随系统"),
    LIGHT("浅色"),
    DARK("深色")
}

@Serializable
enum class SecretType {
    PASSWORD,
    REFRESH_TOKEN,
    ACCESS_TOKEN,
    PROXY_AUTH
}

@Serializable
enum class OutboxState(val displayName: String) {
    QUEUED("待发送"),
    SENDING("发送中"),
    ACCEPTED("已接收"),
    FAILED("发送失败"),
    UNKNOWN("状态未知"),
    CANCELED("已取消")
}

@Serializable
enum class WritebackAction {
    SET_SEEN,
    SET_STARRED,
    MOVE,
    DELETE
}

@Serializable
enum class ComposeMode {
    NEW,
    REPLY,
    REPLY_ALL,
    FORWARD
}

@Serializable
enum class PreferredChannel(val displayName: String) {
    AUTO("自动"),
    GRAPH("Graph API"),
    IMAP("IMAP XOAUTH2")
}

