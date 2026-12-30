package com.zmail.core.storage

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.zmail.core.model.AccountStatus
import com.zmail.core.model.BodyState
import com.zmail.core.model.ComposeMode
import com.zmail.core.model.FolderRole
import com.zmail.core.model.MailProtocol
import com.zmail.core.model.PreferredChannel
import com.zmail.core.model.SyncTier

@Entity(
    tableName = "groups",
    indices = [Index("parent_id")]
)
data class GroupEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    @ColumnInfo(name = "parent_id") val parentId: Long? = null,
    val name: String,
    @ColumnInfo(name = "sort_order") val sortOrder: Int = 0,
    @ColumnInfo(name = "proxy_url") val proxyUrl: String? = null,
    @ColumnInfo(name = "default_sync_tier") val defaultSyncTier: String = SyncTier.P1_ACTIVE.name,
    @ColumnInfo(name = "created_at") val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "accounts",
    foreignKeys = [
        ForeignKey(
            entity = GroupEntity::class,
            parentColumns = ["id"],
            childColumns = ["group_id"],
            onDelete = ForeignKey.SET_DEFAULT
        )
    ],
    indices = [
        Index(value = ["email"], unique = true),
        Index("group_id"),
        Index("sync_tier"),
        Index("status"),
        Index(value = ["protocol", "status", "rt_expires_at"]),
        Index(value = ["sync_tier", "status"])
    ]
)
data class AccountEntity(
    @ColumnInfo(name = "sort_order", defaultValue = "0") val sortOrder: Int = 0,
    @ColumnInfo(name = "mail_alerts", defaultValue = "1") val mailAlerts: Boolean = true,
    @ColumnInfo(name = "auto_renew", defaultValue = "0") val autoRenew: Boolean = false,
    @ColumnInfo(name = "scope_mode", defaultValue = "'AUTO'") val scopeMode: String = "AUTO",
    @ColumnInfo(name = "last_scope_mode", defaultValue = "'FULL'") val lastScopeMode: String = "FULL",
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    @ColumnInfo(name = "group_id", defaultValue = "1") val groupId: Long = 1L,
    val email: String,
    @ColumnInfo(name = "display_name") val displayName: String,
    @ColumnInfo(name = "provider_preset") val providerPreset: String,
    val protocol: String = MailProtocol.IMAP_SMTP.name,
    @ColumnInfo(name = "sync_tier") val syncTier: String = SyncTier.P1_ACTIVE.name,
    val status: String = AccountStatus.ACTIVE.name,
    @ColumnInfo(name = "proxy_url_override") val proxyUrlOverride: String? = null,
    @ColumnInfo(name = "imap_host") val imapHost: String,
    @ColumnInfo(name = "imap_port") val imapPort: Int = 993,
    @ColumnInfo(name = "imap_use_tls") val imapUseTls: Boolean = true,
    @ColumnInfo(name = "smtp_host") val smtpHost: String = "",
    @ColumnInfo(name = "smtp_port") val smtpPort: Int = 465,
    @ColumnInfo(name = "smtp_use_tls") val smtpUseTls: Boolean = true,
    @ColumnInfo(name = "client_id") val clientId: String? = null,
    val remarks: String = "",
    @ColumnInfo(name = "unread_count") val unreadCount: Int = 0,
    @ColumnInfo(name = "last_sync_at") val lastSyncAt: Long? = null,
    @ColumnInfo(name = "last_sync_error") val lastSyncError: String? = null,
    @ColumnInfo(name = "rt_expires_at") val rtExpiresAt: Long? = null,
    @ColumnInfo(name = "last_refresh_at") val lastRefreshAt: Long? = null,
    @ColumnInfo(name = "last_rotated_at") val lastRotatedAt: Long? = null,
    @ColumnInfo(name = "last_attempt_at") val lastAttemptAt: Long? = null,
    @ColumnInfo(name = "last_success_at") val lastSuccessAt: Long? = null,
    @ColumnInfo(name = "next_scheduled_at") val nextScheduledAt: Long? = null,
    @ColumnInfo(name = "consecutive_failures", defaultValue = "0") val consecutiveFailures: Int = 0,
    @ColumnInfo(name = "next_retry_at") val nextRetryAt: Long? = null,
    @ColumnInfo(name = "last_refresh_outcome") val lastRefreshOutcome: String? = null,
    @ColumnInfo(name = "needs_reauth", defaultValue = "0") val needsReauth: Boolean = false,
    @ColumnInfo(name = "preferred_channel", defaultValue = "'AUTO'") val preferredChannel: String = PreferredChannel.AUTO.name,
    @ColumnInfo(name = "token_scope_pref", defaultValue = "'AUTO'") val tokenScopePref: String = "AUTO",
    @ColumnInfo(name = "access_token_expires_at") val accessTokenExpiresAt: Long? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long = System.currentTimeMillis(),
    @ColumnInfo(name = "updated_at") val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "account_secrets",
    primaryKeys = ["account_id", "secret_type"],
    foreignKeys = [
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["account_id"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class AccountSecretEntity(
    @ColumnInfo(name = "account_id") val accountId: Long,
    @ColumnInfo(name = "secret_type") val secretType: String,
    @ColumnInfo(name = "ciphertext_blob") val ciphertextBlob: ByteArray,
    @ColumnInfo(name = "updated_at") val updatedAt: Long = System.currentTimeMillis()
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is AccountSecretEntity) return false
        return accountId == other.accountId && secretType == other.secretType &&
            ciphertextBlob.contentEquals(other.ciphertextBlob)
    }

    override fun hashCode(): Int {
        var result = accountId.hashCode()
        result = 31 * result + secretType.hashCode()
        result = 31 * result + ciphertextBlob.contentHashCode()
        return result
    }
}

@Entity(
    tableName = "account_aliases",
    foreignKeys = [
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["account_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index("account_id"),
        Index("alias_email"),
        Index(value = ["account_id", "alias_email"], unique = true)
    ]
)
data class AccountAliasEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    @ColumnInfo(name = "account_id") val accountId: Long,
    @ColumnInfo(name = "alias_email") val aliasEmail: String
)

@Entity(
    tableName = "tags",
    indices = [Index(value = ["name"], unique = true)]
)
data class TagEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    @ColumnInfo(name = "color_hex") val colorHex: String = "#3B82F6"
)

