package com.zmail.core.model

import kotlinx.serialization.Serializable

@Serializable
data class BackendCapabilities(
    val canRead: Boolean = true,
    val canSend: Boolean = true,
    val canSetSeen: Boolean = true,
    val canSetStarred: Boolean = true,
    val canMove: Boolean = true,
    val canDelete: Boolean = true,
    val supportsIdle: Boolean = true
)

@Serializable
data class AccountGroup(
    val id: Long,
    val parentId: Long? = null,
    val name: String,
    val sortOrder: Int = 0,
    val proxyUrl: String? = null,
    val defaultSyncTier: SyncTier = SyncTier.P1_ACTIVE,
    val accountCount: Int = 0
)

@Serializable
data class MailAccount(
    val id: Long,
    val groupId: Long,
    val email: String,
    val displayName: String,
    val providerPreset: String,
    val protocol: MailProtocol,
    val syncTier: SyncTier,
    val status: AccountStatus,
    val proxyUrlOverride: String? = null,
    val imapHost: String,
    val imapPort: Int,
    val imapUseTls: Boolean = true,
    val smtpHost: String = "",
    val smtpPort: Int = 465,
    val smtpUseTls: Boolean = true,
    val clientId: String? = null,
    val preferredChannel: PreferredChannel = PreferredChannel.AUTO,
    val remarks: String = "",
    val unreadCount: Int = 0,
    val lastSyncError: String? = null,
    val rtExpiresAt: Long? = null,
    val scopeMode: String = "AUTO"
)

@Serializable
data class MailFolder(
    val id: Long,
    val accountId: Long,
    val remoteName: String,
    val displayName: String,
    val role: FolderRole,
    val uidValidity: Long = 0L,
    val uidNext: Long = 0L,
    val totalCount: Int = 0,
    val unreadCount: Int = 0
)

@Serializable
data class MailAddress(
    val name: String = "",
    val address: String
) {
    val displayText: String
        get() = if (name.isNotBlank()) "$name <$address>" else address
}

data class AccountCredentials(
    val email: String,
    val password: String? = null,
    val accessToken: String? = null,
    val refreshToken: String? = null,
    val clientId: String? = null
) {
    override fun toString(): String = "AccountCredentials(redacted)"
}

data class MessageHeader(
    val uid: Long,
    val uidValidity: Long,
    val messageId: String?,
    val inReplyTo: String?,
    val references: String?,
    val fromAddr: String,
    val fromName: String,
    val to: List<MailAddress>,
    val cc: List<MailAddress>,
    val subject: String,
    val dateUtc: Long,
    val sizeBytes: Long,
    val hasAttachments: Boolean,
    val isSeen: Boolean,
    val isStarred: Boolean,
    val remoteId: String? = null,
    val previewText: String = ""
)

data class AttachmentPart(
    val partId: String,
    val filename: String,
    val mimeType: String,
    val sizeBytes: Long,
    val contentId: String?,
    val isInline: Boolean,
    val bytes: ByteArray
)

data class FetchedMessageBody(
    val plainText: String,
    val htmlBody: String?,
    val attachments: List<AttachmentPart>,
    val attachmentsComplete: Boolean = true
)

data class ConnectionTestResult(
    val success: Boolean,
    val message: String,
    val folderCount: Int = 0,
    val latencyMs: Long = 0L
)

data class RemoteFolderInfo(
    val remoteName: String,
    val displayName: String,
    val role: FolderRole,
    val selectable: Boolean
)

enum class SyncWindow { STATUS_ONLY, IMAP_INCREMENTAL, IMAP_FULL, GRAPH_PAGE }

data class FolderSyncOutcome(
    val window: SyncWindow,
    val folderRemoteName: String,
    val uidValidity: Long,
    val uidNext: Long,
    val totalCount: Int,
    val unreadCount: Int,
    val headers: List<MessageHeader>,
    val vanishedUids: Set<Long> = emptySet(),
    // Only a verified, untruncated snapshot can prove that older local mail has disappeared.
    val coversEntireFolder: Boolean = false
)

data class OutgoingAttachment(
    val filename: String,
    val mimeType: String,
    val bytes: ByteArray
)

data class OutgoingMessage(
    val from: MailAddress,
    val to: List<MailAddress>,
    val cc: List<MailAddress> = emptyList(),
    val subject: String,
    val plainBody: String,
    val htmlBody: String? = null,
    val inReplyTo: String? = null,
    val references: String? = null,
    val attachments: List<OutgoingAttachment> = emptyList()
)

sealed interface SendOutcome {
    data class Accepted(val serverMessage: String) : SendOutcome
    data class Failed(val reason: String, val retryable: Boolean, val retryAfterMs: Long = 0L) : SendOutcome
    data class Unknown(val reason: String) : SendOutcome
}

data class TokenRefreshOutcome(
    val accessToken: String,
    val newRefreshToken: String?,
    val rotated: Boolean,
    val expiresInSeconds: Long
) {
    override fun toString(): String = "TokenRefreshOutcome(rotated=$rotated, expiresInSeconds=$expiresInSeconds)"
}

interface MailBackend {
    suspend fun testConnection(
        account: MailAccount,
        credentials: AccountCredentials,
        effectiveProxy: ProxyConfig
    ): ConnectionTestResult

    suspend fun listFolders(
        account: MailAccount,
        credentials: AccountCredentials,
        effectiveProxy: ProxyConfig
    ): List<RemoteFolderInfo>

    suspend fun syncFolderHeaders(
        account: MailAccount,
        credentials: AccountCredentials,
        effectiveProxy: ProxyConfig,
        folderRemoteName: String,
        cachedUidValidity: Long,
        cachedUidNext: Long,
        cachedTotalCount: Int,
        cachedUnreadCount: Int,
        lastFullSyncAt: Long,
        maxMessages: Int
    ): FolderSyncOutcome

    suspend fun fetchPreviews(
        account: MailAccount,
        credentials: AccountCredentials,
        effectiveProxy: ProxyConfig,
        folderRemoteName: String,
        uids: List<Long>,
        expectedUidValidity: Long = 0L
    ): Map<Long, String>

    suspend fun fetchMessageBody(
        account: MailAccount,
        credentials: AccountCredentials,
        effectiveProxy: ProxyConfig,
        folderRemoteName: String,
        uid: Long,
        expectedUidValidity: Long = 0L
    ): FetchedMessageBody

    suspend fun setMessageFlags(
        account: MailAccount,
        credentials: AccountCredentials,
        effectiveProxy: ProxyConfig,
        folderRemoteName: String,
        uid: Long,
        uidValidity: Long,
        seen: Boolean? = null,
        starred: Boolean? = null,
        remoteId: String? = null
    ) {
        throw UnsupportedOperationException("当前后端不支持修改邮件标记")
    }

    suspend fun deleteMessage(
        account: MailAccount,
        credentials: AccountCredentials,
        effectiveProxy: ProxyConfig,
        folderRemoteName: String,
        uid: Long,
        uidValidity: Long,
        trashFolderRemoteName: String? = null,
        remoteId: String? = null
    ) {
        throw UnsupportedOperationException("当前后端不支持删除邮件")
    }

    suspend fun moveMessage(
        account: MailAccount,
        credentials: AccountCredentials,
        effectiveProxy: ProxyConfig,
        folderRemoteName: String,
        uid: Long,
        uidValidity: Long,
        targetFolderRemoteName: String,
        remoteId: String? = null
    ) {
        throw UnsupportedOperationException("当前后端不支持移动邮件")
    }
}