@Entity(
    tableName = "account_tags",
    primaryKeys = ["account_id", "tag_id"],
    foreignKeys = [
        ForeignKey(entity = AccountEntity::class, parentColumns = ["id"], childColumns = ["account_id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = TagEntity::class, parentColumns = ["id"], childColumns = ["tag_id"], onDelete = ForeignKey.CASCADE)
    ],
    indices = [Index("tag_id")]
)
data class AccountTagCrossRef(
    @ColumnInfo(name = "account_id") val accountId: Long,
    @ColumnInfo(name = "tag_id") val tagId: Long
)

@Entity(
    tableName = "folders",
    foreignKeys = [
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["account_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["account_id", "remote_name"], unique = true),
        Index("account_id"),
        Index(value = ["account_id", "role"])
    ]
)
data class FolderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    @ColumnInfo(name = "account_id") val accountId: Long,
    @ColumnInfo(name = "remote_name") val remoteName: String,
    @ColumnInfo(name = "display_name") val displayName: String,
    val role: String = FolderRole.CUSTOM.name,
    @ColumnInfo(name = "uid_validity") val uidValidity: Long = 0L,
    @ColumnInfo(name = "uid_next") val uidNext: Long = 0L,
    @ColumnInfo(name = "total_count") val totalCount: Int = 0,
    @ColumnInfo(name = "unread_count") val unreadCount: Int = 0,
    @ColumnInfo(name = "last_sync_at") val lastSyncAt: Long = 0L,
    @ColumnInfo(name = "last_full_sync_at", defaultValue = "0") val lastFullSyncAt: Long = 0L,
    @ColumnInfo(name = "delta_link") val deltaLink: String? = null
)

@Entity(
    tableName = "messages",
    foreignKeys = [
        ForeignKey(entity = AccountEntity::class, parentColumns = ["id"], childColumns = ["account_id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = FolderEntity::class, parentColumns = ["id"], childColumns = ["folder_id"], onDelete = ForeignKey.CASCADE)
    ],
    indices = [
        Index(value = ["account_id", "folder_id", "uid"], unique = true),
        Index(value = ["account_id", "folder_id", "date_utc"]),
        Index(value = ["folder_id"]),
        Index(value = ["is_local_deleted", "is_local_archived", "date_utc"]),
        // Keep the date index for the feed. This covers both tier totals and per-account counts.
        Index(name = "index_messages_unread_mailbox",
            value = ["is_seen", "is_local_deleted", "is_local_archived", "account_id", "folder_id"]),
        Index(value = ["account_id", "conversation_id"]),
        Index(value = ["account_id", "is_starred", "date_utc"]),
        Index(value = ["body_state"])
    ]
)
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    @ColumnInfo(name = "account_id") val accountId: Long,
    @ColumnInfo(name = "folder_id") val folderId: Long,
    val uid: Long,
    @ColumnInfo(name = "uid_validity") val uidValidity: Long,
    @ColumnInfo(name = "message_id") val messageId: String? = null,
    @ColumnInfo(name = "conversation_id") val conversationId: String? = null,
    @ColumnInfo(name = "from_addr") val fromAddr: String,
    @ColumnInfo(name = "from_name") val fromName: String = "",
    @ColumnInfo(name = "to_json") val toJson: String = "[]",
    @ColumnInfo(name = "cc_json") val ccJson: String = "[]",
    val subject: String,
    @ColumnInfo(name = "preview_text") val previewText: String = "",
    @ColumnInfo(name = "date_utc") val dateUtc: Long,
    @ColumnInfo(name = "size_bytes") val sizeBytes: Long = 0L,
    @ColumnInfo(name = "has_attachments") val hasAttachments: Boolean = false,
    @ColumnInfo(name = "is_seen") val isSeen: Boolean = false,
    @ColumnInfo(name = "is_starred") val isStarred: Boolean = false,
    @ColumnInfo(name = "is_local_archived") val isLocalArchived: Boolean = false,
    @ColumnInfo(name = "is_local_deleted") val isLocalDeleted: Boolean = false,
    @ColumnInfo(name = "body_state") val bodyState: String = BodyState.NONE.name,
    @ColumnInfo(name = "body_html_blob") val bodyHtmlBlob: String? = null,
    @ColumnInfo(name = "body_plain_blob") val bodyPlainBlob: String? = null,
    @ColumnInfo(name = "extracted_otp") val extractedOtp: String? = null,
    @ColumnInfo(name = "remote_id") val remoteId: String? = null
)

@Entity(
    tableName = "attachments",
    foreignKeys = [
        ForeignKey(entity = MessageEntity::class, parentColumns = ["id"], childColumns = ["message_id"], onDelete = ForeignKey.CASCADE)
    ],
    indices = [Index("message_id")]
)
data class AttachmentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    @ColumnInfo(name = "message_id") val messageId: Long,
    @ColumnInfo(name = "part_id") val partId: String,
    val filename: String,
    @ColumnInfo(name = "mime_type") val mimeType: String,
    @ColumnInfo(name = "size_bytes") val sizeBytes: Long,
    @ColumnInfo(name = "content_id") val contentId: String? = null,
    @ColumnInfo(name = "is_inline") val isInline: Boolean = false,
    @ColumnInfo(name = "blob_key") val blobKey: String? = null
)

@Entity(
    tableName = "writeback_queue",
    indices = [
        Index("account_id"),
        Index("execute_after_utc"),
        Index(value = ["message_id", "action"])
    ]
)
data class WritebackQueueEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    @ColumnInfo(name = "account_id") val accountId: Long,
    @ColumnInfo(name = "message_id") val messageId: Long,
    val action: String,
    @ColumnInfo(name = "payload_json") val payloadJson: String = "{}",
    @ColumnInfo(name = "execute_after_utc") val executeAfterUtc: Long,
    @ColumnInfo(name = "retry_count") val retryCount: Int = 0,
    @ColumnInfo(name = "failed", defaultValue = "0") val failed: Boolean = false,
    @ColumnInfo(name = "last_error") val lastError: String? = null
)

@Entity(
    tableName = "drafts",
    indices = [Index("account_id")]
)
data class DraftEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    @ColumnInfo(name = "account_id") val accountId: Long,
    @ColumnInfo(name = "reply_to_message_id") val replyToMessageId: Long? = null,
    val mode: String = ComposeMode.NEW.name,
    @ColumnInfo(name = "to_json") val toJson: String = "[]",
    @ColumnInfo(name = "cc_json") val ccJson: String = "[]",
    val subject: String = "",
    @ColumnInfo(name = "body_text") val bodyText: String = "",
    @ColumnInfo(name = "attachments_json") val attachmentsJson: String = "[]",
    val revision: Int = 1,
    @ColumnInfo(name = "updated_at") val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "outbox_queue",
    indices = [Index("account_id"), Index("state"), Index(value = ["state", "next_retry_at"])]
)
data class OutboxQueueEntity(
    @ColumnInfo(name = "forward_rule") val forwardRule: String? = null,
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    @ColumnInfo(name = "account_id") val accountId: Long,
    @ColumnInfo(name = "idempotency_key") val idempotencyKey: String,
    @ColumnInfo(name = "mime_blob_key") val mimeBlobKey: String,
    val state: String,
    @ColumnInfo(name = "retry_count") val retryCount: Int = 0,
    @ColumnInfo(name = "next_retry_at", defaultValue = "0") val nextRetryAt: Long = 0L,
    @ColumnInfo(name = "last_error") val lastError: String? = null,
    @ColumnInfo(name = "to_summary", defaultValue = "''") val toSummary: String = "",
    @ColumnInfo(name = "recipients_json", defaultValue = "'[]'") val recipientsJson: String = "[]",
    @ColumnInfo(name = "subject", defaultValue = "''") val subject: String = "",
    @ColumnInfo(name = "channel", defaultValue = "'SMTP'") val channel: String = "SMTP",
    @ColumnInfo(name = "draft_id") val draftId: Long? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long = System.currentTimeMillis(),
    @ColumnInfo(name = "updated_at", defaultValue = "0") val updatedAt: Long = System.currentTimeMillis()
)

data class OutboxItemView(
    val id: Long,
    @ColumnInfo(name = "account_id") val accountId: Long,
    @ColumnInfo(name = "account_email") val accountEmail: String,
    @ColumnInfo(name = "to_summary") val toSummary: String,
    val subject: String,
    val channel: String,
    val state: String,
    @ColumnInfo(name = "retry_count") val retryCount: Int,
    @ColumnInfo(name = "next_retry_at") val nextRetryAt: Long = 0L,
    @ColumnInfo(name = "last_error") val lastError: String?,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long
)

data class AccountListItem(
    @ColumnInfo(name = "auto_renew") val autoRenew: Boolean,
    val id: Long,
    @ColumnInfo(name = "group_id") val groupId: Long,
    @ColumnInfo(name = "group_name") val groupName: String,
    val email: String,
    @ColumnInfo(name = "display_name") val displayName: String,
    @ColumnInfo(name = "provider_preset") val providerPreset: String,
    val protocol: String,
    @ColumnInfo(name = "preferred_channel") val preferredChannel: String,
    @ColumnInfo(name = "token_scope_pref") val tokenScopePref: String,
    @ColumnInfo(name = "sync_tier") val syncTier: String,
    val status: String,
    @ColumnInfo(name = "proxy_url_override") val proxyUrlOverride: String?,
    @ColumnInfo(name = "unread_count") val unreadCount: Int,
    @ColumnInfo(name = "last_sync_at") val lastSyncAt: Long?,
    @ColumnInfo(name = "last_sync_error") val lastSyncError: String?,
    @ColumnInfo(name = "rt_expires_at") val rtExpiresAt: Long?,
    @ColumnInfo(name = "last_attempt_at") val lastAttemptAt: Long? = null,
    @ColumnInfo(name = "last_success_at") val lastSuccessAt: Long? = null,
    @ColumnInfo(name = "last_rotated_at") val lastRotatedAt: Long? = null,
    @ColumnInfo(name = "next_scheduled_at") val nextScheduledAt: Long? = null,
    @ColumnInfo(name = "consecutive_failures") val consecutiveFailures: Int = 0,
    @ColumnInfo(name = "next_retry_at") val nextRetryAt: Long? = null,
    @ColumnInfo(name = "last_refresh_outcome") val lastRefreshOutcome: String? = null,
    @ColumnInfo(name = "needs_reauth") val needsReauth: Boolean = false
)

data class MessageListItem(
    val id: Long,
    @ColumnInfo(name = "account_id") val accountId: Long,
    @ColumnInfo(name = "account_email") val accountEmail: String,
    @ColumnInfo(name = "folder_id") val folderId: Long,
    @ColumnInfo(name = "from_addr") val fromAddr: String,
    @ColumnInfo(name = "from_name") val fromName: String,
    val subject: String,
    @ColumnInfo(name = "preview_text") val previewText: String,
    @ColumnInfo(name = "date_utc") val dateUtc: Long,
    @ColumnInfo(name = "has_attachments") val hasAttachments: Boolean,
    @ColumnInfo(name = "is_seen") val isSeen: Boolean,
    @ColumnInfo(name = "is_starred") val isStarred: Boolean,
    @ColumnInfo(name = "extracted_otp") val extractedOtp: String?,
    @ColumnInfo(name = "thread_count") val threadCount: Int = 1
)

data class GroupWithCount(
    val id: Long,
    @ColumnInfo(name = "parent_id") val parentId: Long?,
    val name: String,
    @ColumnInfo(name = "sort_order") val sortOrder: Int,
    @ColumnInfo(name = "proxy_url") val proxyUrl: String?,
    @ColumnInfo(name = "default_sync_tier") val defaultSyncTier: String,
    @ColumnInfo(name = "account_count") val accountCount: Int,
    @ColumnInfo(name = "unread_count") val unreadCount: Int = 0
)

data class CachedBodyKeys(
    val id: Long,
    @ColumnInfo(name = "body_plain_blob") val plain: String?,
    @ColumnInfo(name = "body_html_blob") val html: String?
)

data class ConversationItem(
    val id: Long,
    @ColumnInfo(name = "from_addr") val fromAddr: String,
    @ColumnInfo(name = "from_name") val fromName: String,
    @ColumnInfo(name = "is_starred") val isStarred: Boolean
)

data class MessageSearchHeader(
    val id: Long,
    val subject: String,
    @ColumnInfo(name = "from_name") val fromName: String,
    @ColumnInfo(name = "from_addr") val fromAddr: String,
    @ColumnInfo(name = "preview_text") val preview: String,
    @ColumnInfo(name = "indexed_tokens") val indexedTokens: String?
)

data class MessageSyncRef(
    val id: Long,
    val uid: Long,
    @ColumnInfo(name = "date_utc") val dateUtc: Long
)

/** Folder and account filters include the group itself, even if the tree is still loading. */
fun List<GroupWithCount>.descendantGroupIds(rootId: Long): List<Long> {
    val children = groupBy { it.parentId }
    val visited = linkedSetOf<Long>()
    val pending = ArrayDeque<Long>()
    pending.add(rootId)
    while (pending.isNotEmpty()) {
        val id = pending.removeFirst()
        if (visited.add(id)) children[id]?.forEach { pending.add(it.id) }
    }
    return visited.toList()
}

data class AccountCategoryCounts(
    val total: Int = 0,
    val p0Count: Int = 0,
    val p1Count: Int = 0,
    val p2Count: Int = 0,
    val activeCount: Int = 0,
    val authExpiredCount: Int = 0,
    val errorCount: Int = 0,
    val disabledCount: Int = 0,
    val customProxyCount: Int = 0
) {
    val issueCount: Int get() = authExpiredCount + errorCount
}

data class ProviderCountItem(
    @ColumnInfo(name = "provider_preset") val providerPreset: String,
    val count: Int
)

data class TagWithCount(
    val id: Long,
    val name: String,
    @ColumnInfo(name = "color_hex") val colorHex: String,
    @ColumnInfo(name = "account_count") val accountCount: Int
)

@Entity(
    tableName = "trusted_image_senders",
    indices = [Index(value = ["pattern"], unique = true)]
)
data class TrustedImageSenderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val pattern: String,
    @ColumnInfo(name = "match_type") val matchType: String, // "SENDER" or "DOMAIN"
    @ColumnInfo(name = "created_at") val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "temp_mailboxes",
    indices = [Index(value = ["address"], unique = true)]
)
data class TempMailboxEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val provider: String, // "CLOUDFLARE", "DUCKMAIL", "GPTMAIL"
    val address: String,
    @ColumnInfo(name = "base_url") val baseUrl: String = "",
    @ColumnInfo(name = "auth_token") val authToken: String = "",
    @ColumnInfo(name = "encrypted_auth_token") val encryptedAuthToken: ByteArray? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long = System.currentTimeMillis(),
    @ColumnInfo(name = "last_sync_at") val lastSyncAt: Long = 0L
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is TempMailboxEntity) return false
        return id == other.id && provider == other.provider && address == other.address &&
            baseUrl == other.baseUrl && authToken == other.authToken &&
            (encryptedAuthToken?.contentEquals(other.encryptedAuthToken ?: ByteArray(0))
                ?: (other.encryptedAuthToken == null)) &&
            createdAt == other.createdAt && lastSyncAt == other.lastSyncAt
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + provider.hashCode()
        result = 31 * result + address.hashCode()
        result = 31 * result + baseUrl.hashCode()
        result = 31 * result + authToken.hashCode()
        result = 31 * result + (encryptedAuthToken?.contentHashCode() ?: 0)
        return result
    }
}

@Entity(
    tableName = "temp_messages",
    foreignKeys = [
        ForeignKey(
            entity = TempMailboxEntity::class,
            parentColumns = ["id"],
            childColumns = ["mailbox_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["mailbox_id", "remote_id"], unique = true),
        Index(value = ["mailbox_id", "received_at"])
    ]
)
data class TempMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    @ColumnInfo(name = "mailbox_id") val mailboxId: Long,
    @ColumnInfo(name = "remote_id") val remoteId: String,
    @ColumnInfo(name = "from_addr") val fromAddr: String,
    val subject: String,
    @ColumnInfo(name = "body_html") val bodyHtml: String = "",
    @ColumnInfo(name = "body_text") val bodyText: String = "",
    @ColumnInfo(name = "extracted_otp") val extractedOtp: String? = null,
    @ColumnInfo(name = "received_at") val receivedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "mail_rules",
    indices = [Index("enabled")]
)
data class MailRuleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val enabled: Boolean = true,
    @ColumnInfo(name = "account_id") val accountId: Long? = null,
    @ColumnInfo(name = "sender_contains") val senderContains: String = "",
    @ColumnInfo(name = "subject_contains") val subjectContains: String = "",
    @ColumnInfo(name = "require_otp_only") val requireOtpOnly: Boolean = false,
    @ColumnInfo(name = "action_type") val actionType: String, // "TELEGRAM", "WEBHOOK", "FORWARD"
    val target: String,
    @ColumnInfo(name = "encrypted_secret") val encryptedSecret: ByteArray? = null,
    @ColumnInfo(name = "trigger_count") val triggerCount: Int = 0,
    @ColumnInfo(name = "last_triggered_at") val lastTriggeredAt: Long? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long = System.currentTimeMillis()
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MailRuleEntity) return false
        return id == other.id && name == other.name && enabled == other.enabled &&
            accountId == other.accountId && senderContains == other.senderContains &&
            subjectContains == other.subjectContains && requireOtpOnly == other.requireOtpOnly &&
            actionType == other.actionType && target == other.target &&
            (encryptedSecret?.contentEquals(other.encryptedSecret ?: ByteArray(0)) ?: (other.encryptedSecret == null))
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + name.hashCode()
        result = 31 * result + actionType.hashCode()
        result = 31 * result + target.hashCode()
        return result
    }
}
